package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import com.maodouchat.R
import com.maodouchat.core.model.Chat
import com.maodouchat.ui.theme.GlassSurface
import com.maodouchat.ui.theme.MaodouDesign
import java.util.Calendar

internal enum class ChatListSectionBucket {
    PINNED,
    TODAY,
    YESTERDAY,
    THIS_WEEK,
    EARLIER,
}

internal data class ChatListSection(
    val bucket: ChatListSectionBucket,
    val titleRes: Int,
    val chats: List<Chat>,
)

/**
 * 会话列表分组：置顶优先，其余按最后消息日期分为今天/昨天/本周/更早。
 *
 * 只做展示分组，不改过滤/排序；[chats] 已由 `ChatListVisibleChats` 排好序。
 */
internal fun buildChatListSections(
    chats: List<Chat>,
    nowMs: Long = System.currentTimeMillis(),
): List<ChatListSection> {
    if (chats.isEmpty()) return emptyList()
    val buckets = linkedMapOf<ChatListSectionBucket, MutableList<Chat>>()
    chats.forEach { chat ->
        val bucket = if (chat.pinnedAt > 0L) {
            ChatListSectionBucket.PINNED
        } else {
            chatListSectionBucket(chat.lastMessageTime, nowMs)
        }
        buckets.getOrPut(bucket) { mutableListOf() } += chat
    }
    return buckets.map { (bucket, sectionChats) ->
        ChatListSection(
            bucket = bucket,
            titleRes = when (bucket) {
                ChatListSectionBucket.PINNED -> R.string.chat_pin
                ChatListSectionBucket.TODAY -> R.string.chat_today
                ChatListSectionBucket.YESTERDAY -> R.string.chat_yesterday
                ChatListSectionBucket.THIS_WEEK -> R.string.chat_section_this_week
                ChatListSectionBucket.EARLIER -> R.string.chat_section_earlier
            },
            chats = sectionChats,
        )
    }
}

internal fun chatListSectionBucket(timestampMs: Long, nowMs: Long): ChatListSectionBucket {
    if (timestampMs <= 0L) return ChatListSectionBucket.EARLIER
    val now = Calendar.getInstance().apply { timeInMillis = nowMs }
    val then = Calendar.getInstance().apply { timeInMillis = timestampMs }
    val nowMidnight = now.clone() as Calendar
    nowMidnight.set(Calendar.HOUR_OF_DAY, 0)
    nowMidnight.set(Calendar.MINUTE, 0)
    nowMidnight.set(Calendar.SECOND, 0)
    nowMidnight.set(Calendar.MILLISECOND, 0)
    val thenMidnight = then.clone() as Calendar
    thenMidnight.set(Calendar.HOUR_OF_DAY, 0)
    thenMidnight.set(Calendar.MINUTE, 0)
    thenMidnight.set(Calendar.SECOND, 0)
    thenMidnight.set(Calendar.MILLISECOND, 0)
    val dayDiff = ((nowMidnight.timeInMillis - thenMidnight.timeInMillis) / 86_400_000L).toInt()
    return when {
        dayDiff <= 0 -> ChatListSectionBucket.TODAY
        dayDiff == 1 -> ChatListSectionBucket.YESTERDAY
        dayDiff in 2..6 -> ChatListSectionBucket.THIS_WEEK
        else -> ChatListSectionBucket.EARLIER
    }
}

internal fun chatListTitleWeight(hasUnread: Boolean): FontWeight =
    if (hasUnread) FontWeight.Bold else FontWeight.Medium

internal fun chatListRowBackgroundColor(
    selected: Boolean,
    pinned: Boolean,
    scheme: ColorScheme,
): Color = when {
    selected -> scheme.primaryContainer.copy(alpha = 0.42f)
    pinned -> scheme.secondaryContainer.copy(alpha = 0.38f)
    else -> scheme.surface
}

internal fun chatListPreviewColor(
    typing: Boolean,
    hasDraft: Boolean,
    scheme: ColorScheme,
): Color = if (typing || hasDraft) scheme.primary else scheme.onSurfaceVariant

@Composable
internal fun ChatListSectionHeader(section: ChatListSection) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.chatListSectionTop))
        GlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RectangleShape,
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            borderColor = null,
            blurRadius = MaodouDesign.Glass.blurSurface,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(MaodouDesign.Size.chatListSectionHeaderHeight)
                    .padding(
                        start = MaodouDesign.Spacing.chatRowStart,
                        end = MaodouDesign.Spacing.chatRowEnd,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(section.titleRes),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.chatListSectionBottom))
    }
}
