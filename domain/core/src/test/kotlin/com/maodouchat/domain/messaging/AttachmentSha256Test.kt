package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals

class AttachmentSha256Test {

    @Test
    fun `sha256Hex returns full digest prefix digest and resets stale thread state`() {
        val expected = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        mediaApiSha256Digest.get().update("stale-prefix".toByteArray(Charsets.UTF_8))

        assertEquals(expected, "abc".toByteArray(Charsets.UTF_8).sha256Hex())
        assertEquals(expected.take(16), "abc".toByteArray(Charsets.UTF_8).sha256Hex(8))
    }
}
