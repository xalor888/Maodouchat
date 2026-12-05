package com.maodouchat.ui.component

import com.maodouchat.core.model.FrequencyWatermark
import com.maodouchat.util.RuntimeFlags
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.SubcomposeAsyncImage
import com.maodouchat.ui.component.OwnerScopedImageKeys
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.ChatDateDisplay
import com.maodouchat.util.MediaCache
import com.maodouchat.ui.theme.LocalChatBubbleColor
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.TextWhite
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 图片消息气泡（G128 从 `MediaMessageBubbles.kt` 拆出；`VideoBubble` 已迁至 `MediaVideoBubble.kt`）。
 *
 * `ImageBubble`：九宫格缩略图 / 点开大图 / 阅后即焚 / 发送态。
 * 其余气泡（位置 / 贴纸 / 语音 / 投票 / 行内键盘）留在 `MediaMessageBubbles.kt`。
 *
 * **拆解约束**：不抓任何全局单例、不读数据库、不 import `MaodouchatApp`；
 * 图片缓存经 `MediaCache`。纯搬移，不改判断。
 */

// ─── ImageBubble ───
@Composable
internal fun ImageBubble(
    message: Message,
    presentation: MessagePresentation,
    isOwnMessage: Boolean,
    modifier: Modifier,
    showAvatar: Boolean,
    senderName: String? = null,
    onImageClick: ((Message) -> Unit)? = null,
    onBoundsMeasured: ((IntOffset, IntSize) -> Unit)? = null,
    transferProgress: Float? = null,
    transferState: String? = null,
    transferError: String? = null,
    onPauseTransfer: ((String) -> Unit)? = null,
    onResumeTransfer: ((String) -> Unit)? = null,
    onCancelTransfer: ((String) -> Unit)? = null,
    onRequestAttachment: ((String) -> Unit)? = null,
    downloadFailed: Boolean = false,
    currentUserId: String? = null,
    onReactionClick: ((String) -> Unit)? = null,
    secretChatId: String? = null,
    onViewOnceOpened: ((String) -> Unit)? = null,
    onRevealSpoiler: ((String) -> Unit)? = null,
    /** 9.302：图片/GIF 气泡此前不渲染发送状态图标（文本/语音/文件都有），
     * 用户发图后看不到已发送/已送达反馈，误以为发图卡死。 */
    onStatusClick: ((Message) -> Unit)? = null,
    showStatusIcon: Boolean = true
) {
    val palette = LocalChatPalette.current
    val context = LocalContext.current
    val attachment = presentation.attachment
    val viewOnce = attachment?.viewOnce == true
    val viewOnceLocked = attachment?.let { viewOnce && !isOwnMessage && it.viewOnceOpened } == true
    val spoilerHidden = attachment?.let { it.spoiler && !it.spoilerRevealed && !isOwnMessage } == true
    val mediaContent = attachment?.uri.orEmpty()
    val needsDownload = remember(presentation.id, attachment?.attachmentId, mediaContent, viewOnceLocked) {
        !viewOnceLocked && attachment?.attachmentId != null && !MediaCache.isReadableLocalUri(context, mediaContent)
    }
    LaunchedEffect(presentation.id, attachment?.attachmentId, needsDownload) {
        if (needsDownload) onRequestAttachment?.invoke(message.id)
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (isOwnMessage) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isOwnMessage) {
            if (showAvatar) {
                Avatar(
                    name = senderName ?: "?",
                    size = AvatarSize.SM,
                    modifier = Modifier.padding(bottom = MaodouDesign.Spacing.xs)
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
            } else {
                Spacer(modifier = Modifier.width(MaodouDesign.Size.composerButton))
            }
        }

        Column(horizontalAlignment = if (isOwnMessage) Alignment.End else Alignment.Start) {
            Box(
                modifier = Modifier
                    .captureBubbleBounds(onBoundsMeasured)
                    .widthIn(max = MaodouDesign.Size.bubbleMediaMaxWidth)
                    // 非对称圆角的 clip 会参与命中测试；可点击层必须留在 clip 外层。
                    .then(
                        if (viewOnceLocked) Modifier
                        else if (spoilerHidden) Modifier.clickable {
                            onRevealSpoiler?.invoke(message.id)
                        }
                        else if (onImageClick != null && !needsDownload && transferState == null) Modifier.clickable {
                            onImageClick(message)
                            if (viewOnce && !isOwnMessage) onViewOnceOpened?.invoke(message.id)
                        } else Modifier
                    )
                    .clip(resolveBubbleShape(isOwnMessage, LocalBubbleGroupEdge.current))
                    .background(if (isOwnMessage) LocalChatBubbleColor.current else palette.chatBubbleReceived)
                    .then(
                        if (!isOwnMessage) Modifier.border(
                            MaodouDesign.Stroke.bubbleBorder,
                            palette.chatBubbleReceivedBorder,
                            resolveBubbleShape(isOwnMessage = false, isGroupEdge = LocalBubbleGroupEdge.current)
                        ) else Modifier
                    )
                    .padding(MaodouDesign.Spacing.xs)
            ) {
                if (viewOnceLocked) {
                    Box(
                        modifier = Modifier
                            .width(MaodouDesign.Size.pickerHeight)
                            .height(MaodouDesign.Size.pickerHeight)
                            .clip(RoundedCornerShape(MaodouDesign.Radius.md))
                            .background(Color.Black.copy(alpha = 0.72f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.view_once_viewed),
                            color = TextWhite,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                } else {
                val secretPayload = remember(secretChatId, currentUserId) {
                    if (secretChatId.isNullOrBlank() || !RuntimeFlags.isEnabled(context, RuntimeFlags.BLIND_WATERMARK)) null
                    else {
                        val dh = com.maodouchat.watermark.DeviceHint.androidId(context)
                        FrequencyWatermark.buildPayload(currentUserId, secretChatId, dh)
                    }
                }
                // 加载失败时允许手动重试：retryAttempt 只参与 ImageRequest 的相等性判断，
                // memoryCacheKey 传 null，避免重试走一条新的缓存键。
                var retryAttempt by remember(presentation.id, mediaContent) { mutableIntStateOf(0) }
                SubcomposeAsyncImage(
                    model = OwnerScopedImageKeys.request(
                        context = LocalContext.current,
                        data = mediaContent.takeUnless { needsDownload },
                        sizeWidth = 1024,
                        sizeHeight = 1024,
                        secretPayload = secretPayload,
                    ).newBuilder()
                        .setParameter("retryAttempt", retryAttempt, memoryCacheKey = null)
                        .build(),
                    contentDescription = stringResource(R.string.message_image),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .width(MaodouDesign.Size.pickerHeight)
                        .height(MaodouDesign.Size.pickerHeight)
                        .clip(RoundedCornerShape(MaodouDesign.Radius.md)),
                    loading = {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(MaodouDesign.Size.iconWide),
                                strokeWidth = MaodouDesign.Stroke.actionIndicator,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    },
                    error = {
                        if (!needsDownload) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                    .clickable { retryAttempt++ },
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs)
                                ) {
                                    Icon(
                                        Icons.Outlined.ErrorOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(MaodouDesign.Size.actionButton)
                                    )
                                    Text(
                                        stringResource(R.string.chat_image_load_failed),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        stringResource(R.string.chat_image_tap_retry),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                )
                if (spoilerHidden && !viewOnceLocked) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.spoiler_tap_to_reveal),
                            color = TextWhite,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
                } // end not viewOnceLocked

                if (transferState != null) {
                    AttachmentTransferOverlay(
                        messageId = message.id,
                        state = transferState,
                        errorCode = transferError,
                        progress = transferProgress,
                        onPause = onPauseTransfer,
                        onResume = onResumeTransfer,
                        onCancel = onCancelTransfer,
                        modifier = Modifier.align(Alignment.Center)
                    )
                } else if (needsDownload && downloadFailed) {
                    IconButton(
                        onClick = { onRequestAttachment?.invoke(message.id) },
                        modifier = Modifier.align(Alignment.Center).size(MaodouDesign.Size.avatarMedium)
                            .background(Color.Black.copy(alpha = 0.56f), CircleShape)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.chat_retry), tint = Color.White)
                    }
                } else if (needsDownload) {
                    CircularProgressIndicator(
                        progress = { (transferProgress ?: 0f).coerceIn(0f, 1f) },
                        color = Color.White,
                        trackColor = Color.Black.copy(alpha = 0.35f),
                        modifier = Modifier.align(Alignment.Center).size(MaodouDesign.Size.capsuleHeight),
                        strokeWidth = MaodouDesign.Stroke.actionProgress
                    )
                }

                // 右下角时间 + 阅后即焚倒计时
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .background(
                            Color.Black.copy(alpha = 0.3f),
                            RoundedCornerShape(MaodouDesign.Radius.sm)
                        )
                        .padding(horizontal = MaodouDesign.Spacing.tight, vertical = MaodouDesign.Spacing.xxs)
                ) {
                    Text(
                        text = ChatDateDisplay.formatHourMinute(message.timestamp),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White
                    )
                    DisappearCountdownLabel(expiresAt = message.expiresAt, isOwnMessage = true)
                    // 9.302：自己的媒体消息补上发送状态图标（与文本/语音/文件气泡一致）
                    if (isOwnMessage && showStatusIcon) {
                        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.dense))
                        if (onStatusClick != null) {
                            Box(modifier = Modifier.clickable { onStatusClick(message) }) {
                                MessageStatusIcon(message.status)
                            }
                        } else {
                            MessageStatusIcon(message.status)
                        }
                    }
                }
            }
            ReactionSummaryRow(message, currentUserId, isOwnMessage, onReactionClick)
        }
    }
}
