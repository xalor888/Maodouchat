package com.maodouchat.server.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LastSeenBucketTest {

    private val day = LastSeenBucket.DAY_MS
    private val now = 1_800_000_000_000L

    @Test
    fun `classifies exact Telegram-like threshold boundaries`() {
        assertEquals(LastSeenBucket.RECENTLY, classifyLastSeenBucket(now, nowMs = now))
        assertEquals(LastSeenBucket.RECENTLY, classifyLastSeenBucket(now - 1L, nowMs = now))
        assertEquals(LastSeenBucket.RECENTLY, classifyLastSeenBucket(now - (2L * day - 1L), nowMs = now))

        assertEquals(LastSeenBucket.WITHIN_WEEK, classifyLastSeenBucket(now - 2L * day, nowMs = now))
        assertEquals(LastSeenBucket.WITHIN_WEEK, classifyLastSeenBucket(now - (7L * day - 1L), nowMs = now))

        assertEquals(LastSeenBucket.WITHIN_MONTH, classifyLastSeenBucket(now - 7L * day, nowMs = now))
        assertEquals(LastSeenBucket.WITHIN_MONTH, classifyLastSeenBucket(now - (30L * day - 1L), nowMs = now))

        assertEquals(LastSeenBucket.LONG_AGO, classifyLastSeenBucket(now - 30L * day, nowMs = now))
        assertEquals(LastSeenBucket.LONG_AGO, classifyLastSeenBucket(now - 365L * day, nowMs = now))
    }

    @Test
    fun `handles hidden, unknown, and clock skew`() {
        assertEquals(LastSeenBucket.HIDDEN, classifyLastSeenBucket(now, nowMs = now, visible = false))
        assertEquals(LastSeenBucket.HIDDEN, classifyLastSeenBucket(0L, nowMs = now, visible = false))

        assertEquals(LastSeenBucket.UNKNOWN, classifyLastSeenBucket(0L, nowMs = now))
        assertEquals(LastSeenBucket.UNKNOWN, classifyLastSeenBucket(-100L, nowMs = now))

        // 时钟回拨：lastSeenMs 在未来仍归为 RECENTLY
        assertEquals(LastSeenBucket.RECENTLY, classifyLastSeenBucket(now + 60_000L, nowMs = now))
    }

    @Test
    fun `reciprocity rule checks viewer visibility flags`() {
        assertTrue(isViewerHidingOnlineStatus(showOnline = false, onlineVisibility = "everyone"))
        assertTrue(isViewerHidingOnlineStatus(showOnline = true, onlineVisibility = "nobody"))
        assertTrue(isViewerHidingOnlineStatus(showOnline = true, onlineVisibility = " NOBODY "))
        assertFalse(isViewerHidingOnlineStatus(showOnline = true, onlineVisibility = "everyone"))
        assertFalse(isViewerHidingOnlineStatus(showOnline = true, onlineVisibility = "contacts"))
        assertFalse(isViewerHidingOnlineStatus(showOnline = true, onlineVisibility = null))

        // 无 1:1 会话：精确时间与模糊档位都不可见
        assertEquals(
            LastSeenVisibility(exactVisible = false, bucketVisible = false),
            resolveLastSeenVisibility(hasDirectChat = false, viewerShowOnline = true, viewerOnlineVisibility = "everyone"),
        )
        // 有 1:1 会话且 viewer 公开：均可见
        assertEquals(
            LastSeenVisibility(exactVisible = true, bucketVisible = true),
            resolveLastSeenVisibility(hasDirectChat = true, viewerShowOnline = true, viewerOnlineVisibility = "everyone"),
        )
        assertEquals(
            LastSeenVisibility(exactVisible = true, bucketVisible = true),
            resolveLastSeenVisibility(hasDirectChat = true, viewerShowOnline = true, viewerOnlineVisibility = "contacts"),
        )
        // 有 1:1 会话但 viewer 隐藏自己：降级为仅可见档位
        assertEquals(
            LastSeenVisibility(exactVisible = false, bucketVisible = true),
            resolveLastSeenVisibility(hasDirectChat = true, viewerShowOnline = true, viewerOnlineVisibility = "nobody"),
        )
        assertEquals(
            LastSeenVisibility(exactVisible = false, bucketVisible = true),
            resolveLastSeenVisibility(hasDirectChat = true, viewerShowOnline = false, viewerOnlineVisibility = "everyone"),
        )
    }
}
