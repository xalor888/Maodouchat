package com.maodouchat.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.maodouchat.R
import com.maodouchat.domain.messaging.ChatDateDisplay
import com.maodouchat.domain.messaging.MediaCenterDisplay
import com.maodouchat.domain.messaging.ReplyPreview
import com.maodouchat.data.local.entity.AttachmentTransferState
import com.maodouchat.core.model.Message
import com.maodouchat.ui.theme.LocalChatBubbleColor
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LocalSentBubbleContent
import com.maodouchat.ui.theme.LocalSentBubbleContentSecondary
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.Primary
import com.maodouchat.ui.theme.UnreadRed

/** File renderer driven only by mapped presentation data and UI callbacks. */

@Composable
internal fun FileMessageRenderer(
    message: Message,
    presentation: MessagePresentation,
    isOwnMessage: Boolean,
    modifier: Modifier,
    showAvatar: Boolean,
    senderName: String? = null,
    onBoundsMeasured: ((IntOffset, IntSize) -> Unit)? = null,
    onFileClick: ((Message) -> Unit)? = null,
    transferProgress: Float? = null,
    transferState: String? = null,
    transferError: String? = null,
    onPauseTransfer: ((String) -> Unit)? = null,
    onResumeTransfer: ((String) -> Unit)? = null,
    onCancelTransfer: ((String) -> Unit)? = null,
    currentUserId: String? = null,
    onReactionClick: ((String) -> Unit)? = null,
    onStatusClick: ((Message) -> Unit)? = null,
    showStatusIcon: Boolean = true,
    /** 统一引用块：与文本气泡共用 UnifiedBubbleChrome。 */
    replyToPreview: ReplyPreview? = null,
    onReplyPreviewClick: ((Message) -> Unit)? = null,
) {
    val palette = LocalChatPalette.current
    val file = presentation.file
    val fileName = file?.name ?: stringResource(R.string.message_file)
    val fileDetails = remember(file, presentation.timestamp) {
        val mime = file?.mimeType
            ?.substringAfterLast('/')
            ?.uppercase()
            ?.takeIf { it.isNotBlank() && it != "OCTET-STREAM" }
        val size = file?.sizeBytes?.takeIf { it > 0 }?.let(MediaCenterDisplay::formatPresentationFileSize)
        val time = ChatDateDisplay.formatHourMinute(presentation.timestamp)
        listOfNotNull(mime, size, time).joinToString(" · ")
    }
    val transferStatus = transferState?.let { fileTransferStatusText(it, transferError) }
    val controlTint = if (isOwnMessage) Color.White else Primary

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = if (isOwnMessage) androidx.compose.foundation.layout.Arrangement.End else androidx.compose.foundation.layout.Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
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
                    .then(if (onFileClick != null && transferState == null) Modifier.clickable { onFileClick(message) } else Modifier)
                    .clip(resolveBubbleShape(isOwnMessage, LocalBubbleGroupEdge.current))
                    .background(if (isOwnMessage) LocalChatBubbleColor.current else palette.chatBubbleReceived)
                    .then(
                        if (!isOwnMessage) Modifier.border(
                            MaodouDesign.Stroke.bubbleBorder,
                            palette.chatBubbleReceivedBorder,
                            resolveBubbleShape(isOwnMessage = false, isGroupEdge = LocalBubbleGroupEdge.current),
                        ) else Modifier,
                    )
                    .padding(horizontal = MaodouDesign.Spacing.rowGutter, vertical = MaodouDesign.Spacing.compact),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(MaodouDesign.Size.compactButtonHeight)
                            .background(if (isOwnMessage) Color.White else Primary.copy(alpha = 0.12f), RoundedCornerShape(MaodouDesign.Radius.xs)),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.InsertDriveFile,
                            contentDescription = stringResource(R.string.message_file),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(MaodouDesign.Size.iconMedium),
                        )
                    }
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            fileName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isOwnMessage) LocalSentBubbleContent.current else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            fileDetails,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isOwnMessage) LocalSentBubbleContentSecondary.current else LocalChatPalette.current.textHint,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        transferStatus?.let { status ->
                            Text(
                                status,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (transferState == AttachmentTransferState.FAILED) {
                                    if (isOwnMessage) Color.White else UnreadRed
                                } else if (isOwnMessage) LocalSentBubbleContentSecondary.current else LocalChatPalette.current.textHint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        transferProgress?.let { progress ->
                            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.iconGap))
                            LinearProgressIndicator(
                                progress = { progress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(MaodouDesign.Size.actionProgressWidth),
                                color = if (isOwnMessage) Color.White else Primary,
                                trackColor = if (isOwnMessage) Color.White.copy(alpha = 0.25f) else Primary.copy(alpha = 0.14f),
                            )
                        }
                        FileTransferActions(
                            messageId = presentation.id,
                            state = transferState,
                            tint = controlTint,
                            onPause = onPauseTransfer,
                            onResume = onResumeTransfer,
                            onCancel = onCancelTransfer,
                        )
                    }
                    // 时间已并入 fileDetails 行，这里只统一渲染倒计时 + 状态图标。
                    BubbleFooterMetaRow(
                        timestampMs = presentation.timestamp,
                        status = presentation.status,
                        isOwnMessage = isOwnMessage,
                        showStatusIcon = showStatusIcon,
                        showTimestamp = false,
                        expiresAt = presentation.expiresAt,
                        onStatusClick = onStatusClick?.let { click -> { click(message) } },
                    )
                }
            }
            ReactionSummaryRow(message, currentUserId, isOwnMessage, onReactionClick)
        }
    }
}
