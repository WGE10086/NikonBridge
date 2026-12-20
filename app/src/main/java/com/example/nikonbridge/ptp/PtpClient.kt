package com.example.nikonbridge.ptp

import java.io.Closeable
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * PTP/IP client for Nikon Wi-Fi cameras.
 *
 * Wire flow (ISO 15740 / CIPA DC-005):
 *  1. Command socket :15740 -> Init_Command_Request (GUID + UTF-16LE name + version)
 *     <- Init_Command_ACK (connection number + camera GUID + camera name)
 *  2. Event socket :15740 -> Init_Event_Request (connection number) <- Init_Event_ACK
 *  3. OpenSession, then PTP transactions:
 *     Operation_Request -> [StartData / Data / EndData] -> Operation_Response
 *
 * All operations use the command socket, serialized by [txnLock]. Events arrive
 * on a dedicated background thread reading the event socket.
 */
class PtpClient(private val friendlyName: String = "NikonBridge") : Closeable {

    private var cmdSocket: Socket? = null
    private var evtSocket: Socket? = null
    private var cmdOut: OutputStream? = null
    private var cmdInput: LeInput? = null
    private val txnLock = ReentrantLock()
    private val closed = AtomicBoolean(false)
    private var txnId = 0
    private var sessionId = 0
    private var eventThread: Thread? = null
    private val eventQueue = java.util.concurrent.ConcurrentLinkedQueue<CameraEvent>()

    @Volatile var connected: Boolean = false
        private set
    var cachedDeviceInfo: DeviceInfo? = null
        private set

    /** Callback for events pushed by the camera on the event channel. */
    var onEvent: ((CameraEvent) -> Unit)? = null

    data class DeviceInfo(
        val standardVersion: Int,
        val vendorExtension: Int,
        val model: String,
        val manufacturer: String,
        val serialNumber: String,
        val operations: Set<Int>,
        val events: Set<Int>,
        val properties: Set<Int>
    ) {
        fun supports(op: Int) = op in operations
    }

    data class CameraEvent(val code: Int, val params: IntArray)

    /** Connect to a camera at [host] and open a PTP session. */
    fun connect(host: String, timeoutMs: Int = 8000) {
        if (connected) return
        val cmd = Socket().apply {
            tcpNoDelay = true
            receiveBufferSize = 4 * 1024 * 1024
            connect(InetSocketAddress(host, Ptp.PORT), timeoutMs)
            soTimeout = 0 // blocking reads; liveness checked by event thread / probes
        }
        cmdSocket = cmd
        cmdOut = cmd.getOutputStream()
        cmdInput = LeInput(cmd.getInputStream())
        // Some bodies need a short pause after TCP connect before the first packet.
        try { Thread.sleep(120) } catch (_: InterruptedException) {}

        // Init command request: GUID(16) + UTF-16LE name + u32 protocol version 0x00010000
        val guid = uuidBytes()
        val nameBytes = encodeUtf16z(friendlyName)
        val payload = ByteArray(16 + nameBytes.size + 4)
        System.arraycopy(guid, 0, payload, 0, 16)
        System.arraycopy(nameBytes, 0, payload, 16, nameBytes.size)
        Le.putU32(payload, 16 + nameBytes.size, 0x00010000)
        Frame.write(cmdOut!!, Ptp.PKT_INIT_COMMAND_REQUEST, payload)

        val (type, len) = cmdInput!!.readHeader()
        if (type == Ptp.PKT_INIT_FAIL) throw PtpLinkException("Camera refused Init_Command")
        if (type != Ptp.PKT_INIT_COMMAND_ACK) throw PtpLinkException("Unexpected init response $type")
        val ack = ByteArray(len)
        cmdInput!!.readFully(ack, 0, len)
        val connNumber = Le.u32(ack, 0)

        // Event channel
        val evt = Socket().apply {
            tcpNoDelay = true
            connect(InetSocketAddress(host, Ptp.PORT), timeoutMs)
            soTimeout = 0
        }
        evtSocket = evt
        val evPayload = ByteArray(4)
        Le.putU32(evPayload, 0, connNumber)
        Frame.write(evt.getOutputStream(), Ptp.PKT_INIT_EVENT_REQUEST, evPayload)
        val evtInput = LeInput(evt.getInputStream())
        val (evType, evLen) = evtInput.readHeader()
        if (evType != Ptp.PKT_INIT_EVENT_ACK) throw PtpLinkException("Event init failed ($evType)")
        evtInput.skip(evLen.toLong())

        connected = true
        startEventThread(evtInput, evt.getOutputStream())

        try {
            sessionId = 1
            execute(Ptp.OP_OPEN_SESSION, intArrayOf(sessionId))
            cachedDeviceInfo = getDeviceInfo()
        } catch (e: Throwable) {
            connected = false
            closeQuietly()
            throw e
        }
    }

