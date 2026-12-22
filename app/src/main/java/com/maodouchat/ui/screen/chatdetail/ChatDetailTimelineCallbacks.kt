package com.maodouchat.ui.screen.chatdetail

import androidx.compose.runtime.Immutable
import com.maodouchat.core.model.Message

/**
 * 单条时间线 item 的回调集合（1.369 渲染性能）。
 *
 * 行内原来直接收 `ChatDetailViewModel`（编译器判 unstable）以及调用点现场新建的
 * 十几个 lambda（每个 lambda 捕获不稳定值 → 不做记忆化 → 每次重组都是新实例）。
 * 两者都会让 Compose 认为入参变了，`ChatDetailTimelineRowInputs` 再稳定也白搭。
 *
 * 这里把回调收成一个 `@Immutable` 对象，由调用方 `remember` 一次；对象构造后字段不再
 * 变化，身份在整条时间线生命周期内恒定，所以行可以真正跳过重组。
 */
@Immutable
internal class ChatDetailTimelineCallbacks(
    val jumpToMessage: (String) -> Unit,
    val onBubblePlaced: (String, BubbleBounds) -> Unit,
    val onBubbleRemoved: (String) -> Unit,
    val onShowFullscreenImage: (Message) -> Unit,
    val onShowFullscreenVideo: (Message) -> Unit,
    val onCopyTranscript: (String) -> Unit,
    val onReplyWithMention: (Message) -> Unit,
    val onDismissSafetyForMessage: (String) -> Unit,
    val onToggleSelection: (Set<String>) -> Unit,
    val onRetryMessage: (Message) -> Unit,
    val onMessageActions: (Message) -> Unit,
    val onOpenProfile: (String) -> Unit,
    val onShowReadReceipts: (Message) -> Unit,
    val onRequestOpenFile: (String) -> Unit,
    val onPauseFileTransfer: (String) -> Unit,
    val onResumeFileTransfer: (String) -> Unit,
    val onCancelFileTransfer: (String) -> Unit,
    val onRequestMediaAttachment: (String) -> Unit,
    val onRequestVoiceTranscript: (String) -> Unit,
    val onSetMessageReaction: (String, String) -> Unit,
    val onVotePoll: (String, Int) -> Unit,
    val onRevealSpoilerMedia: (String) -> Unit,
    val onMarkViewOnceOpened: (String) -> Unit,
    val onSendBotCallback: (String, String, String) -> Unit,
    val onLoadReadReceipts: (String) -> Unit,
    val resolveSenderName: (Message, Boolean) -> String?,
    val onWatermarkBadgeClick: (WatermarkBadgeUi) -> Unit = {},
)
