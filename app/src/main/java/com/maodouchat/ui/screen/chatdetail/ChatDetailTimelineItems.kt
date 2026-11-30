package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.widget.Toast
import com.maodouchat.R
import com.maodouchat.domain.conversation.ChatItem
import com.maodouchat.domain.messaging.ChatMessageRowState
import com.maodouchat.domain.conversation.DEFAULT_QUICK_REACTION
import com.maodouchat.domain.messaging.MessagePreviewText
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.data.local.entity.AttachmentTransferState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.MessageLookupPolicy
import com.maodouchat.domain.conversation.MessageTimelineGroupingPolicy
import com.maodouchat.domain.messaging.ReplyPreviewPolicy
import com.maodouchat.domain.messaging.forwardPreviewText
import com.maodouchat.ui.theme.MotionSettings
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.domain.conversation.ReadReceiptPolicy
import com.maodouchat.domain.messaging.ReplyPreview
import com.maodouchat.domain.conversation.toggleMessageSelection
import com.maodouchat.core.model.ChatDetailUiState

/**
 * 主时间线的**单条 item** 渲染（G85 从 `ChatDetailRoute.kt` 拆出，原 231 行）。
 *
 * 刻意做成 `LazyItemScope` 的扩展函数：`Modifier.animateItem` 是 `LazyItemScope` 的成员，
 * 只有待在 `itemsIndexed` 的 lambda 里才有 placement 动画。把它降级成普通 Composable
 * 会让列表重排时的位移动画**静默消失**——所以用类型系统强制「只能在 LazyColumn 内调用」。
 *
 * 覆盖 `ChatItem` 三种类型：日期分隔胶囊、未读分隔线、消息气泡。
 * Msg 分支内含既有全部判断：选中态、已读数、翻译中、语音转写中、附件进度/错误、
 * 剧透揭示、投票、机器人回调、@提及高亮、阅后即焚标记。
 *
 * **拆解约束**：不抓任何全局单例、不读数据库、不 import `MaodouchatApp`；
 * 所有输入经参数显式传入。纯搬移，不改判断。
 *
 * 参数按「一整块 state」传入而不是拆成 30 个字段：调用方（Route）本来就持有
 * `ChatDetailUiState`，拆字段只会让签名膨胀且容易漏传。`viewModel` 同理——
 * 但**只用它做回调**，不在本文件里读它的任何状态。
 *
 * @param items 已按时间倒序排好的列表项（`reversedChatItems`）
 * @param state 聊天 UI 状态
 * @param onBubblePlaced 气泡布局完成后回报坐标（粒子动效需要）
 */
