package com.maodouchat.ui.screen.chatdetail.group

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollAction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageReaction
import com.maodouchat.core.model.MessageType
import com.maodouchat.data.repository.ChannelStatisticsLoadResult
import com.maodouchat.data.repository.ChannelStatisticsSource
import com.maodouchat.domain.groups.ChannelStatisticsPolicy
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChannelStatsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val nowMs = Instant.parse("2026-12-27T12:00:00Z").toEpochMilli()
    private val dayMs = 86_400_000L

    @Test
    fun `non-channel state shows guard copy`() {
        compose.setContent {
            ChannelStatsContent(
                channelName = "Regular Group",
                username = null,
                subscriberCount = 12,
                adminCount = 2,
                isChannel = false,
                isLoading = false,
                loadFailed = false,
                loadResult = null,
                onRetry = {},
                onOpenMessage = {},
            )
        }
        compose.onNodeWithText(context.getString(R.string.channel_stats_not_channel)).assertIsDisplayed()
    }

    @Test
    fun `error state renders retry action`() {
        var retries = 0
        compose.setContent {
            ChannelStatsContent(
                channelName = "News",
                username = "maodou_news",
                subscriberCount = 120,
                adminCount = 1,
                isChannel = true,
                isLoading = false,
                loadFailed = true,
                loadResult = null,
                onRetry = { retries++ },
                onOpenMessage = {},
            )
        }
        compose.onNodeWithText(context.getString(R.string.channel_stats_load_failed)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.channel_stats_retry)).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `empty channel displays empty state and private badge`() {
        val snapshot = ChannelStatisticsPolicy.compute(
            messages = emptyList(),
            subscriberCount = 5,
            nowEpochMs = nowMs,
            zoneId = ZoneOffset.UTC,
        )
        compose.setContent {
            ChannelStatsContent(
                channelName = "Internal Notes",
                username = null,
                subscriberCount = 5,
                adminCount = 1,
                isChannel = true,
                isLoading = false,
                loadFailed = false,
                loadResult = ChannelStatisticsLoadResult(snapshot = snapshot, discussionBound = false),
                onRetry = {},
                onOpenMessage = {},
            )
        }
        compose.onNodeWithText(context.getString(R.string.channel_stats_private_badge)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.channel_stats_discussion_none)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.channel_stats_empty_title)).assertIsDisplayed()
    }

    @Test
    fun `populated channel displays metrics breakdown reactions and navigates on top post click`() {
        val messages = listOf(
            Message(
                id = "post-1",
                chatId = "ch-1",
                senderId = "owner",
                content = "Release 2.0 notes",
                type = MessageType.TEXT,
                timestamp = nowMs - dayMs,
                editedAt = nowMs - 1_000L,
                starred = true,
                reactions = listOf(MessageReaction("u1", "👍"), MessageReaction("u2", "🔥")),
            ),
            Message(
                id = "post-2",
                chatId = "ch-1",
                senderId = "owner",
                content = "",
                type = MessageType.IMAGE,
                timestamp = nowMs - 8 * dayMs,
                meta = MessageMeta(forwardedFrom = "Origin"),
            ),
        )
        val snapshot = ChannelStatisticsPolicy.compute(
            messages = messages,
            viewCounts = mapOf("post-1" to 100L),
            replyCountByMessageId = mapOf("post-1" to 5),
            subscriberCount = 200,
            nowEpochMs = nowMs,
            sampleLimit = 2,
            zoneId = ZoneOffset.UTC,
            viewCandidatePosts = 2,
        )
        var openedMessageId: String? = null
        compose.setContent {
            ChannelStatsContent(
                channelName = "Maodou News",
                username = "maodou_news",
                subscriberCount = 200,
                adminCount = 2,
                isChannel = true,
                isLoading = false,
                loadFailed = false,
                loadResult = ChannelStatisticsLoadResult(
                    snapshot = snapshot,
                    viewsLoadFailedCount = 1,
                    discussionBound = true,
                ),
                onRetry = {},
                onOpenMessage = { openedMessageId = it },
            )
        }

        compose.onNodeWithText("@maodou_news").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.channel_stats_discussion_linked)).assertIsDisplayed()
        compose.onNodeWithText(
            context.resources.getQuantityString(R.plurals.channel_stats_sample_truncated_hint, 2, 2),
        ).assertIsDisplayed()
        compose.onNodeWithText(
            context.getString(R.string.channel_stats_views_partial, 1, 2),
        ).assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("50.0%"))
        compose.onNodeWithText("50.0%").assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(
            hasText(context.getString(R.string.channel_stats_activity_title)),
        )
        compose.onNodeWithText(context.getString(R.string.channel_stats_activity_title)).assertIsDisplayed()

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Release 2.0 notes"))
        compose.onNodeWithText("Release 2.0 notes").performClick()
        assertEquals("post-1", openedMessageId)
    }

    @Test
    fun `views unavailable banner appears when remote views all failed`() {
        val snapshot = ChannelStatisticsPolicy.compute(
            messages = listOf(
                Message(
                    id = "post-1",
                    chatId = "ch-1",
                    senderId = "owner",
                    content = "Offline post",
                    type = MessageType.TEXT,
                    timestamp = nowMs - dayMs,
                ),
            ),
            viewCounts = emptyMap(),
            subscriberCount = 50,
            nowEpochMs = nowMs,
            zoneId = ZoneOffset.UTC,
            viewCandidatePosts = 1,
        )
        compose.setContent {
            ChannelStatsContent(
                channelName = "Offline Channel",
                username = null,
                subscriberCount = 50,
                adminCount = 1,
                isChannel = true,
                isLoading = false,
                loadFailed = false,
                loadResult = ChannelStatisticsLoadResult(snapshot = snapshot, viewsLoadFailedCount = 1),
                onRetry = {},
                onOpenMessage = {},
            )
        }
        compose.onNodeWithText(context.getString(R.string.channel_stats_views_unavailable)).assertIsDisplayed()
    }

    @Test
    fun `renders server authoritative subscriber and admin counts when loaded`() {
        val snapshot = ChannelStatisticsPolicy.compute(
            messages = emptyList(),
            subscriberCount = 1200,
            nowEpochMs = nowMs,
            zoneId = ZoneOffset.UTC,
        )
        val result = ChannelStatisticsLoadResult(
            snapshot = snapshot,
            discussionBound = true,
            source = ChannelStatisticsSource.SERVER_AUTHORITATIVE,
            subscriberCount = 1200,
            adminCount = 4,
        )
        compose.setContent {
            ChannelStatsContent(
                channelName = "Broadcast",
                username = "broadcast",
                subscriberCount = result.subscriberCount ?: 10,
                adminCount = result.adminCount ?: 1,
                isChannel = true,
                isLoading = false,
                loadFailed = false,
                loadResult = result,
                onRetry = {},
                onOpenMessage = {},
            )
        }
        compose.onNodeWithText(
            context.getString(R.string.channel_stats_roles_summary, "1.2K", "4"),
        ).assertIsDisplayed()
    }
}
