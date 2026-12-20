package com.example.nikonbridge.ptp

import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream

/** Little-endian primitives used by the PTP/IP framing layer. */
object Le {
    fun putU16(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v ushr 8) and 0xFF).toByte()
    }
    fun putU32(b: ByteArray, off: Int, v: Int) {
        b[off] = (v and 0xFF).toByte()
        b[off + 1] = ((v ushr 8) and 0xFF).toByte()
        b[off + 2] = ((v ushr 16) and 0xFF).toByte()
        b[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }
    fun putU64(b: ByteArray, off: Int, v: Long) {
        for (i in 0 until 8) b[off + i] = ((v ushr (8 * i)) and 0xFF).toByte()
    }
    fun u16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)
    fun u32(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8) or
        ((b[off + 2].toInt() and 0xFF) shl 16) or ((b[off + 3].toInt() and 0xFF) shl 24)
    fun u64(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 7 downTo 0) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }
    fun u16be(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)
    fun u32be(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or
        ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)
}

/** Reads exactly N bytes from a stream, with EOF detection. */
class LeInput(private val input: InputStream) {
    private val scratch = ByteArray(8)

    fun readFully(buf: ByteArray, off: Int, len: Int) {
        var read = 0
        while (read < len) {
            val n = input.read(buf, off + read, len - read)
            if (n < 0) throw EOFException("PTP/IP stream closed (wanted $len bytes, got $read)")
            read += n
        }
    }

    fun skip(len: Long) {
        var left = len
        while (left > 0) {
            val n = input.read(scratch, 0, minOf(left, scratch.size.toLong()).toInt())
            if (n < 0) throw EOFException("PTP/IP stream closed while skipping")
            left -= n
        }
    }

    /** Streams exactly [length] bytes into [out] using a fixed buffer (constant heap). */
    fun copyTo(out: OutputStream, length: Int, buffer: ByteArray = ByteArray(256 * 1024)): Long {
        var left = length
        var total = 0L
        while (left > 0) {
            val n = minOf(left, buffer.size)
            readFully(buffer, 0, n)
            out.write(buffer, 0, n)
            left -= n
            total += n
        }
        return total
    }

    fun u32(): Int {
        readFully(scratch, 0, 4)
        return Le.u32(scratch, 0)
    }

    /** Reads a length-prefixed PTP/IP packet header. Returns type to payload size. */
    fun readHeader(): Pair<Int, Int> {
        val length = u32()
        val type = u32()
        if (length < Ptp.HEADER_SIZE) throw PtpLinkException("Invalid PTP/IP packet length $length")
        return type to (length - Ptp.HEADER_SIZE)
    }
}

/** Writes the 8-byte length+type prefix shared by every PTP/IP packet. */
object Frame {
    fun write(out: OutputStream, type: Int, payload: ByteArray) {
        writePacket(out, type, payload)
    }

    fun writePacket(out: OutputStream, type: Int, payload: ByteArray) {
        val header = ByteArray(Ptp.HEADER_SIZE)
        Le.putU32(header, 0, Ptp.HEADER_SIZE + payload.size)
        Le.putU32(header, 4, type)
        out.write(header)
        if (payload.isNotEmpty()) out.write(payload)
        out.flush()
    }
}

/** Encodes a name as UTF-16LE with a null terminator (PTP/IP initiator friendly name). */
fun encodeUtf16z(s: String): ByteArray {
    val bytes = ByteArray(s.length * 2 + 2)
    var i = 0
    for (ch in s) {
        bytes[i++] = (ch.code and 0xFF).toByte()
        bytes[i++] = ((ch.code ushr 8) and 0xFF).toByte()
    }
    bytes[i] = 0
    bytes[i + 1] = 0
    return bytes
}

/**
 * Bounds-checked cursor over a PTP dataset (little-endian).
 * PTP strings are a u8 character count (including terminator) followed by that
 * many UTF-16LE code units. Arrays are a u32 element count followed by elements.
 */
class DataCursor(private val buf: ByteArray, startOffset: Int = 0) {
    var offset = startOffset
        private set
    val remaining: Int get() = buf.size - offset

    private fun need(n: Int) {
        if (remaining < n) throw PtpLinkException("Truncated PTP dataset at $offset (need $n, have $remaining)")
    }

    fun u8(): Int { need(1); return buf[offset++].toInt() and 0xFF }
    fun u16(): Int { need(2); val v = Le.u16(buf, offset); offset += 2; return v }
    fun u32(): Int { need(4); val v = Le.u32(buf, offset); offset += 4; return v }
    fun u64(): Long { need(8); val v = Le.u64(buf, offset); offset += 8; return v }

    fun string(): String {
        val count = u8()
        if (count == 0) return ""
        val bytes = count * 2
        need(bytes)
        val sb = StringBuilder(count)
        var i = 0
        while (i < bytes) {
            val code = Le.u16(buf, offset + i)
            i += 2
            if (code != 0) sb.append(code.toChar())
        }
        offset += bytes
        return sb.toString()
    }

    fun u16Array(): IntArray {
        val count = u32()
        if (count < 0 || count > remaining / 2) throw PtpLinkException("Bad uint16 array size $count")
        return IntArray(count) { u16() }
    }

    fun u32Array(): IntArray {
        val count = u32()
        if (count < 0 || count.toLong() * 4 > remaining) throw PtpLinkException("Bad uint32 array size $count")
        return IntArray(count) { u32() }
    }
}

/** Decodes a PTP string at [off] (kept for compatibility). */
fun decodePtpString(b: ByteArray, off: Int): String =
    runCatching { DataCursor(b, off).string() }.getOrDefault("")

/** Decodes a u32 array at [off] (kept for compatibility). */
fun decodeU32Array(b: ByteArray, off: Int): IntArray =
    runCatching { DataCursor(b, off).u32Array() }.getOrDefault(intArrayOf())