    private fun startEventThread(input: LeInput, out: OutputStream) {
        eventThread = Thread {
            try {
                while (!closed.get()) {
                    val (type, len) = input.readHeader()
                    when (type) {
                        Ptp.PKT_EVENT -> {
                            val buf = ByteArray(len)
                            input.readFully(buf, 0, len)
                            val event = decodeEvent(buf)
                            eventQueue.add(event)
                            onEvent?.invoke(event)
                        }
                        Ptp.PKT_PROBE_REQUEST -> Frame.write(out, Ptp.PKT_PROBE_RESPONSE, ByteArray(0))
                        else -> input.skip(len.toLong())
                    }
                }
            } catch (_: Exception) { /* link closed */ }
        }.apply { isDaemon = true; name = "nikonbridge-events"; start() }
    }

    private fun decodeEvent(buf: ByteArray): CameraEvent {
        if (buf.size < 4) return CameraEvent(0, intArrayOf())
        val code = Le.u16(buf, 0)
        val params = mutableListOf<Int>()
        var off = 4
        while (off + 4 <= buf.size) { params += Le.u32(buf, off); off += 4 }
        return CameraEvent(code, params.toIntArray())
    }

    /** Execute an operation with no data phase. Returns response params. */
    fun execute(op: Int, params: IntArray = intArrayOf()): IntArray =
        txnLock.withLock { executeLocked(op, params, null, null) }

    /** Execute an operation that sends a data phase to the camera. */
    fun executeWithData(op: Int, params: IntArray, data: ByteArray): IntArray =
        txnLock.withLock { executeLocked(op, params, data, null) }

    /**
     * Core transaction. [dataOut] is an optional host-to-device payload.
     * [sink] receives device-to-host data as (input, byteCount).
     */
    private fun executeLocked(
        op: Int,
        params: IntArray,
        dataOut: ByteArray?,
        sink: ((LeInput, Int) -> Unit)?
    ): IntArray {
        val out = cmdOut ?: throw PtpLinkException("Not connected")
        val input = cmdInput ?: throw PtpLinkException("Not connected")
        if (closed.get()) throw PtpLinkException("Not connected")

        txnId = if (txnId == Int.MAX_VALUE) 1 else txnId + 1
        val txn = txnId

        // OperationRequest: u32 dataPhase(1=no data, 2=data out), u16 op, u32 txn, params
        val req = ByteArray(10 + params.size * 4)
        Le.putU32(req, 0, if (dataOut != null) 2 else 1)
        Le.putU16(req, 4, op)
        Le.putU32(req, 6, txn)
        params.forEachIndexed { i, p -> Le.putU32(req, 10 + i * 4, p) }
        Frame.write(out, Ptp.PKT_OPERATION_REQUEST, req)

        // Data out: StartData(txn, u64 length) then EndData(txn + payload)
        if (dataOut != null) {
            val start = ByteArray(12)
            Le.putU32(start, 0, txn)
            Le.putU64(start, 4, dataOut.size.toLong())
            Frame.write(out, Ptp.PKT_START_DATA, start)
            val end = ByteArray(4 + dataOut.size)
            Le.putU32(end, 0, txn)
            System.arraycopy(dataOut, 0, end, 4, dataOut.size)
            Frame.write(out, Ptp.PKT_END_DATA, end)
        }

        // Read packets until OperationResponse; data packets carry txn prefix
        while (true) {
            val (type, len) = input.readHeader()
            if (len > 64 * 1024 * 1024) throw PtpLinkException("PTP packet too large: $len")
            when (type) {
                Ptp.PKT_START_DATA -> input.skip(len.toLong())
                Ptp.PKT_DATA, Ptp.PKT_END_DATA -> {
                    val payloadTxn = input.u32()
                    val dataLen = len - 4
                    if (payloadTxn != txn) input.skip(dataLen.toLong())
                    else if (sink != null) sink(input, dataLen)
                    else input.skip(dataLen.toLong())
                }
                Ptp.PKT_OPERATION_RESPONSE -> {
                    val buf = ByteArray(len)
                    input.readFully(buf, 0, len)
                    val code = Le.u16(buf, 0)
                    val respParams = mutableListOf<Int>()
                    var off = 6 // u16 code + u32 txn
                    while (off + 4 <= buf.size) { respParams += Le.u32(buf, off); off += 4 }
                    if (code != Ptp.RESP_OK && code != Ptp.RESP_SESSION_ALREADY_OPEN) throw PtpException(op, code)
                    return respParams.toIntArray()
                }
                else -> input.skip(len.toLong())
            }
        }
    }

