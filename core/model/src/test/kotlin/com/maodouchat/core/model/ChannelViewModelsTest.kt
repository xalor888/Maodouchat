package com.maodouchat.core.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelViewModelsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun channelViewCountDtoDecodesSuccessAndRoundTrips() {
        val decoded = json.decodeFromString<ChannelViewCountDto>("""{"ok":true,"count":42}""")
        assertTrue(decoded.ok)
        assertEquals(42L, decoded.count)

        val max = ChannelViewCountDto(ok = true, count = Long.MAX_VALUE)
        val encoded = json.encodeToString(max)
        assertTrue(encoded.contains("\"ok\""))
        assertTrue(encoded.contains("\"count\""))
        assertEquals(max, json.decodeFromString<ChannelViewCountDto>(encoded))
    }

    @Test
    fun channelViewCountDtoUsesDefaultsWhenFieldsOmitted() {
        val empty = json.decodeFromString<ChannelViewCountDto>("""{}""")
        assertFalse(empty.ok)
        assertEquals(0L, empty.count)

        val onlyOk = json.decodeFromString<ChannelViewCountDto>("""{"ok":true}""")
        assertTrue(onlyOk.ok)
        assertEquals(0L, onlyOk.count)

        val onlyCount = json.decodeFromString<ChannelViewCountDto>("""{"count":7}""")
        assertFalse(onlyCount.ok)
        assertEquals(7L, onlyCount.count)
    }

    @Test
    fun channelViewCountDtoIgnoresUnknownKeys() {
        val decoded = json.decodeFromString<ChannelViewCountDto>(
            """{"ok":true,"count":12,"extra":"ignored","nested":{"a":1}}"""
        )
        assertEquals(ChannelViewCountDto(ok = true, count = 12L), decoded)
    }
}
