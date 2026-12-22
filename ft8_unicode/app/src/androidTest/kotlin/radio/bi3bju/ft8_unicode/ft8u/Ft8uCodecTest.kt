package radio.bi3bju.ft8_unicode.ft8u

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigInteger

@RunWith(AndroidJUnit4::class)
class Ft8uCodecTest {

    private fun pack(text: String): Triple<Int, ByteArray, ByteArray> {
        val frames = ByteArray(16 * 9)
        val f2 = ByteArray(16)
        val n = Ft8uNative.pack(text.toByteArray(Charsets.UTF_8), frames, f2)
        return Triple(n, frames, f2)
    }

    private fun pValue(frames: ByteArray, f2: ByteArray, idx: Int): BigInteger {
        val bits = Ft8uNative.frameBits(frames, f2, idx)
        assertNotNull(bits)
        var v = BigInteger.ZERO
        for (b in bits!!) {
            v = v.shiftLeft(1)
            if (b.toInt() != 0) v = v.or(BigInteger.ONE)
        }
        return v
    }

    @Test
    fun crc8Vector() {
        assertEquals(0xF4, Ft8uNative.crc8("123456789".toByteArray(Charsets.US_ASCII)))
    }

    @Test
    fun singleFrameA() {
        val (n, frames, f2) = pack("A")
        assertEquals(1, n)
        assertEquals(0, f2[0].toInt())
        assertEquals(BigInteger("82000000000000019E6", 16), pValue(frames, f2, 1))
    }

    @Test
    fun singleFrameHi() {
        val (n, frames, f2) = pack("Hi")
        assertEquals(1, n)
        assertEquals(0, f2[0].toInt())
        assertEquals(BigInteger("90D20000000000012A6", 16), pValue(frames, f2, 1))
    }

    @Test
    fun twoFramesDigits() {
        val (n, frames, f2) = pack("1234567890123")
        assertEquals(2, n)
        assertEquals(1, f2[0].toInt())
        assertEquals(0, f2[1].toInt())
        assertEquals(BigInteger("626466686A6C6E7072E", 16), pValue(frames, f2, 1))
        assertEquals(BigInteger("60626466000000010A6", 16), pValue(frames, f2, 2))
    }

    @Test
    fun boundaryLengths() {
        assertEquals(1, pack("12345678").first)
        assertEquals(2, pack("123456789").first)
        assertEquals(16, pack("A".repeat(143)).first)
        assertEquals(-2, pack("A".repeat(144)).first)
    }

    @Test
    fun rejectsEmptyAndBlank() {
        assertEquals(-1, pack("").first)
        assertEquals(-1, pack("   ").first)
    }

    @Test
    fun acceptsFourByteCharacters() {
        val (n, _, f2) = pack("\uD83D\uDE00")
        assertEquals(1, n)
        assertEquals(0, f2[0].toInt())
    }

    @Test
    fun rejectsNul() {
        assertEquals(-4, pack("A\u0000B").first)
    }

    @Test
    fun chineseTextFrames() {
        val (n, _, f2) = pack("你好世界")
        assertEquals(2, n)
        assertEquals(1, f2[0].toInt())
        assertEquals(0, f2[1].toInt())
    }

    @Test
    fun rxSingleFrameRoundTrip() {
        Ft8uNative.rxReset()
        val (n, frames, f2) = pack("A")
        assertEquals(1, n)
        val bits = Ft8uNative.frameBits(frames, f2, 1)
        assertNotNull(bits)
        val payload = ByteArray(10)
        for (i in 0 until 77) {
            if (bits!![i].toInt() != 0) {
                payload[i / 8] = (payload[i / 8].toInt() or (0x80 shr (i % 8))).toByte()
            }
        }
        val state = Ft8uNative.pushPayload(payload, 12345, 1500, -5, 0.2f)
        assertEquals(1, state)
        val drained = Ft8uNative.drain()
        assertNotNull(drained)
        val records = String(drained!!, Charsets.UTF_8).split('\u0002').filter { it.isNotEmpty() }
        assertEquals(1, records.size)
        val parts = records[0].split('\u0001')
        assertEquals(6, parts.size)
        assertEquals("A", parts[5])
    }
}