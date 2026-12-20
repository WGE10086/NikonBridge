package com.example.nikonbridge.ptp

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

/** Unit tests for PTP/IP wire encoding (no camera required). */
class PtpIoTest {

    @Test
    fun littleEndianEncoding() {
        val b = ByteArray(8)
        Le.putU16(b, 0, 0x1234)
        Le.putU32(b, 2, 0xDEADBEEF.toInt())
        assertEquals(0x1234, Le.u16(b, 0))
        assertEquals(0xDEADBEEF.toInt(), Le.u32(b, 2))
    }

    @Test
    fun frameWritesLengthAndType() {
        val out = ByteArrayOutputStream()
        Frame.write(out, Ptp.PKT_OPERATION_REQUEST, ByteArray(4))
        val bytes = out.toByteArray()
        assertEquals(12, bytes.size)
        assertEquals(12, Le.u32(bytes, 0))          // length = 8 header + 4 payload
        assertEquals(Ptp.PKT_OPERATION_REQUEST, Le.u32(bytes, 4))
    }

    @Test
    fun utf16zEncoding() {
        val bytes = encodeUtf16z("AB")
        assertEquals(6, bytes.size)
        assertEquals(0x41.toByte(), bytes[0])
        assertEquals(0x00.toByte(), bytes[1])
        assertEquals(0x00.toByte(), bytes[4])       // null terminator
    }

    @Test
    fun ptpStringRoundTrip() {
        // PTP string: u8 char count (incl. terminator) + UTF-16LE units
        val chars = "CAM".toCharArray() + charArrayOf('\u0000')
        val b = ByteArray(1 + chars.size * 2)
        b[0] = chars.size.toByte()
        chars.forEachIndexed { i, c -> Le.putU16(b, 1 + i * 2, c.code) }
        assertEquals("CAM", DataCursor(b).string())
    }

    @Test
    fun u32ArrayDecoding() {
        val b = ByteArray(16)
        Le.putU32(b, 0, 3)             // count = 3
        Le.putU32(b, 4, 0x1001)
        Le.putU32(b, 8, 0x1002)
        Le.putU32(b, 12, 0x1003)
        assertArrayEquals(intArrayOf(0x1001, 0x1002, 0x1003), DataCursor(b).u32Array())
    }
}
