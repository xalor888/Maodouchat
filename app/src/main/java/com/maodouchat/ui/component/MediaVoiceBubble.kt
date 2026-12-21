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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.ReplyPreview
import com.maodouchat.domain.messaging.VoicePlayerState
import com.maodouchat.ui.theme.LocalChatBubbleColor
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LocalSentBubbleContent
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.Primary
import com.maodouchat.ui.theme.UnreadRed
import com.maodouchat.domain.messaging.VoiceTranscriptPolicy
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
/**
 * 语音消息气泡（G129 从 `MediaMessageBubbles.kt` 拆出，原 400 行）。
 *
 * 含波形、时长、播放/暂停、未播放红点、播放速度、转写文案。
 *
 * 拆解约束：不抓任何全局单例、不读数据库、不 import `MaodouchatApp`。
 * 纯搬移，不改判断。
 */

@Composable
internal fun VoiceBubble(
    message: Message,
    presentation: MessagePresentation,
    isOwnMessage: Boolean,
    modifier: Modifier,
    showAvatar: Boolean,
    senderName: String? = null,
    onBoundsMeasured: ((IntOffset, IntSize) -> Unit)? = null,
    voiceTranscript: String? = null,
    isTranscribing: Boolean = false,
    onRequestVoiceTranscript: ((String) -> Unit)? = null,
    onCopyVoiceTranscript: ((String) -> Unit)? = null,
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
    /** 点击已读状态图标打开阅读详情。 */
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
    val needsDownload = rememberAttachmentNeedsDownload(
        presentationId = presentation.id,
        attachmentId = attachment?.attachmentId,
        mediaContent = mediaContent,
    )
    LaunchedEffect(presentation.id, attachment?.attachmentId, needsDownload) {
        if (needsDownload) onRequestAttachment?.invoke(message.id)
    }
    val playbackState = rememberVoiceBubblePlaybackState(message.id)
    val isThisPlaying = playbackState.isPlaying
    val isThisActive = playbackState.isActive
    // 该语音是否已播放（气泡未读红点）
    val isVoicePlayed = remember(message.id) { com.maodouchat.util.VoicePlayedStore.isPlayed(context, message.id) }
    val progress = if (isThisActive) playbackState.progress else 0f
    val knownDuration = playbackState.durationMs.takeIf { isThisActive && it > 0L }
        ?: presentation.meta.voiceDurationMs
        ?: 1_000L
    val displaySeconds = com.maodouchat.domain.messaging.VoiceMessageDuration.floorSecondsAtLeastOne(knownDuration) // 无 duration 时默认 1s
    val displayText = com.maodouchat.domain.messaging.VoiceMessageDuration.formatDuration(displaySeconds * 1000L)
    val speedLabel = com.maodouchat.domain.messaging.VoicePlaybackSpeed.formatSpeedLabel(
        if (isThisActive) playbackState.speed else 1f
    )
    val earpiece = if (isThisActive) playbackState.earpiece else false

    // 注意：不再在气泡 onDispose 时停播，LazyColumn 回收滚出视口的气泡会触发 onDispose，
    // 导致滚动阅读历史时正在播放的语音被骤然打断。播放归属聊天屏生命周期：
    // ChatDetailViewModel.onCleared() 统一 VoicePlayer.stop()（返回/退出聊天即停）。
    // 自然播完的连播逻辑走 VoicePlayer 的 onCompletion（见 ChatDetailScreen）。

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
            Box(modifier = Modifier.rememberVoiceBubbleSurface(isOwnMessage, palette, onBoundsMeasured)) {
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.then(
                            if (!needsDownload && transferState == null) {
                                Modifier.clickable {
                                    com.maodouchat.util.VoicePlayer.ensureContext(context)
                                    if (com.maodouchat.util.VoicePlayer.state.value.messageId == message.id) {
                                        com.maodouchat.util.VoicePlayer.togglePlayPause(
                                            message.id,
                                            mediaContent,
                                            context,
                                        )
                                    } else {
                                        com.maodouchat.util.VoicePlayer.play(
                                            message.id,
                                            mediaContent,
                                            context,
                                        )
                                    }
                                }
                            } else Modifier
                        )
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(MaodouDesign.Size.controlDense)
                                .background(
                                    if (isOwnMessage) Color.White else Primary,
                                    CircleShape
                                )
                        ) {
                            Icon(
                                imageVector = if (isThisPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (isThisPlaying) stringResource(R.string.message_pause) else stringResource(R.string.message_play),
                                tint = if (isOwnMessage) Primary else Color.White,
                                modifier = Modifier.size(MaodouDesign.Size.iconMedium)
                            )
                        }

                        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))

                        // 波形来自真实音频 PCM 包络；未下载/解码失败时才回落到稳定占位。
                        val waveHeights = rememberVoiceWaveform(message.id, mediaContent)
                        Box(modifier = Modifier.weight(1f).height(28.dp)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.dense),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.align(Alignment.CenterStart)
                            ) {
                                waveHeights.forEach { h ->
                                    Box(
                                        modifier = Modifier
                                            .width(MaodouDesign.Size.actionProgressWidth)
                                            .height((24 * h).dp)
                                            .background(
                                                if (isOwnMessage) Color.White.copy(alpha = 0.5f)
                                                else Primary.copy(alpha = 0.3f),
                                                RoundedCornerShape(MaodouDesign.Radius.xxs)
                                            )
                                    )
                                }
                            }
                            val activeCount = (waveHeights.size * progress).toInt().coerceIn(0, waveHeights.size)
                            if (activeCount > 0) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.dense),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.align(Alignment.CenterStart)
                                ) {
                                    waveHeights.take(activeCount).forEach { h ->
                                        Box(
                                            modifier = Modifier
                                                .width(MaodouDesign.Size.actionProgressWidth)
                                                .height((24 * h).dp)
                                                .background(
                                                    if (isOwnMessage) Color.White else Primary,
                                                    RoundedCornerShape(MaodouDesign.Radius.xxs)
                                                )
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 播放进度条（仅当前播放中显示，可拖动跳转）
                    if (isThisActive && knownDuration > 0L) {
                        Slider(
                            value = progress.coerceIn(0f, 1f),
                            onValueChange = {
                                com.maodouchat.util.VoicePlayer.seekTo(
                                    message.id,
                                    (it * knownDuration).toLong()
                                )
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = if (isOwnMessage) Color.White else Primary,
                                activeTrackColor = if (isOwnMessage) Color.White else Primary,
                                inactiveTrackColor = if (isOwnMessage) Color.White.copy(alpha = 0.3f) else Primary.copy(alpha = 0.2f)
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = MaodouDesign.Spacing.xxs)
                                .height(20.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.tight))
                    // 状态行统一走 UnifiedBubbleChrome：时长/未播红点走 leading，
                    // 倍速与听筒切换走 trailing，时间/倒计时/状态图标由统一行渲染。
                    BubbleFooterMetaRow(
                        timestampMs = message.timestamp,
                        status = message.status,
                        isOwnMessage = isOwnMessage,
                        showStatusIcon = showStatusIcon,
                        modifier = Modifier.fillMaxWidth(),
                        expiresAt = message.expiresAt,
                        onStatusClick = onStatusClick?.let { click -> { click(message) } },
                        leading = {
                            Text(
                                text = displayText,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isOwnMessage) LocalSentBubbleContent.current else MaterialTheme.colorScheme.onSurface
                            )
                            // 未播语音红点（他人消息、未播放且未在播放中）
                            if (!isOwnMessage && !isVoicePlayed && !isThisPlaying) {
                                Box(modifier = Modifier.size(8.dp).clip(CircleShape).background(UnreadRed))
                            }
                        },
                        trailing = {
                            Spacer(modifier = Modifier.weight(1f))
                            VoiceSpeedControls(
                                isOwnMessage = isOwnMessage,
                                messageId = message.id,
                                mediaContent = mediaContent,
                                speedLabel = speedLabel,
                                earpiece = earpiece,
                                isThisActive = isThisActive,
                                enabled = !needsDownload && transferState == null,
                                context = context,
                            )
                        },
                    )
                }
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
                        modifier = Modifier.align(Alignment.Center).size(MaodouDesign.Size.capsuleHeight)
                            .background(Color.Black.copy(alpha = 0.34f), CircleShape)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.chat_retry), tint = Color.White)
                    }
                } else if (needsDownload) {
                    CircularProgressIndicator(
                        progress = { (transferProgress ?: 0f).coerceIn(0f, 1f) },
                        color = if (isOwnMessage) Color.White else Primary,
                        trackColor = if (isOwnMessage) Color.White.copy(alpha = 0.25f) else Primary.copy(alpha = 0.18f),
                        modifier = Modifier.align(Alignment.Center).size(MaodouDesign.Size.listRowIcon),
                        strokeWidth = MaodouDesign.Stroke.actionProgress
                    )
                }
            }
            val showInlineEntry = VoiceTranscriptPolicy.shouldShowInlineEntry(
                isVoiceMessage = true,
                transcript = voiceTranscript,
                isTranscribing = isTranscribing
            )
            if (showInlineEntry && onRequestVoiceTranscript != null) {
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .width(MaodouDesign.Size.pickerHeight)
                        .clip(RoundedCornerShape(MaodouDesign.Radius.bubbleCard))
                        .background(if (isOwnMessage) Color.White.copy(alpha = 0.18f) else palette.chatInputBackground)
                        .clickable { onRequestVoiceTranscript.invoke(message.id) }
                        .padding(horizontal = MaodouDesign.Spacing.compact, vertical = MaodouDesign.Spacing.micro)
                ) {
                    Text(
                        text = stringResource(R.string.chat_transcribe),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isOwnMessage) LocalSentBubbleContent.current else Primary
                    )
                }
            } else if (isTranscribing || VoiceTranscriptPolicy.hasTranscript(voiceTranscript)) {
                var expanded by remember(message.id) { mutableStateOf(false) }
                val needsToggle = VoiceTranscriptPolicy.needsExpandToggle(voiceTranscript)
                val body = if (isTranscribing) {
                    stringResource(R.string.message_transcribing)
                } else {
                    VoiceTranscriptPolicy.displayText(voiceTranscript, expanded)
                }
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                Column(
                    modifier = Modifier
                        .width(MaodouDesign.Size.pickerHeight)
                        .clip(RoundedCornerShape(MaodouDesign.Radius.bubbleCard))
                        .background(if (isOwnMessage) LocalChatBubbleColor.current.copy(alpha = 0.58f) else palette.chatInputBackground)
                        .padding(horizontal = MaodouDesign.Spacing.compact, vertical = MaodouDesign.Spacing.micro)
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Box(
                            modifier = Modifier.width(MaodouDesign.Size.iconCompact),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (isTranscribing) {
                                // 转写中的呼吸读列表级单一驱动（不再每行一条 infinite transition）。
                                val bubbleMotion = LocalBubbleMotion.current
                                CircularProgressIndicator(
                                    modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator).graphicsLayer {
                                        alpha = 0.45f + 0.55f * (bubbleMotion?.sendingPulse?.value ?: 1f)
                                    },
                                    strokeWidth = MaodouDesign.Stroke.actionIndicator,
                                    color = if (isOwnMessage) LocalSentBubbleContent.current else Primary
                                )
                            }
                        }
                        Text(
                            text = body,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isOwnMessage) LocalSentBubbleContent.current else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (!isTranscribing && VoiceTranscriptPolicy.hasTranscript(voiceTranscript)) {
                        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (needsToggle) {
                                Text(
                                    text = stringResource(
                                        if (expanded) R.string.chat_transcript_collapse
                                        else R.string.chat_transcript_expand
                                    ),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (isOwnMessage) LocalSentBubbleContent.current else Primary,
                                    modifier = Modifier.clickable { expanded = !expanded }
                                )
                            }
                            if (onCopyVoiceTranscript != null) {
                                Text(
                                    text = stringResource(R.string.chat_copy_transcript),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (isOwnMessage) LocalSentBubbleContent.current else Primary,
                                    modifier = Modifier.clickable {
                                        onCopyVoiceTranscript.invoke(
                                            VoiceTranscriptPolicy.normalize(voiceTranscript)
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
            ReactionSummaryRow(message, currentUserId, isOwnMessage, onReactionClick)
        }
    }
}

/**
 * 单条语音气泡专属的播放态切片：
 * 非当前播放消息一律投影为单例 [Idle]，配合 `distinctUntilChanged()` 隔离
 * `VoicePlayer.state` 的 20Hz 进度广播，避免整屏语音气泡跟着一起重组。
 */
internal data class VoiceBubblePlaybackState(
    val isActive: Boolean = false,
    val isPlaying: Boolean = false,
    val progress: Float = 0f,
    val durationMs: Long = 0L,
    val speed: Float = 1f,
    val earpiece: Boolean = false,
) {
    companion object {
        val Idle = VoiceBubblePlaybackState()

        fun from(state: VoicePlayerState, messageId: String): VoiceBubblePlaybackState {
            if (state.messageId != messageId) return Idle
            return VoiceBubblePlaybackState(
                isActive = true,
                isPlaying = state.isPlaying,
                progress = state.progress,
                durationMs = state.durationMs,
                speed = state.speed,
                earpiece = state.earpiece,
            )
        }
    }
}

@Composable
internal fun rememberVoiceBubblePlaybackState(
    messageId: String,
    stateFlow: StateFlow<VoicePlayerState> = com.maodouchat.util.VoicePlayer.state,
): VoiceBubblePlaybackState {
    val flow = remember(stateFlow, messageId) {
        stateFlow
            .map { VoiceBubblePlaybackState.from(it, messageId) }
            .distinctUntilChanged()
    }
    val initial = remember(stateFlow, messageId) {
        VoiceBubblePlaybackState.from(stateFlow.value, messageId)
    }
    val state by flow.collectAsStateWithLifecycle(initialValue = initial)
    return state
}
