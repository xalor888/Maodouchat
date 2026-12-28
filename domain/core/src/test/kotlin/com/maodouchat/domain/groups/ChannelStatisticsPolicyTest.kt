package com.maodouchat.domain.groups

import com.maodouchat.core.model.ChannelStatisticsDto
import com.maodouchat.core.model.ChannelStatsDailyPointDto
import com.maodouchat.core.model.ChannelStatsTopPostDto
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageReaction
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChannelStatisticsPolicyTest {

    private val utc = ZoneOffset.UTC
    private val nowMs = Instant.parse("2026-12-27T12:00:00Z").toEpochMilli()
    private val dayMs = 86_400_000L

    private fun msg(
        id: String,
        content: String = "Post $id",
        type: MessageType = MessageType.TEXT,
        timestamp: Long = nowMs,
        status: MessageStatus = MessageStatus.SENT,
        editedAt: Long? = null,
        starred: Boolean = false,
        meta: MessageMeta = MessageMeta(),
        reactions: List<MessageReaction> = emptyList(),
    ) = Message(
        id = id,
        chatId = "ch-1",
        senderId = "owner",
        content = content,
        type = type,
        timestamp = timestamp,
        status = status,
        editedAt = editedAt,
        starred = starred,
        meta = meta,
        reactions = reactions,
    )

    @Test
    fun `empty messages produce zeroed snapshot with 14 daily buckets`() {
        val snap = ChannelStatisticsPolicy.compute(
            messages = emptyList(),
            subscriberCount = 120,
            nowEpochMs = nowMs,
            zoneId = utc,
        )
        assertFalse(snap.hasPosts)
        assertFalse(snap.hasViews)
        assertEquals(0, snap.totalPosts)
        assertEquals(14, snap.dailyActivity14d.size)
        assertTrue(snap.dailyActivity14d.all { it.postCount == 0 && it.reactionCount == 0 })
        assertNull(snap.postTrendPercent)
        assertNull(snap.averageViewsPerPost)
        assertNull(snap.reachPercent)
        assertNull(snap.engagementRatePercent)
        assertTrue(snap.topPosts.isEmpty())
    }

    @Test
    fun `ineligible messages are excluded from stats and view lookups`() {
        val messages = listOf(
            msg("ok-1"),
            msg("", content = "blank id"),
            msg("sys", type = MessageType.SYSTEM),
            msg("sk", type = MessageType.SK_DIST),
            msg("rev", type = MessageType.REVOKED),
            msg("sending", status = MessageStatus.SENDING),
            msg("failed", status = MessageStatus.FAILED),
            msg("ok-1", content = "duplicate"),
        )
        val candidates = ChannelStatisticsPolicy.selectMessagesForViewLookup(messages)
        assertEquals(listOf("ok-1"), candidates.map { it.id })

        val snap = ChannelStatisticsPolicy.compute(
            messages = messages,
            viewCounts = mapOf("ok-1" to 40L, "sys" to 999L),
            nowEpochMs = nowMs,
            zoneId = utc,
        )
        assertEquals(1, snap.totalPosts)
        assertEquals(40L, snap.totalViews)
        assertEquals(1, snap.fetchedViewCountPosts)
    }

    @Test
    fun `selectMessagesForViewLookup sorts newest first and respects cap`() {
        val messages = (1..25).map { idx ->
            msg("m-$idx", timestamp = nowMs - (26 - idx) * 1_000L)
        }
        val selected = ChannelStatisticsPolicy.selectMessagesForViewLookup(messages, maxCount = 20)
        assertEquals(20, selected.size)
        assertEquals("m-25", selected.first().id)
        assertEquals("m-6", selected.last().id)
    }

    @Test
    fun `computes trend, categories, emojis, replies, reach, and view-subset engagement`() {
        val messages = listOf(
            msg(
                id = "p1",
                content = "  Launch   announcement  ",
                type = MessageType.TEXT,
                timestamp = nowMs - dayMs,
                editedAt = nowMs - 1_000L,
                starred = true,
                reactions = listOf(
                    MessageReaction("u1", "👍"),
                    MessageReaction("u2", "🔥"),
                    MessageReaction("u3", "👍"),
                ),
            ),
            msg(
                id = "p2",
                content = "",
                type = MessageType.IMAGE,
                timestamp = nowMs - 2 * dayMs,
                meta = MessageMeta(forwardedFrom = "Source Channel"),
                reactions = listOf(MessageReaction("u1", "👍")),
            ),
            msg(
                id = "p3",
                content = "Voice update",
                type = MessageType.VOICE,
                timestamp = nowMs - 3 * dayMs,
            ),
            msg(
                id = "old1",
                content = "Last week post",
                type = MessageType.FILE,
                timestamp = nowMs - 9 * dayMs,
            ),
            msg(
                id = "old2",
                content = "Last week post 2",
                type = MessageType.MARKDOWN,
                timestamp = nowMs - 10 * dayMs,
            ),
        )
        val snap = ChannelStatisticsPolicy.compute(
            messages = messages,
            viewCounts = mapOf("p1" to 100L, "p2" to 50L),
            replyCountByMessageId = mapOf("p1" to 6, "p2" to 1, "old1" to 9),
            subscriberCount = 200,
            nowEpochMs = nowMs,
            zoneId = utc,
        )

        assertEquals(5, snap.totalPosts)
        assertEquals(3, snap.postsLast7Days)
        assertEquals(2, snap.postsPrevious7Days)
        assertEquals(5, snap.postsLast30Days)
        assertEquals(50, snap.postTrendPercent)
        assertEquals(1, snap.editedPosts)
        assertEquals(1, snap.starredPosts)
        assertEquals(1, snap.forwardedPosts)
        assertEquals(4, snap.totalReactions)
        assertEquals(2, snap.postsWithReactions)
        assertEquals(16, snap.totalReplies)
        assertEquals(listOf("👍" to 3, "🔥" to 1), snap.topEmojis.map { it.emoji to it.count })

        val catMap = snap.categoryBreakdown.associate { it.category to it.count }
        assertEquals(2, catMap[ChannelPostCategory.TEXT])
        assertEquals(1, catMap[ChannelPostCategory.MEDIA])
        assertEquals(1, catMap[ChannelPostCategory.VOICE])
        assertEquals(1, catMap[ChannelPostCategory.FILE])

        assertEquals(2, snap.fetchedViewCountPosts)
        assertEquals(150L, snap.totalViews)
        assertEquals(75L, snap.averageViewsPerPost)
        assertEquals(100L, snap.maxViews)
        assertEquals(37.5, snap.reachPercent)
        // Only viewed posts (p1, p2) participate: (3 + 1 reactions) + (6 + 1 replies) = 11 / 150 views.
        assertEquals((11.0 / 150.0) * 100.0, snap.engagementRatePercent)
        assertEquals(listOf("p1", "p2", "old1", "p3", "old2"), snap.topPosts.map { it.messageId })
        assertEquals("Launch announcement", snap.topPosts.first().preview)
        assertEquals("", snap.topPosts[1].preview)
    }

    @Test
    fun `negative trend and zero subscriber guard work properly`() {
        val messages = listOf(
            msg("curr", timestamp = nowMs - dayMs),
            msg("prev1", timestamp = nowMs - 8 * dayMs),
            msg("prev2", timestamp = nowMs - 9 * dayMs),
        )
        val snap = ChannelStatisticsPolicy.compute(
            messages = messages,
            viewCounts = mapOf("curr" to 25L),
            subscriberCount = 0,
            nowEpochMs = nowMs,
            zoneId = utc,
        )
        assertEquals(-50, snap.postTrendPercent)
        assertNull(snap.reachPercent)
        assertEquals(0.0, snap.engagementRatePercent)
    }

    @Test
    fun `sample truncation and reply fallback from meta work`() {
        val messages = listOf(
            msg("root", timestamp = nowMs - 2 * dayMs),
            msg("reply1", timestamp = nowMs - dayMs, meta = MessageMeta(replyToId = "root")),
            msg("reply2", timestamp = nowMs - 1_000L, meta = MessageMeta(replyToId = "root")),
        )
        val snap = ChannelStatisticsPolicy.compute(
            messages = messages,
            sampleLimit = 3,
            nowEpochMs = nowMs,
            zoneId = utc,
        )
        assertTrue(snap.sampleTruncated)
        assertEquals(2, snap.totalReplies)
        assertEquals(2, snap.topPosts.first { it.messageId == "root" }.replyCount)
    }

    @Test
    fun `daily activity buckets align to UTC days and ignore older posts`() {
        val messages = listOf(
            msg("today", timestamp = nowMs, reactions = listOf(MessageReaction("u1", "❤️"))),
            msg("day13", timestamp = nowMs - 13 * dayMs),
            msg("tooOld", timestamp = nowMs - 14 * dayMs),
        )
        val snap = ChannelStatisticsPolicy.compute(
            messages = messages,
            nowEpochMs = nowMs,
            zoneId = utc,
        )
        assertEquals(14, snap.dailyActivity14d.size)
        assertEquals("12/14", snap.dailyActivity14d.first().label)
        assertEquals(1, snap.dailyActivity14d.first().postCount)
        assertEquals("12/27", snap.dailyActivity14d.last().label)
        assertEquals(1, snap.dailyActivity14d.last().postCount)
        assertEquals(1, snap.dailyActivity14d.last().reactionCount)
        assertEquals(2, snap.dailyActivity14d.sumOf { it.postCount })
    }

    @Test
    fun `formatPreview collapses whitespace and truncates cleanly`() {
        val longText = "word ".repeat(30)
        val preview = ChannelStatisticsPolicy.formatPreview(msg("long", content = longText), maxChars = 20)
        assertTrue(preview.endsWith("…"))
        assertTrue(preview.length <= 20)
        assertFalse(preview.contains("  "))
    }

    @Test
    fun `formatCompactCount formats thresholds cleanly`() {
        assertEquals("0", ChannelStatisticsPolicy.formatCompactCount(-5))
        assertEquals("999", ChannelStatisticsPolicy.formatCompactCount(999))
        assertEquals("1K", ChannelStatisticsPolicy.formatCompactCount(1_000))
        assertEquals("1.2K", ChannelStatisticsPolicy.formatCompactCount(1_240))
        assertEquals("15K", ChannelStatisticsPolicy.formatCompactCount(15_200))
        assertEquals("1M", ChannelStatisticsPolicy.formatCompactCount(1_000_000))
        assertEquals("2.5M", ChannelStatisticsPolicy.formatCompactCount(2_510_000))
    }

    @Test
    fun `top emojis cap at MAX_TOP_EMOJIS and sort by count then emoji`() {
        val reactions = listOf(
            MessageReaction("u1", "a"),
            MessageReaction("u2", "b"),
            MessageReaction("u3", "c"),
            MessageReaction("u4", "d"),
            MessageReaction("u5", "e"),
            MessageReaction("u6", "f"),
            MessageReaction("u7", "g"),
            MessageReaction("u8", "🔥"),
            MessageReaction("u9", "🔥"),
        )
        val snap = ChannelStatisticsPolicy.compute(
            messages = listOf(msg("m1", reactions = reactions)),
            nowEpochMs = nowMs,
            zoneId = utc,
        )
        assertEquals(ChannelStatisticsPolicy.MAX_TOP_EMOJIS, snap.topEmojis.size)
        assertEquals("🔥", snap.topEmojis.first().emoji)
        assertEquals(2, snap.topEmojis.first().count)
    }

    @Test
    fun `mergeWithServer applies authoritative metrics and enriches local E2EE insights`() {
        val localMessages = listOf(
            msg(
                id = "p1",
                content = "  Server   headline  ",
                type = MessageType.TEXT,
                timestamp = nowMs - dayMs,
                reactions = listOf(MessageReaction("u1", "🔥"), MessageReaction("u2", "👍")),
            ),
        )
        val localSnapshot = ChannelStatisticsPolicy.compute(
            messages = localMessages,
            replyCountByMessageId = mapOf("p1" to 3),
            subscriberCount = 10,
            nowEpochMs = nowMs,
            sampleLimit = 1,
            zoneId = utc,
        )
        val server = ChannelStatisticsDto(
            channelId = "ch-1",
            generatedAt = nowMs,
            timezone = "UTC",
            subscriberCount = 200,
            adminCount = 3,
            discussionBound = true,
            totalPosts = 40,
            postsLast7Days = 8,
            postsPrevious7Days = 4,
            postsLast30Days = 25,
            postTrendPercent = 100,
            averagePostsPerDay7d = 8.0 / 7.0,
            dailyActivity14d = listOf(
                ChannelStatsDailyPointDto(date = "2026-12-26", label = "12/26", postCount = 5),
                ChannelStatsDailyPointDto(date = "2026-12-27", label = "12/27", postCount = 3),
            ),
            totalViews = 1_600L,
            viewCountPosts = 40,
            averageViewsPerPost = 40L,
            maxViews = 180L,
            reachPercent = 20.0,
            topPosts = listOf(
                ChannelStatsTopPostDto(messageId = "p-remote", timestamp = nowMs - 2 * dayMs, viewCount = 180L),
                ChannelStatsTopPostDto(messageId = "p1", timestamp = nowMs - dayMs, viewCount = 90L),
            ),
        )

        val merged = ChannelStatisticsPolicy.mergeWithServer(
            localSnapshot = localSnapshot,
            server = server,
            localMessages = localMessages,
            localReplyCounts = mapOf("p1" to 3),
        )

        assertEquals(40, merged.totalPosts)
        assertFalse(merged.sampleTruncated)
        assertEquals(8, merged.postsLast7Days)
        assertEquals(4, merged.postsPrevious7Days)
        assertEquals(25, merged.postsLast30Days)
        assertEquals(100, merged.postTrendPercent)
        assertEquals(40, merged.fetchedViewCountPosts)
        assertEquals(40, merged.viewCandidatePosts)
        assertEquals(1_600L, merged.totalViews)
        assertEquals(40L, merged.averageViewsPerPost)
        assertEquals(180L, merged.maxViews)
        assertEquals(20.0, merged.reachPercent)
        assertNull(merged.engagementRatePercent)
        assertEquals(2, merged.totalReactions)
        assertEquals(3, merged.totalReplies)
        assertEquals(listOf(5, 3), merged.dailyActivity14d.map { it.postCount })
        assertEquals(listOf(2, 0), merged.dailyActivity14d.map { it.reactionCount })
        assertEquals("p-remote", merged.topPosts[0].messageId)
        assertEquals("", merged.topPosts[0].preview)
        assertEquals(0, merged.topPosts[0].reactionCount)
        assertEquals("p1", merged.topPosts[1].messageId)
        assertEquals("Server headline", merged.topPosts[1].preview)
        assertEquals(2, merged.topPosts[1].reactionCount)
        assertEquals(3, merged.topPosts[1].replyCount)
    }

    @Test
    fun `mergeWithServer computes engagement rate only when local history matches server post count`() {
        val localMessages = listOf(
            msg(
                id = "p1",
                timestamp = nowMs - dayMs,
                reactions = listOf(MessageReaction("u1", "👍"), MessageReaction("u2", "🔥")),
            ),
        )
        val localSnapshot = ChannelStatisticsPolicy.compute(
            messages = localMessages,
            replyCountByMessageId = mapOf("p1" to 3),
            subscriberCount = 50,
            nowEpochMs = nowMs,
            sampleLimit = 500,
            zoneId = utc,
        )
        val server = ChannelStatisticsDto(
            channelId = "ch-1",
            totalPosts = 1,
            viewCountPosts = 1,
            totalViews = 50L,
            averageViewsPerPost = 50L,
            maxViews = 50L,
            reachPercent = 100.0,
            dailyActivity14d = listOf(
                ChannelStatsDailyPointDto(date = "2026-12-26", label = "12/26", postCount = 1),
            ),
            topPosts = listOf(ChannelStatsTopPostDto("p1", nowMs - dayMs, 50L)),
        )

        val merged = ChannelStatisticsPolicy.mergeWithServer(
            localSnapshot = localSnapshot,
            server = server,
            localMessages = localMessages,
            localReplyCounts = mapOf("p1" to 3),
        )
        assertEquals(10.0, merged.engagementRatePercent)
    }
}
