package com.maodouchat.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.ReplyPreview
import com.maodouchat.ui.theme.LocalChatBubbleColor
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LocalSentBubbleContent
import com.maodouchat.ui.theme.LocalSentBubbleContentSecondary
import com.maodouchat.ui.theme.Primary
import com.maodouchat.domain.messaging.LiveLocationPolicy
import java.util.Locale
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext

/**
 * 位置消息气泡：静态地图占位 + 坐标 + 「导航」按钮（G129 自 `MediaMessageBubbles.kt` 拆出）。
 *
 * 拆解约束：不抓全局单例、不读数据库、不 import `MaodouchatApp`。
 */

// ─── LocationBubble ───
@Composable
internal fun LocationBubble(
    message: Message,
    presentation: MessagePresentation,
    isOwnMessage: Boolean,
    modifier: Modifier,
    showAvatar: Boolean,
    senderName: String?,
    onBoundsMeasured: ((IntOffset, IntSize) -> Unit)?,
    currentUserId: String?,
    onReactionClick: ((String) -> Unit)? = null,
    /** 1.70：点击已读状态图标打开阅读详情。 */
    onStatusClick: ((Message) -> Unit)? = null,
    showStatusIcon: Boolean = true,
    /** 统一引用块：与文本气泡共用 UnifiedBubbleChrome。 */
    replyToPreview: ReplyPreview? = null,
    onReplyPreviewClick: ((Message) -> Unit)? = null,
) {
    val palette = LocalChatPalette.current
    val payload = presentation.location
    if (payload == null) {
        SystemMessageRenderer(stringResource(R.string.message_location_invalid), modifier)
        return
    }
    val context = LocalContext.current
    val openMapFailedText = stringResource(R.string.message_location_open_map_failed)
    val locationLabel = if (payload.label.isBlank() || payload.label == "当前位置") {
        stringResource(R.string.message_location_current)
    } else {
        payload.label
    }
    var liveNow by remember(payload.sessionId, payload.liveUntil) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(payload.sessionId, payload.live, payload.liveUntil) {
        val until = payload.liveUntil
        if (payload.live && until != null) {
            while (liveNow < until) {
                kotlinx.coroutines.delay((until - liveNow).coerceIn(250L, 1_000L))
                liveNow = System.currentTimeMillis()
            }
        }
    }
    val liveActive = payload.live && (payload.liveUntil == null || payload.liveUntil > liveNow)
    val liveRemain = if (liveActive) {
        LiveLocationPolicy.formatRemaining(
            LiveLocationPolicy.remainingFromUntil(payload.liveUntil, liveNow)
        )
    } else ""
    val displayLocationLabel = if (liveActive) {
        stringResource(R.string.message_location_live_active, liveRemain)
    } else locationLabel
    // 位置图标的呼吸脉冲读列表级单一驱动（不再每行一条 infinite transition）。
    val bubbleMotion = LocalBubbleMotion.current
    val bubbleShape = resolveBubbleShape(isOwnMessage, LocalBubbleGroupEdge.current)
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (isOwnMessage) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isOwnMessage) {
            if (showAvatar) Avatar(name = senderName ?: "?", size = AvatarSize.SM, modifier = Modifier.padding(bottom = MaodouDesign.Spacing.xs))
            else Spacer(modifier = Modifier.width(MaodouDesign.Size.avatarSmall))
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
        }
        Column(horizontalAlignment = if (isOwnMessage) Alignment.End else Alignment.Start) {
            if (replyToPreview != null) {
                BubbleReplyQuoteBlock(
                    quotedSender = replyToPreview.senderName,
                    quotedPreview = replyToPreview.preview,
                    // 位置气泡没有独立底色承接引用块，取中性（对方气泡）次级文字色。
                    isOwnMessage = false,
                    onClick = onReplyPreviewClick?.let { click -> { click(message) } },
                )
            }
            Column(
                modifier = Modifier
                    .captureBubbleBounds(onBoundsMeasured)
                    .widthIn(max = 260.dp)
                    .clickable {
                        val label = android.net.Uri.encode(payload.label)
                        val uri = "geo:${payload.latitude},${payload.longitude}?q=${payload.latitude},${payload.longitude}($label)".toUri()
                        runCatching {
                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                        }.onFailure {
                            Toast.makeText(context, openMapFailedText, Toast.LENGTH_SHORT).show()
                        }
                    }
                    .clip(bubbleShape)
                    .background(if (isOwnMessage) LocalChatBubbleColor.current else palette.chatBubbleReceived)
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(104.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = if (isOwnMessage) 0.22f else 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .graphicsLayer {
                                val pulse = 0.72f + 0.28f * (bubbleMotion?.sendingPulse?.value ?: 1f)
                                scaleX = pulse
                                scaleY = pulse
                            }
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), CircleShape)
                    )
                    Icon(Icons.Default.LocationOn, contentDescription = null, tint = if (isOwnMessage) Color.White else Primary, modifier = Modifier.size(42.dp))
                }
                Column(modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.md, vertical = 9.dp)) {
                    Text(displayLocationLabel, style = MaterialTheme.typography.bodyLarge, color = if (isOwnMessage) LocalSentBubbleContent.current else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        String.format(Locale.US, "%.5f, %.5f", payload.latitude, payload.longitude),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isOwnMessage) LocalSentBubbleContentSecondary.current else LocalChatPalette.current.textHint
                    )
                    payload.accuracyMeters?.let {
                        Text(stringResource(R.string.message_location_accuracy, it.toInt().coerceAtLeast(1)), style = MaterialTheme.typography.labelSmall, color = if (isOwnMessage) LocalSentBubbleContentSecondary.current else LocalChatPalette.current.textHint)
                    }
                }
            }
            // 状态行统一走 UnifiedBubbleChrome（静音/时间/倒计时/状态图标）。
            BubbleFooterMetaRow(
                timestampMs = message.timestamp,
                status = message.status,
                isOwnMessage = isOwnMessage,
                showStatusIcon = showStatusIcon,
                modifier = Modifier.padding(top = MaodouDesign.Spacing.xxs, end = MaodouDesign.Spacing.xs),
                isSilent = presentation.meta.silent,
                expiresAt = message.expiresAt,
                onStatusClick = onStatusClick?.let { click -> { click(message) } },
                neutralTint = true,
            )
            ReactionSummaryRow(message, currentUserId, isOwnMessage, onReactionClick)
        }
    }
}