    /** Send an operation and collect its data phase into a byte array. */
    private fun collect(op: Int, params: IntArray): ByteArray {
        val buffer = java.io.ByteArrayOutputStream(512)
        txnLock.withLock {
            executeLocked(op, params, null) { input, count ->
                val chunk = ByteArray(count)
                input.readFully(chunk, 0, count)
                buffer.write(chunk)
            }
        }
        return buffer.toByteArray()
    }

    /** Stream a data phase into [sink]; returns bytes written. */
    private fun streamTo(op: Int, params: IntArray, sink: OutputStream): Long {
        var written = 0L
        txnLock.withLock {
            executeLocked(op, params, null) { input, count ->
                written += input.copyTo(sink, count)
            }
        }
        return written
    }

    // ---- High-level operations ------------------------------------------------

    fun getDeviceInfo(): DeviceInfo {
        val c = DataCursor(collect(Ptp.OP_GET_DEVICE_INFO, intArrayOf()))
        val standard = c.u16()
        val vendorExt = c.u32()
        val vendorVer = c.u16()
        c.string() // vendor extension description
        c.u16()    // functional mode
        val ops = c.u16Array()
        c.u16Array() // events supported
        c.u16Array() // device properties supported
        c.u16Array() // capture formats
        c.u16Array() // image formats
        val manufacturer = c.string()
        val model = c.string()
        val version = c.string()
        val serial = c.string()
        return DeviceInfo(standard, vendorExt, model, manufacturer, serial,
            ops.toSet(), emptySet(), emptySet()).also { cachedDeviceInfo = it }
    }

    fun getStorageIds(): IntArray = decodeU32Array(collect(Ptp.OP_GET_STORAGE_IDS, intArrayOf()), 0)

    fun getObjectHandles(storageId: Int = -1): IntArray =
        decodeU32Array(collect(Ptp.OP_GET_OBJECT_HANDLES, intArrayOf(storageId, Ptp.ALL_FORMATS, Ptp.ALL_HANDLES)), 0)

    fun getObject(handle: Int, thumb: Boolean = false, sink: OutputStream): Long {
        val op = if (thumb) Ptp.OP_GET_THUMB else Ptp.OP_GET_OBJECT
        return streamTo(op, intArrayOf(handle), sink)
    }

    fun getPartialObject(handle: Int, offset: Long, maxBytes: Int, sink: OutputStream): Long {
        var written = 0L
        txnLock.withLock {
            val resp = executeLocked(Ptp.OP_GET_PARTIAL_OBJECT, intArrayOf(handle, offset.toInt(), maxBytes), null) { input, count ->
                written += input.copyTo(sink, count)
            }
            val reported = if (resp.isNotEmpty()) (resp[0].toLong() and 0xFFFFFFFFL) else 0L
            if (reported > 0) written = reported
        }
        return written
    }

