package com.maodouchat.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import coil.compose.AsyncImage
import com.maodouchat.R
import com.maodouchat.core.model.FrequencyWatermark
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.ReplyPreview
import com.maodouchat.ui.theme.LocalChatBubbleColor
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.TextWhite
import com.maodouchat.util.MediaCache
import com.maodouchat.util.RuntimeFlags

// ─── VideoBubble ───
@Composable
internal fun VideoBubble(
    message: Message,
    presentation: MessagePresentation,
    isOwnMessage: Boolean,
    modifier: Modifier,
    showAvatar: Boolean,
    senderName: String? = null,
    onVideoClick: ((Message) -> Unit)? = null,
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
    // 9.146：视频补齐阅后即焚/防剧透守卫（此前 VIDEO 完全缺失，ViewOncePolicy.supports 却包含 VIDEO）
    onViewOnceOpened: ((String) -> Unit)? = null,
    onRevealSpoiler: ((String) -> Unit)? = null,
    /** 9.302：与图片气泡一致，补上发送状态图标 */
    onStatusClick: ((Message) -> Unit)? = null,
    showStatusIcon: Boolean = true,
    /** 统一引用块：与文本气泡共用 UnifiedBubbleChrome。 */
    replyToPreview: ReplyPreview? = null,
    onReplyPreviewClick: ((Message) -> Unit)? = null,
) {
    val palette = LocalChatPalette.current
    val context = LocalContext.current
    val attachment = presentation.attachment
    val mediaContent = attachment?.uri.orEmpty()
    val viewOnceLocked = attachment?.viewOnce == true && !isOwnMessage && attachment.viewOnceOpened
    // P1-UI-09：已打开的阅后即焚视频本地文件已销毁，锁定态不得再触发一次下载。
    val needsDownload = remember(presentation.id, attachment?.attachmentId, mediaContent, viewOnceLocked) {
        !viewOnceLocked && attachment?.attachmentId != null && !MediaCache.isReadableLocalUri(context, mediaContent)
    }
    val viewOnce = attachment?.viewOnce == true
    val spoilerHidden = attachment?.let { it.spoiler && !it.spoilerRevealed && !isOwnMessage } == true
    LaunchedEffect(presentation.id, attachment?.attachmentId, needsDownload) {
        if (needsDownload) onRequestAttachment?.invoke(message.id)
    }
    val secretPayload = remember(secretChatId, currentUserId) {
        if (secretChatId.isNullOrBlank() || !RuntimeFlags.isEnabled(context, RuntimeFlags.BLIND_WATERMARK)) null
        else {
            val dh = com.maodouchat.watermark.DeviceHint.androidId(context)
            FrequencyWatermark.buildPayload(currentUserId, secretChatId, dh)
        }
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (isOwnMessage) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isOwnMessage) {
            if (showAvatar) {
                Avatar(name = senderName ?: "?", size = AvatarSize.SM, modifier = Modifier.padding(bottom = MaodouDesign.Spacing.xs))
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
            } else {
                Spacer(modifier = Modifier.width(MaodouDesign.Size.composerButton))
            }
        }

        Column(horizontalAlignment = if (isOwnMessage) Alignment.End else Alignment.Start) {
            if (replyToPreview != null) {
                BubbleReplyQuoteBlock(
                    quotedSender = replyToPreview.senderName,
                    quotedPreview = replyToPreview.preview,
                    isOwnMessage = isOwnMessage,
                    onClick = onReplyPreviewClick?.let { click -> { click(message) } },
                )
            }
            Box(
                modifier = Modifier
                    .captureBubbleBounds(onBoundsMeasured)
                    .widthIn(max = MaodouDesign.Size.bubbleMediaMaxWidth)
                    // 非对称圆角的 clip 会参与命中测试；可点击层必须留在 clip 外层。
                    .then(
                        // 9.146：与 ImageBubble 同构——阅后即焚锁定不可点；防剧透点击揭示；
                        // 正常点击打开视频并标记 view-once 已查看
                        if (viewOnceLocked) Modifier
                        else if (spoilerHidden) Modifier.clickable { onRevealSpoiler?.invoke(message.id) }
                        else if (onVideoClick != null && !needsDownload && transferState == null) Modifier.clickable {
                            onVideoClick(message)
                            if (viewOnce && !isOwnMessage) onViewOnceOpened?.invoke(message.id)
                        } else Modifier
                    )
                    .clip(resolveBubbleShape(isOwnMessage, LocalBubbleGroupEdge.current))
                    .background(if (isOwnMessage) LocalChatBubbleColor.current else palette.chatBubbleReceived)
                    .then(if (!isOwnMessage) Modifier.border(MaodouDesign.Stroke.bubbleBorder, palette.chatBubbleReceivedBorder, resolveBubbleShape(isOwnMessage = false, isGroupEdge = LocalBubbleGroupEdge.current)) else Modifier)
                    .padding(MaodouDesign.Spacing.xs)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (viewOnceLocked) {
                        // 9.146：已查看的阅后即焚视频显示占位（与图片一致），不再渲染缩略图
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(MaodouDesign.Size.videoBubbleHeight)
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
                    // 视频缩略图（用 AsyncImage 加载）
                    AsyncImage(
                        model = OwnerScopedImageKeys.request(
                            context = LocalContext.current,
                            data = mediaContent.takeUnless { needsDownload },
                            sizeWidth = 640,
                            sizeHeight = 360,
                            secretPayload = secretPayload,
                        ),
                        contentDescription = stringResource(R.string.message_video),
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(MaodouDesign.Radius.md)).height(MaodouDesign.Size.videoBubbleHeight)
                    )
                    // 9.146：防剧透视频叠遮罩（与图片一致）
                    if (spoilerHidden) {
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
                    // 播放按钮叠加
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(MaodouDesign.Size.avatarMedium).background(Color.Black.copy(alpha = 0.4f), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = stringResource(R.string.message_play_video),
                            tint = Color.White,
                            modifier = Modifier.size(MaodouDesign.Size.leadingTileSize)
                        )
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
                            onCancel = onCancelTransfer
                        )
                    } else if (needsDownload && downloadFailed) {
                        IconButton(
                            onClick = { onRequestAttachment?.invoke(message.id) },
                            modifier = Modifier.size(MaodouDesign.Size.avatarMedium).background(Color.Black.copy(alpha = 0.56f), CircleShape)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.chat_retry), tint = Color.White)
                        }
                    } else if (needsDownload) {
                        CircularProgressIndicator(
                            progress = { (transferProgress ?: 0f).coerceIn(0f, 1f) },
                            color = Color.White,
                            trackColor = Color.Black.copy(alpha = 0.35f),
                            modifier = Modifier.size(MaodouDesign.Size.capsuleHeight),
                            strokeWidth = MaodouDesign.Stroke.actionProgress
                        )
                    }
                }
                // 右下角时间 + 阅后即焚倒计时：统一走 UnifiedBubbleChrome（媒体遮罩取色）
                BubbleFooterMetaRow(
                    timestampMs = message.timestamp,
                    status = message.status,
                    isOwnMessage = isOwnMessage,
                    showStatusIcon = showStatusIcon,
                    tokens = mediaOverlayBubblePaletteColors(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .background(Color.Black.copy(alpha = 0.3f), RoundedCornerShape(MaodouDesign.Radius.sm))
                        .padding(horizontal = MaodouDesign.Spacing.tight, vertical = MaodouDesign.Spacing.xxs),
                    expiresAt = message.expiresAt,
                    onStatusClick = onStatusClick?.let { click -> { click(message) } },
                    countdownAsOwn = true,
                )
            }
            ReactionSummaryRow(message, currentUserId, isOwnMessage, onReactionClick)
        }
    }
}
