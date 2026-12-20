package com.example.nikonbridge.camera

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.example.nikonbridge.data.SettingsStore
import com.example.nikonbridge.net.CameraWifi
import com.example.nikonbridge.net.LanScanner
import com.example.nikonbridge.net.NsdDiscovery
import com.example.nikonbridge.ptp.Ptp
import com.example.nikonbridge.ptp.PtpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * Single owner of the PTP/IP session.
 *
 * Scope is deliberately limited to two local capabilities:
 *   1. reading the camera's photo album (list + thumbnails), and
 *   2. syncing/importing photos to the device gallery, with resumable transfer.
 *
 * There is no account, no AI processing and no online/cloud service by design.
 */
class CameraRepository(
    private val context: Context,
    val settings: SettingsStore
) {
    private var client: PtpClient? = null
    private val wifi = CameraWifi(context)
    private val lan = LanScanner(context)
    private val nsd = NsdDiscovery(context)

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloadMutex = Mutex()

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _photos = MutableStateFlow<List<PhotoObject>>(emptyList())
    val photos: StateFlow<List<PhotoObject>> = _photos.asStateFlow()

    private val _progress = MutableStateFlow<Map<Int, TransferProgress>>(emptyMap())
    val progress: StateFlow<Map<Int, TransferProgress>> = _progress.asStateFlow()

    /** Stable ids of photos already imported; drives "synced" markers in the UI. */
    private val _syncedIds = MutableStateFlow<Set<String>>(emptySet())
    val syncedIds: StateFlow<Set<String>> = _syncedIds.asStateFlow()

    init {
        repoScope.launch {
            settings.syncedPhotoIds.collect { _syncedIds.value = it }
        }
    }

    fun isSynced(photo: PhotoObject): Boolean = photo.syncId in _syncedIds.value

    /** Discover cameras via hotspot SSID, mDNS, and LAN port probe. */
    suspend fun discover(): List<CameraDevice> = withContext(Dispatchers.IO) {
        val devices = mutableListOf<CameraDevice>()
        try {
            devices += wifi.scanNikonHotspots().map {
                CameraDevice(it.ssid, it.ssid, wifi.gatewayIp() ?: "192.168.0.1", ConnectionSource.HOTSPOT)
            }
        } catch (_: Exception) {}
        try {
            devices += nsd.discover().map {
                CameraDevice(it.name, it.name, it.host, ConnectionSource.NSD)
            }
        } catch (_: Exception) {}
        try {
            devices += lan.scan().map {
                CameraDevice(it.ip, "Nikon (${it.ip})", it.ip, ConnectionSource.LAN)
            }
        } catch (_: Exception) {}
        devices.distinctBy { it.address }
    }

    /** Connect to a camera by IP, optionally joining its hotspot first. */
    suspend fun connect(ip: String, name: String = "Nikon", joinHotspot: Boolean = false): Boolean =
        withContext(Dispatchers.IO) {
            try {
                _state.value = ConnectionState.Connecting(ip)
                if (joinHotspot) {
                    val ok = wifi.joinHotspot(name)
                    if (!ok) {
                        _state.value = ConnectionState.Error("无法加入相机热点，请检查 SSID/密码或手动连接 Wi-Fi")
                        return@withContext false
                    }
                }
                val c = PtpClient("NikonBridge")
                c.connect(ip)
                c.enterAppMode()
                client = c
                settings.saveCamera(ip, name)
                val device = CameraDevice(ip, name, ip, ConnectionSource.MANUAL, c.cachedDeviceInfo?.model, true)
                _state.value = ConnectionState.Connected(device)
                refreshPhotos()
                if (settings.autoImport.first()) {
                    repoScope.launch { syncAll() }
                }
                true
            } catch (e: Exception) {
                _state.value = ConnectionState.Error(e.message ?: "连接失败")
                false
            }
        }

    fun disconnect() {
        try { client?.closeSession() } catch (_: Exception) {}
        try { client?.close() } catch (_: Exception) {}
        client = null
        wifi.release()
        _state.value = ConnectionState.Disconnected
        _photos.value = emptyList()
    }

    /** Refresh the photo list from camera storage. */
    suspend fun refreshPhotos() = withContext(Dispatchers.IO) {
        val c = client ?: return@withContext
        try {
            val handles = c.getObjectHandles()
            val list = handles.asIterable().mapNotNull { handle ->
                try {
                    val info = c.getObjectInfo(handle)
                    if (info.format == Ptp.FORMAT_ASSOCIATION) null
                    else PhotoObject(
                        handle = handle,
                        name = info.name.ifEmpty { "IMG_$handle.${if (info.format == Ptp.FORMAT_NEF) "NEF" else "JPG"}" },
                        format = info.format,
                        size = info.size,
                        date = info.date,
                        width = info.width,
                        height = info.height
                    )
                } catch (_: Exception) { null }
            }
            _photos.value = list
        } catch (e: Exception) {
            _state.value = ConnectionState.Error("读取照片列表失败: ${e.message}")
        }
    }

    /** Fetch a thumbnail as bytes for the photo grid. */
    suspend fun thumbnail(handle: Int): ByteArray? = withContext(Dispatchers.IO) {
        val c = client ?: return@withContext null
        try {
            val out = ByteArrayOutputStream()
            c.getObject(handle, thumb = true, sink = out)
            out.toByteArray()
        } catch (_: Exception) { null }
    }

    /**
     * Sync selected photos into the device gallery.
     *
     * Each photo is first streamed into a private `.part` file. If the transfer
     * is interrupted, the partial file and its byte offset are kept, so a later
     * run resumes from where it stopped instead of starting over. Only after a
     * complete file exists is it committed to MediaStore and marked as synced.
     */
    suspend fun download(handles: List<Int>) = withContext(Dispatchers.IO) {
        downloadMutex.withLock {
            val c = client ?: return@withLock
            val chunkMb = settings.chunkSizeMb.first()
            val relDir = settings.downloadDir.first()
            val chunk = chunkMb * 1024 * 1024

            for (handle in handles) {
                val photo = _photos.value.firstOrNull { it.handle == handle } ?: continue
                if (photo.syncId in _syncedIds.value) {
                    _progress.value = _progress.value + (handle to TransferProgress(
                        handle, photo.name, photo.size, photo.size, TransferProgress.State.DONE
                    ))
                    continue
                }

                val part = partFile(photo.syncId)
                // A complete-but-uncommitted .part (e.g. crash before MediaStore insert)
                // must be discarded, otherwise append mode would duplicate its bytes.
                var offset: Long
                if (part.exists()) {
                    offset = part.length()
                    if (photo.size <= 0L || offset >= photo.size) {
                        // Unknown size (full fetch) or a complete-but-uncommitted part:
                        // both must start from a clean file under append mode.
                        part.delete()
                        offset = 0L
                    }
                } else {
                    offset = 0L
                }

                setProgress(handle, photo, offset, TransferProgress.State.DOWNLOADING)
                part.parentFile?.mkdirs()

                val fileOut = BufferedOutputStream(FileOutputStream(part, true))
                try {
                    if (photo.size <= 0L) {
                        // Unknown size: fetch the whole object in one transaction.
                        c.getObject(handle, thumb = false, sink = fileOut)
                        fileOut.flush()
                        offset = part.length()
                    } else {
                        while (offset < photo.size) {
                            if (!currentCoroutineContext().isActive) throw CancellationException("sync cancelled")
                            val want = minOf(chunk.toLong(), photo.size - offset).toInt()
                            var chunkWritten = 0L
                            val counting = object : OutputStream() {
                                override fun write(b: Int) { fileOut.write(b); chunkWritten++ }
                                override fun write(b: ByteArray, off: Int, len: Int) {
                                    fileOut.write(b, off, len); chunkWritten += len
                                }
                            }
                            c.getPartialObject(handle, offset, want, counting)
                            fileOut.flush()
                            if (chunkWritten <= 0L) throw Exception("传输停滞，请重试")
                            offset += chunkWritten
                            settings.setPartialOffset(photo.syncId, offset)
                            setProgress(handle, photo, offset, TransferProgress.State.DOWNLOADING)
                        }
                    }
                    fileOut.flush()
                    fileOut.close()

                    // Commit the completed .part file into MediaStore.
                    val uri = createMediaUri(photo, relDir)
                    val dest = context.contentResolver.openOutputStream(uri, "w")
                        ?: throw Exception("无法打开目标文件输出流")
                    dest.use { part.inputStream().use { input -> input.copyTo(it) } }
                    if (part.exists()) part.delete()
                    settings.markSynced(photo.syncId)
                    setProgress(handle, photo, photo.size, TransferProgress.State.DONE)
                } catch (ce: CancellationException) {
                    runCatching { fileOut.close() }
                    settings.setPartialOffset(photo.syncId, offset)
                    setProgress(handle, photo, offset, TransferProgress.State.PAUSED)
                    throw ce
                } catch (e: Exception) {
                    runCatching { fileOut.close() }
                    settings.setPartialOffset(photo.syncId, offset)
                    setProgress(handle, photo, offset, TransferProgress.State.FAILED)
                }
            }
        }
    }

    /** Sync every photo that has not been imported yet. */
    suspend fun syncAll() {
        val pending = _photos.value.filterNot { it.syncId in _syncedIds.value }.map { it.handle }
        if (pending.isNotEmpty()) download(pending)
    }

    private fun setProgress(handle: Int, photo: PhotoObject, transferred: Long, state: TransferProgress.State) {
        val total = if (photo.size > 0L) photo.size else transferred.coerceAtLeast(1L)
        _progress.value = _progress.value + (handle to TransferProgress(handle, photo.name, transferred, total, state))
    }

    /** Private staging file for a resumable transfer. */
    private fun partFile(id: String): File {
        val dir = File(context.filesDir, "sync")
        val safe = (id.hashCode().toLong() and 0x7FFFFFFF).toString(16)
        return File(dir, "$safe.part")
    }

    private fun createMediaUri(photo: PhotoObject, relativeDir: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, photo.name)
            put(MediaStore.Images.Media.MIME_TYPE, if (photo.isRaw) "image/x-nikon-nef" else "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, relativeDir)
        }
        return context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw Exception("MediaStore 插入失败")
    }

    /** Release the shutter; returns the new object handle from the event queue. */
    suspend fun capture(): Int? = withContext(Dispatchers.IO) {
        val c = client ?: return@withContext null
        try {
            c.execute(Ptp.OP_NIKON_DEVICE_READY_CAPTURE)
            c.execute(Ptp.OP_NIKON_CAPTURE_RELEASE, intArrayOf(Ptp.NIKON_CAPTURE_NO_AF, Ptp.NIKON_RELEASE_TO_CARD))
            val events = c.getEvents()
            events.firstOrNull {
                it.code == Ptp.EVENT_OBJECT_ADDED || it.code == Ptp.EVENT_OBJECT_ADDED_IN_SDRAM
            }?.params?.firstOrNull()
        } catch (_: Exception) { null }
    }

    /** Grab one live-view frame as JPEG bytes. */
    suspend fun liveViewFrame(): ByteArray? = withContext(Dispatchers.IO) {
        val c = client ?: return@withContext null
        try {
            val out = ByteArrayOutputStream()
            c.getVendorImage(Ptp.OP_NIKON_GET_LIVE_VIEW_IMAGE_EX, sink = out)
            val bytes = out.toByteArray()
            val soi = indexOfJpegStart(bytes)
            if (soi > 0) bytes.copyOfRange(soi, bytes.size) else bytes
        } catch (_: Exception) { null }
    }

    private fun indexOfJpegStart(b: ByteArray): Int {
        for (i in 0 until b.size - 2) {
            if ((b[i].toInt() and 0xFF) == 0xFF &&
                (b[i + 1].toInt() and 0xFF) == 0xD8 &&
                (b[i + 2].toInt() and 0xFF) == 0xFF) return i
        }
        return -1
    }

    suspend fun setRemoteSetting(prop: Int, value: Long) = withContext(Dispatchers.IO) {
        try { client?.setPropScalar(prop, value) } catch (_: Exception) {}
    }

    suspend fun readRemoteSetting(prop: Int): Long? = withContext(Dispatchers.IO) {
        try { client?.getPropScalar(prop) } catch (_: Exception) { null }
    }

    /** Cancel any background work owned by this repository. */
    fun release() {
        repoScope.cancel()
        disconnect()
    }
}
