// Fuzz / random-oracle tests for ByteArray.toHexString (checklist line 931,
// 233rd block). Test-only, zero production changes. Oracle is hand-written:
// each byte renders as two lowercase hex digits, unsigned (0xFF -> "ff").
package com.maodouchat.domain.messaging

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val HEX_DIGITS_233A = "0123456789abcdef"

private fun hexOracle233a(bytes: ByteArray): String = buildString(bytes.size * 2) {
    for (b in bytes) {
        val v = b.toInt() and 0xFF
        append(HEX_DIGITS_233A[v shr 4])
        append(HEX_DIGITS_233A[v and 0x0F])
    }
}

private val BYTE_POOL_233A = arrayOf(
    byteArrayOf(),
    byteArrayOf(0),
    byteArrayOf(0x00, 0x01, 0x0A, 0xFF.toByte()),
    byteArrayOf(0x80.toByte()),
    byteArrayOf(0x7F),
    ByteArray(256) { it.toByte() },
    ByteArray(16) { 0xFF.toByte() }
)

class HexBytesFuzzTest {

    @Test
    fun randomBytesMatchOracle() {
        val r = Random(233101)
        repeat(300) {
            val bytes = if (r.nextInt(4) == 0) BYTE_POOL_233A[r.nextInt(BYTE_POOL_233A.size)]
            else r.nextBytes(r.nextInt(0, 65))
            assertEquals(hexOracle233a(bytes), bytes.toHexString())
        }
    }

    @Test
    fun boundaryBytes() {
        val all = ByteArray(256) { it.toByte() }
        val hex = all.toHexString()
        assertEquals(512, hex.length)
        assertTrue(hex.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(hexOracle233a(all), hex)
        // Same input twice gives the same output; empty stays empty.
        assertEquals(hex, all.toHexString())
        assertEquals("", ByteArray(0).toHexString())
    }

    @Test
    fun pinnedHexBytes() {
        assertEquals("00010aff", byteArrayOf(0x00, 0x01, 0x0A, 0xFF.toByte()).toHexString())
        assertEquals("80", byteArrayOf(0x80.toByte()).toHexString())
        assertEquals("7f", byteArrayOf(0x7F).toHexString())
        assertEquals("ff", byteArrayOf(0xFF.toByte()).toHexString())
        assertEquals("00", byteArrayOf(0).toHexString())
    }

    @Test
    fun outputLengthIsAlwaysTwiceInput() {
        val r = Random(233102)
        repeat(200) {
            val n = r.nextInt(0, 129)
            val hex = r.nextBytes(n).toHexString()
            assertEquals(2 * n, hex.length)
            assertTrue(hex.all { it in '0'..'9' || it in 'a'..'f' })
        }
    }
}
