package com.maodouchat.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

class HexBytesTest {

    @Test
    fun `toHexString formats empty leading zero and unsigned high bytes`() {
        assertEquals("", ByteArray(0).toHexString())
        assertEquals("000a80ff", byteArrayOf(0x00, 0x0A, (-128).toByte(), 0xFF.toByte()).toHexString())
    }
}