@Composable
internal fun LazyItemScope.ChatDetailTimelineItem(
    index: Int,
    item: ChatItem,
    state: ChatDetailUiState,
    listState: LazyListState,
    motion: MotionSettings,
    selectedMessageIds: Set<String>,
    messageSelectionMode: Boolean,
    animatingMessageId: String?,
    searchResults: List<Message>,
    searchIndex: Int,
    showSearchBar: Boolean,
    viewModel: ChatDetailViewModel,
    onBubblePlaced: (String, BubbleBounds) -> Unit,
    onBubbleRemoved: (String) -> Unit,
    allItems: List<ChatItem>,
    localSafetyEnabled: Boolean,
    onShowFullscreenImage: (Message) -> Unit,
    onShowFullscreenVideo: (Message) -> Unit,
    onCopyTranscript: (String) -> Unit,
    onReplyTo: (Message) -> Unit,
    onDismissSafetyForMessage: (String) -> Unit,
    onToggleSelection: (Set<String>) -> Unit,
    onRetryMessage: (Message) -> Unit,
    onMessageActions: (Message) -> Unit,
    onOpenProfile: (String) -> Unit,
    onShowReadReceipts: (Message) -> Unit,
    navigationHighlightMessageId: String?,
    dismissedSafetyMessageIds: Set<String>,
    messagesById: Map<String, Message>,
    resolveSenderName: (Message, Boolean) -> String?,
) {
    // 这是**单条 item** 的渲染：Route 仍在 LazyColumn 里调 itemsIndexed，
    // 把 (index, item) 传进来——因为 `Modifier.animateItem` 是 LazyItemScope 的扩展，
    // 只有待在 itemsIndexed 的 lambda 里才能用，搬到普通 Composable 会丢 placement 动画。
    val context = androidx.compose.ui.platform.LocalContext.current
    // mediaLabel 是普通 lambda，里面不能调 stringResource；走 LocalResources
    // 读字符串，配置变化时能刷新，lint 也不报 LocalContextGetResourceValueCall。
    val resources = androidx.compose.ui.platform.LocalResources.current
    val previewEncryptedLabel = stringResource(R.string.message_preview_encrypted)
    val replyTargetMissingLabel = stringResource(R.string.chat_reply_target_not_found)
    val replySelfLabel = stringResource(R.string.chat_message_info_you)
    val transcriptCopiedTip = stringResource(R.string.chat_transcript_copied)
    val contactCardTapHint = stringResource(R.string.chat_contact_card_tap_hint)
    val itemPlacementSpec = motion.listItemPlacementSpec()
    when (item) {
    is ChatItem.DateSeparator -> {
        Box(modifier = Modifier
            .fillMaxWidth()
            // TG ChatActionCell.java:1811：日期条文本最大宽 = 宽 − 30dp（居中，两侧各 ≥15dp）
            // （:1817 的 272dp 封顶只作用于 isMessageActionSuggestedPostApproval 分支，日期条不适用）
            .padding(horizontal = 15.dp, vertical = MaodouDesign.Spacing.sm)
            .then(
                if (itemPlacementSpec != null) Modifier.animateItem(placementSpec = itemPlacementSpec)
                else Modifier
            ),
            contentAlignment = Alignment.Center) {
            // 9.270：TG 式日期胶囊——全胶囊形 + 加深半透明（悬浮在壁纸上的磨砂感，
            // 原 12dp 圆角矩形 + 淡半透明），字号收紧更精致
            // W35a：配色必须走 ChatPalette（跟着壁纸换），且不能再乘 alpha——
            // systemMessageBackground 自带 alpha 通道。原先的 inverseOnSurface 是
            // 「反色表面上的前景色」，浅色方案下是近白，压在浅胶囊上只有 1.15:1。
            Text(
                item.label,
                // TG：Theme.java:8414 chat_actionTextPaint = dp(max(16, fontSize) − 2) = 14dp，
                // Theme.java:8132 加粗——此前跟 M3 labelMedium(12sp)/Medium 走
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = LocalChatPalette.current.systemMessageText,
                modifier = Modifier
                    .background(
                        LocalChatPalette.current.systemMessageBackground,
                        RoundedCornerShape(percent = 50)
                    )
                    .padding(horizontal = MaodouDesign.Spacing.md, vertical = 5.dp)
            )
        }
    }
    is ChatItem.UnreadSeparator -> {
        // 1.03：「以下为未读消息」分隔线；1.74：点击跳转到第一条未读消息
        // 9.271：TG 式未读分隔条——全宽胶囊条 + 白字（TG 观感，原红线夹文字微信式）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = MaodouDesign.Spacing.tight)
                .then(if (itemPlacementSpec != null) Modifier.animateItem(placementSpec = itemPlacementSpec) else Modifier)
                .clip(RoundedCornerShape(percent = 50))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.82f))
                .clickable { viewModel.jumpToMessage(item.messageId) },
            contentAlignment = Alignment.Center
        ) {
            Text(
                stringResource(R.string.chat_unread_divider),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = Color.White,
                modifier = Modifier.padding(vertical = 5.dp)
            )
        }
    }
    is ChatItem.Msg -> {
        val message = item.message
        DisposableEffect(message.id) {
            onDispose { onBubbleRemoved(message.id) }
        }
        val isOwn = message.senderId == state.currentUserId
        val isSearchHit = searchResults.getOrNull(searchIndex)?.id == message.id ||
            navigationHighlightMessageId == message.id
        val meta = remember(message.id, message.content, message.meta) { message.parsedMeta() }
        val displayContent = remember(message.id, message.content) { message.parsedContent() }
        val displayMessage = remember(message, displayContent, meta) {
            message.copy(content = displayContent, meta = meta)
        }
        val canShowSafety = (message.type == MessageType.TEXT || message.type == MessageType.MARKDOWN) &&
            !isOwn &&
            message.id !in dismissedSafetyMessageIds
        val groupReadCount = if (
            ReadReceiptPolicy.shouldShowGroupReadCount(
                isGroup = state.chatIsGroup,
                isOwnMessage = isOwn,
                viewerRole = state.myMemberRole,
            )
        ) {
            state.groupReadCounts[message.id]
        } else null
        // 9.264：TG 式分组密度——同一发送者 6 分钟内的连续消息紧凑成组（3dp），
        // 换人/超时/跨分隔符额外补 5dp（总 8dp）；reverseLayout 下时间上更早的
        // 消息在 index+1，本项 top padding 即与它的间隙
        val prevItem = allItems.getOrNull(index + 1)
        val groupedWithPrev = prevItem is ChatItem.Msg &&
            MessageTimelineGroupingPolicy.isGroupedWithPrevious(message, prevItem.message)
        Column(Modifier.fillMaxWidth().padding(top = if (groupedWithPrev) 0.dp else 5.dp)) {
        ChatMessageRow(
            state = ChatMessageRowState(
                message = displayMessage,
                isOwn = isOwn,
                showAvatar = item.showAvatar,
                showSenderName = item.showSenderName,
                isGroupEdge = item.isGroupEdge,
                senderName = resolveSenderName(message, isOwn),
                replyToPreview = meta.replyToId?.let { replyToId ->
                    val replyTo = messagesById[replyToId]
                    when {
                        replyTo != null -> ReplyPreview(
                            // 1:1 会话里 senderDisplayName(isOwn=false) 恒返回联系人名；回复自己
                            // 的消息时必须显式判定作者，否则引用块会错误显示成对方的昵称。
                            senderName = if (replyTo.senderId == state.currentUserId) {
                                replySelfLabel
                            } else {
                                resolveSenderName(replyTo, false) ?: ""
                            },
                            preview = MessagePreviewText.replyOrQuote(
                                message = replyTo,
                                mediaLabel = { type ->
                                    forwardPreviewText(type)?.let { resources.getString(chatMessagePreviewTextResId(it)) }
                                        ?: previewEncryptedLabel
                                },
                                encryptedPlaceholder = previewEncryptedLabel,
                            ).let(ReplyPreviewPolicy::preview)
                        )
                        // 目标可能只是尚未翻页加载；等更早历史翻完仍不存在才按已删除降级。
                        state.hasMoreOlderMessages -> null
                        else -> ReplyPreview(senderName = "", preview = replyTargetMissingLabel)
                    }
                },
                isSearchHit = isSearchHit,
                animateEntry = index == 0,
                isAnimatingRemoval = message.id == animatingMessageId,
                isSelected = message.id in selectedMessageIds,
                selectionMode = messageSelectionMode,
                currentUserId = state.currentUserId,
                isVoiceTranscribing = message.id in state.transcribingVoiceMessageIds,
                isTranslating = message.id in state.translatingMessageIds,
                fileTransferProgress = state.fileTransferProgress[message.id],
                fileTransferState = state.fileTransferStates[message.id]
                    ?: AttachmentTransferState.PREPARING.takeIf { message.id in state.preparingAttachmentMessageIds },
                fileTransferError = state.fileTransferErrors[message.id],
                mediaDownloadFailed = message.id in state.mediaDownloadErrorMessageIds,
                safetyWarning = if (canShowSafety) messageSafetyWarning(displayContent, localSafetyEnabled) else null,
                isGroupChat = state.chat?.isGroup == true,
                groupReadCount = groupReadCount,
                // 0.65 新功能：发送者群内角色（群主/管理员徽章）
                memberRole = if (state.chat?.isGroup == true) state.memberRoleByUser[message.senderId] else null,
                secretChatId = if (state.isSecretChat == true) state.chat?.id else null,
            ),
            onImageClick = { onShowFullscreenImage(it) },
            onVideoClick = { onShowFullscreenVideo(it) },
            onReply = {
                onReplyTo(message)
                // 1.47：群聊回复时自动 @ 发送者（输入未包含时前置，对标微信/QQ）
                if (state.chatIsGroup && message.senderId != state.currentUserId) {
                    val senderName = resolveSenderName(message, false)
                    if (!senderName.isNullOrBlank()) {
                        val mentionToken = "@$senderName"
                        if (!state.inputText.contains(mentionToken)) {
                            val base = state.inputText.trimEnd()
                            viewModel.onInputChange(if (base.isEmpty()) "$mentionToken " else "$base $mentionToken ")
                        }
                    }
                }
            },
            onReplyPreviewClick = { target ->
                // 点击引用预览跳转到被回复的消息（id 在 meta 中，而非当前消息自身）
                val replyTo = target.parsedMeta().replyToId
                if (!replyTo.isNullOrBlank()) viewModel.jumpToMessage(replyTo)
            },
            onBoundsMeasured = { offset, size -> onBubblePlaced(message.id, BubbleBounds(offset, size)) },
            onFileClick = { viewModel.requestOpenFile(it.id) },
            onPauseFileTransfer = viewModel::pauseFileTransfer,
            onResumeFileTransfer = viewModel::resumeFileTransfer,
            onCancelFileTransfer = viewModel::cancelFileTransfer,
            onRequestMediaAttachment = viewModel::requestMediaAttachment,
            onRequestVoiceTranscript = { id ->
                viewModel.requestVoiceTranscription(id)
            },
            onCopyVoiceTranscript = { transcript ->
                val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
                onCopyTranscript(transcript)
                Toast.makeText(context, transcriptCopiedTip, Toast.LENGTH_SHORT).show()
            },
            onDismissSafety = if (canShowSafety) {
                { onDismissSafetyForMessage(message.id) }
            } else null,
            onQuickReaction = { viewModel.setMessageReaction(it.id, DEFAULT_QUICK_REACTION) },
            onReactionClick = { msg, emoji -> viewModel.setMessageReaction(msg.id, emoji) },
            onPollVote = { pollId, idx -> viewModel.votePoll(pollId, idx) },
            onRevealSpoiler = { viewModel.revealSpoilerMedia(it) },
            onViewOnceOpened = { id -> viewModel.markViewOnceOpened(id) },
            onInlineKeyboardClick = { msgId, data ->
                val botId = messagesById[msgId]?.senderId
                    ?: MessageLookupPolicy.findById(state.messages, msgId)?.senderId
                if (!botId.isNullOrBlank()) viewModel.sendBotCallback(msgId, botId, data)
            },
            onToggleSelection = {
                onToggleSelection(toggleMessageSelection(selectedMessageIds, it.id))
            },
            onLongPress = {
                if (it.status == MessageStatus.FAILED && isOwn) onRetryMessage(message)
                else onMessageActions(message)
            },
            // 1.17：点击消息内名片 → 打开对方资料（未接线时提示）
            onContactCardClick = { userId ->
                if (onOpenProfile != null) {
                    onOpenProfile(userId)
                } else {
                    Toast.makeText(context, contactCardTapHint, Toast.LENGTH_SHORT).show()
                }
            },
            // 1.44：点击消息发送者名称 → 打开其资料
            onSenderClick = { userId ->
                if (onOpenProfile != null) {
                    onOpenProfile(userId)
                } else {
                    Toast.makeText(context, contactCardTapHint, Toast.LENGTH_SHORT).show()
                }
            },
            // 1.51：点击已读状态图标 → 打开阅读详情（仅自己消息）
            onStatusClick = { msg ->
                if (ReadReceiptPolicy.canViewReceipts(
                        viewerId = state.currentUserId,
                        senderId = msg.senderId,
                        isGroup = state.chatIsGroup,
                        viewerRole = state.myMemberRole,
                    )
                ) {
                    onShowReadReceipts(msg)
                    viewModel.loadReadReceipts(msg.id)
                }
            },
            modifier = if (itemPlacementSpec != null) Modifier.animateItem(placementSpec = itemPlacementSpec) else Modifier
        )
        }
    }
    }
}