    data class ObjectInfo(
        val storageId: Int, val format: Int, val size: Long,
        val width: Int, val height: Int, val name: String, val date: String
    )

    fun getObjectInfo(handle: Int): ObjectInfo {
        val c = DataCursor(collect(Ptp.OP_GET_OBJECT_INFO, intArrayOf(handle)))
        val storage = c.u32()
        val format = c.u16()
        c.u16() // protection status
        val size = c.u32().toLong() and 0xFFFFFFFFL
        c.u16() // thumb format
        c.u32() // thumb size
        c.u32() // thumb width
        c.u32() // thumb height
        val w = c.u32()
        val h = c.u32()
        c.u32() // bit depth
        c.u32() // parent object
        c.u16() // association type
        c.u32() // association description
        c.u32() // sequence number
        val name = c.string()
        val date = c.string()
        return ObjectInfo(storage, format, size, w, h, name, date)
    }

    /** Raw dataset reply for an arbitrary operation. */
    fun getRawDataset(op: Int, params: IntArray): ByteArray = collect(op, params)

    /** Vendor image operation (e.g. live view) streamed into [sink]. */
    fun getVendorImage(op: Int, params: IntArray = intArrayOf(), sink: OutputStream): Long =
        streamTo(op, params, sink)

    /** Read a scalar device property; raw bytes returned (interpret by width). */
    fun getPropRaw(prop: Int): ByteArray = collect(Ptp.OP_GET_DEVICE_PROP_VALUE, intArrayOf(prop))

    fun getPropScalar(prop: Int): Long {
        val raw = getPropRaw(prop)
        return when (raw.size) {
            1 -> (raw[0].toInt() and 0xFF).toLong()
            2 -> Le.u16(raw, 0).toLong()
            4 -> Le.u32(raw, 0).toLong()
            else -> -1
        }
    }

    fun setPropScalar(prop: Int, value: Long) {
        val data = ByteArray(4)
        Le.putU32(data, 0, value.toInt())
        executeWithData(Ptp.OP_SET_DEVICE_PROP_VALUE, intArrayOf(prop), data)
    }

    /** Pull and parse the camera event queue (0x90C7). */
    fun getEvents(): List<CameraEvent> {
        val raw = collect(Ptp.OP_NIKON_GET_EVENT, intArrayOf())
        if (raw.size < 2) return emptyList()
        val count = Le.u16(raw, 0)
        return (0 until count).mapNotNull { i ->
            val off = 2 + i * 6
            if (off + 6 > raw.size) null else CameraEvent(Le.u16(raw, off), intArrayOf(Le.u32(raw, off + 2)))
        } + eventQueue.toList().also { eventQueue.clear() }
    }

    fun enterAppMode() {
        if (cachedDeviceInfo?.supports(Ptp.OP_NIKON_CHANGE_APPLICATION_MODE) == true) {
            runCatching { execute(Ptp.OP_NIKON_CHANGE_APPLICATION_MODE, intArrayOf(1)) }
            runCatching { execute(Ptp.OP_NIKON_CHANGE_CAMERA_MODE, intArrayOf(1)) }
        }
    }

    fun closeSession() {
        if (connected) runCatching { execute(Ptp.OP_CLOSE_SESSION, intArrayOf(sessionId)) }
    }

    override fun close() {
        connected = false
        closeQuietly()
    }

    private fun closeQuietly() {
        closed.set(true)
        try { cmdSocket?.close() } catch (_: Exception) {}
        try { evtSocket?.close() } catch (_: Exception) {}
        cmdSocket = null; evtSocket = null; cmdOut = null; cmdInput = null
    }

    private fun uuidBytes(): ByteArray {
        val u = UUID.randomUUID()
        val b = ByteArray(16)
        Le.putU64(b, 0, u.mostSignificantBits)
        Le.putU64(b, 8, u.leastSignificantBits)
        return b.reversedArray() // PTP/IP GUID is big-endian
    }
}
