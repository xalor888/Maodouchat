package com.maodouchat.watermark

import com.maodouchat.core.model.MessageType
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class InboundWatermarkBadgeResolverTest {

    private val keyA = ByteArray(32) { i -> (i + 1).toByte() }
    private val ts = 1_766_359_500_000L

    private fun embedSample(
        body: String = "可验证溯源文本",
        keyId: String = "w1-abcdef",
        senderId: String = "alice",
    ): String {
        val policy = OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = { keyA },
            keyId = keyId,
            clock = { ts },
        )
        return policy.embed(body, MessageType.TEXT, senderId)
    }

    @Test
    fun `valid watermark returns badge with first 6 chars of keyId`() {
        val embedded = embedSample(keyId = "w1-abcdef")
        val resolver = InboundWatermarkBadgeResolver(
            InboundTextWatermarkInspector { kid -> if (kid == "w1-abcdef") keyA else null },
        )

        assertEquals(
            InboundWatermarkBadgeResolver.Badge(keyIdShort = "w1-abc"),
            resolver.resolve("m-1", embedded),
        )

        // Short keyId (< 6 chars) is preserved verbatim.
        val shortEmbedded = embedSample(keyId = "k12")
        val shortResolver = InboundWatermarkBadgeResolver(
            InboundTextWatermarkInspector { kid -> if (kid == "k12") keyA else null },
        )
        assertEquals(
            InboundWatermarkBadgeResolver.Badge(keyIdShort = "k12"),
            shortResolver.resolve("m-short", shortEmbedded),
        )
    }

    @Test
    fun `plain text without watermark returns null`() {
        val calls = AtomicInteger(0)
        val resolver = InboundWatermarkBadgeResolver(
            InboundTextWatermarkInspector {
                calls.incrementAndGet()
                keyA
            },
        )

        assertNull(resolver.resolve("m-plain", "普通消息无水印"))
        assertNull(resolver.resolve("m-plain", "普通消息无水印"))
        assertEquals(0, calls.get())
        assertEquals(1, resolver.cachedSize)
    }

    @Test
    fun `unknown keyId returns null and caches the null result`() {
        val calls = AtomicInteger(0)
        val embedded = embedSample(keyId = "w1-unknown")
        val resolver = InboundWatermarkBadgeResolver(
            InboundTextWatermarkInspector {
                calls.incrementAndGet()
                null
            },
        )

        assertNull(resolver.resolve("m-unk", embedded))
        assertNull(resolver.resolve("m-unk", embedded))
        assertEquals(1, calls.get())
    }

    @Test
    fun `same messageId and content reuses cache without calling inspector again`() {
        val calls = AtomicInteger(0)
        val embedded = embedSample(keyId = "w1-abcdef")
        val resolver = InboundWatermarkBadgeResolver(
            InboundTextWatermarkInspector { kid ->
                calls.incrementAndGet()
                if (kid == "w1-abcdef") keyA else null
            },
        )

        val first = resolver.resolve("m-cache", embedded)
        val second = resolver.resolve("m-cache", embedded)

        assertEquals(InboundWatermarkBadgeResolver.Badge(keyIdShort = "w1-abc"), first)
        assertEquals(first, second)
        assertEquals(1, calls.get())
    }

    @Test
    fun `changed content with same messageId triggers re-inspection`() {
        val calls = AtomicInteger(0)
        val firstContent = embedSample(body = "第一版正文", keyId = "w1-abcdef")
        val secondContent = embedSample(body = "第二版正文", keyId = "w1-abcdef")
        val resolver = InboundWatermarkBadgeResolver(
            InboundTextWatermarkInspector { kid ->
                calls.incrementAndGet()
                if (kid == "w1-abcdef") keyA else null
            },
        )

        assertNotNull(resolver.resolve("m-edit", firstContent))
        assertEquals(1, calls.get())

        assertNotNull(resolver.resolve("m-edit", secondContent))
        assertEquals(2, calls.get())
    }

    @Test
    fun `clear invalidates cache and forces re-inspection`() {
        val calls = AtomicInteger(0)
        val embedded = embedSample(keyId = "w1-abcdef")
        val resolver = InboundWatermarkBadgeResolver(
            InboundTextWatermarkInspector { kid ->
                calls.incrementAndGet()
                if (kid == "w1-abcdef") keyA else null
            },
        )

        assertNotNull(resolver.resolve("m-clear", embedded))
        assertEquals(1, calls.get())

        resolver.clear()
        assertEquals(0, resolver.cachedSize)

        assertNotNull(resolver.resolve("m-clear", embedded))
        assertEquals(2, calls.get())
    }

    @Test
    fun `resolveInspection shares cache with resolve and returns full metadata`() {
        val calls = AtomicInteger(0)
        val embedded = embedSample(keyId = "w1-fullkey", senderId = "bob")
        val resolver = InboundWatermarkBadgeResolver(
            InboundTextWatermarkInspector { kid ->
                calls.incrementAndGet()
                if (kid == "w1-fullkey") keyA else null
            },
        )

        assertEquals(
            WatermarkInspection(senderId = "bob", timestampMs = ts, keyId = "w1-fullkey"),
            resolver.resolveInspection("m-shared", embedded),
        )
        assertEquals(
            InboundWatermarkBadgeResolver.Badge(keyIdShort = "w1-ful"),
            resolver.resolve("m-shared", embedded),
        )
        assertEquals(1, calls.get())
    }

    @Test
    fun `cache clears when exceeding capacity cap`() {
        val resolver = InboundWatermarkBadgeResolver(
            InboundTextWatermarkInspector { null },
        )
        for (i in 0 until InboundWatermarkBadgeResolver.MAX_CACHE_ENTRIES + 5) {
            resolver.resolve("m-$i", "plain-$i")
        }
        assertEquals(5, resolver.cachedSize)
    }
}
