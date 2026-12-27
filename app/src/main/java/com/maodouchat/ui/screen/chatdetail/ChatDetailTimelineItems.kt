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
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import android.widget.Toast
import com.maodouchat.R
import com.maodouchat.util.RuntimeFlags
import com.maodouchat.domain.conversation.ChatItem
import com.maodouchat.domain.messaging.ChatMessageRowState
import com.maodouchat.ui.component.BubbleGroupPosition
import com.maodouchat.domain.conversation.DEFAULT_QUICK_REACTION
import com.maodouchat.domain.messaging.MessagePreviewText
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.data.local.entity.AttachmentTransferState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.MessageLookupPolicy
import com.maodouchat.domain.messaging.ReplyPreviewPolicy
import com.maodouchat.domain.messaging.forwardPreviewText
import com.maodouchat.ui.theme.MotionSettings
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.domain.conversation.ReadReceiptPolicy
import com.maodouchat.domain.messaging.ReplyPreview
import com.maodouchat.domain.conversation.toggleMessageSelection
import com.maodouchat.core.model.ChatDetailUiState

/**
 * 静态空选择集：给不渲染选中态的调用方（设备基准、冷组合预算测试、单行预览）用。
 * 身份恒定，不会让行参数每次重组都换实例。真实时间线必须传 `ChatDetailDraftState.selection`。
 */
internal val NoMessageSelection: State<Set<String>> = androidx.compose.runtime.mutableStateOf(emptySet())

/**
 * 主时间线的单条 item 渲染（G85 从 `ChatDetailRoute.kt` 拆出，原 231 行）。
 *
 * 刻意做成 `LazyItemScope` 的扩展函数：`Modifier.animateItem` 是 `LazyItemScope` 的成员，
 * 只有待在 `itemsIndexed` 的 lambda 里才有 placement 动画。把它降级成普通 Composable
 * 会让列表重排时的位移动画静默消失，所以用类型系统强制「只能在 LazyColumn 内调用」。
 *
 * 覆盖 `ChatItem` 三种类型：日期分隔胶囊、未读分隔线、消息气泡。
 * Msg 分支内含既有全部判断：选中态、已读数、翻译中、语音转写中、附件进度/错误、
 * 剧透揭示、投票、机器人回调、@提及高亮、阅后即焚标记。
 *
 * 拆解约束：不抓任何全局单例、不读数据库、不 import `MaodouchatApp`；
 * 所有输入经参数显式传入。纯搬移，不改判断。
 *
 * 参数走 `ChatDetailTimelineRowInputs`（只含行内真正读的字段）而不是整块
 * `ChatDetailUiState`：整块 state 在 core/model 里无法标 `@Immutable`（ArchUnit 禁止
 * core 依赖 androidx），编译器判它 unstable，输入框每敲一个字符都会让所有可见气泡重组。
 * `viewModel` 仍然传入，但只做回调，不在本文件里读它的任何状态。
 *
 * @param items 已按时间倒序排好的列表项（`reversedChatItems`）
 * @param inputs 行内需要的状态快照（见 ChatDetailTimelineRowInputs）
 * @param onBubblePlaced 气泡布局完成后回报坐标（粒子动效需要）
 */
@Composable
internal fun LazyItemScope.ChatDetailTimelineItem(
    index: Int,
    item: ChatItem,
    inputs: ChatDetailTimelineRowInputs,
    selection: State<Set<String>>,
    callbacks: ChatDetailTimelineCallbacks,
) {
    // 这是单条 item 的渲染：Route 仍在 LazyColumn 里调 itemsIndexed，
    // 把 (index, item) 传进来，因为 `Modifier.animateItem` 是 LazyItemScope 的扩展，
    // 只有待在 itemsIndexed 的 lambda 里才能用，搬到普通 Composable 会丢 placement 动画。
    val context = androidx.compose.ui.platform.LocalContext.current
    // mediaLabel 是普通 lambda，里面不能调 stringResource；走 LocalResources
    // 读字符串，配置变化时能刷新，lint 也不报 LocalContextGetResourceValueCall。
    val resources = androidx.compose.ui.platform.LocalResources.current
    val previewEncryptedLabel = stringResource(R.string.message_preview_encrypted)
    val replyTargetMissingLabel = stringResource(R.string.chat_reply_target_not_found)
    val replySelfLabel = stringResource(R.string.chat_message_info_you)
    val transcriptCopiedTip = stringResource(R.string.chat_transcript_copied)
    val secretCopyBlockedTip = stringResource(R.string.secret_chat_copy_blocked)
    val contactCardTapHint = stringResource(R.string.chat_contact_card_tap_hint)
    // 行可能被 Compose 跳过重组而保留上一帧的闭包；这里读实时快照，
    // 保证即使发生跳过，内容也来自最新 state（编辑/已读/附件进度不会停在旧值）。
    val liveInputs = androidx.compose.runtime.rememberUpdatedState(inputs)
    val itemPlacementSpec = inputs.motion?.listItemPlacementSpec()
    when (item) {
    is ChatItem.DateSeparator -> {
        Box(modifier = Modifier
            .fillMaxWidth()
            // TG ChatActionCell.java:1811：日期条文本最大宽 = 宽 − 30dp（居中，两侧各 ≥15dp）
            // （:1817 的 272dp 封顶只作用于 isMessageActionSuggestedPostApproval 分支，日期条不适用）
            .padding(horizontal = MaodouDesign.Spacing.chatRowEnd, vertical = MaodouDesign.Spacing.sm)
            .then(
                if (itemPlacementSpec != null) Modifier.animateItem(placementSpec = itemPlacementSpec)
                else Modifier
            ),
            contentAlignment = Alignment.Center) {
            // W45 / W33 P2-2：胶囊抽到 ChatDetailDateSeparator，底色与文字同节点同帧绘制。
            DateSeparatorCapsule(item.label)
        }
    }
    is ChatItem.UnreadSeparator -> {
        // 「以下为未读消息」分隔线；1.74：点击跳转到第一条未读消息
        // TG 式未读分隔条，全宽胶囊条 + 白字（TG 观感，原红线夹文字微信式）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = MaodouDesign.Spacing.tight)
                .then(if (itemPlacementSpec != null) Modifier.animateItem(placementSpec = itemPlacementSpec) else Modifier)
                .clip(RoundedCornerShape(percent = 50))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.82f))
                .clickable { callbacks.jumpToMessage(item.messageId) },
            contentAlignment = Alignment.Center
        ) {
            Text(
                stringResource(R.string.chat_unread_divider),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = Color.White,
                modifier = Modifier.padding(vertical = MaodouDesign.Spacing.hairline)
            )
        }
    }
    is ChatItem.Msg -> {
        val message = item.message
        val row = liveInputs.value
        // 选中集按行订阅：derivedStateOf 只在本行的选中值翻转时失效，
        // 所以「选中第 2 行」只重组新旧两行，其余可见行 0 次。
        // 直接读整个选择集（或在 item lambda 里读）会让所有可见行一起重组。
        val isSelected by remember(message.id, selection) {
            derivedStateOf { message.id in selection.value }
        }
        DisposableEffect(message.id) {
            onDispose { callbacks.onBubbleRemoved(message.id) }
        }
        val isOwn = message.senderId == row.currentUserId
        val isSearchHit = row.searchHitMessageId == message.id ||
            row.navigationHighlightMessageId == message.id
        val meta = remember(message.id, message.content, message.meta) { message.parsedMeta() }
        val displayContent = remember(message.id, message.content) { message.parsedContent() }
        val displayMessage = remember(message, displayContent, meta) {
            message.copy(content = displayContent, meta = meta)
        }
        val canShowSafety = (message.type == MessageType.TEXT || message.type == MessageType.MARKDOWN) &&
            !isOwn &&
            message.id !in row.dismissedSafetyMessageIds
        val groupReadCount = if (
            ReadReceiptPolicy.shouldShowGroupReadCount(
                isGroup = row.chatIsGroup,
                isOwnMessage = isOwn,
                viewerRole = row.myMemberRole,
            )
        ) {
            row.groupReadCounts[message.id]
        } else null
        // 2 分钟连发组：反向列表里时间上更早的消息在 index+1。首/尾位置决定四角，
        // 行间距由 ChatMessageRow 的 2dp/0dp 负责（Murexide 口径）。
        val previousMessage = row.allItems.messageBefore(index)
        val nextMessage = row.allItems.messageAfter(index)
        val groupPosition = remember(
            message.id,
            message.meta,
            previousMessage?.id,
            previousMessage?.meta,
            nextMessage?.id,
            nextMessage?.meta,
        ) {
            BubbleGroupingPolicy.position(message, previousMessage, nextMessage)
        }
        Column(Modifier.fillMaxWidth()) {
        val resolvedSenderName = callbacks.resolveSenderName(message, isOwn)
        val channelPostSignature = if (
            com.maodouchat.domain.groups.ChannelPublisherPolicy.shouldShowPostSignature(
                isChannel = row.isChannelChat,
                signMessages = row.channelSignMessages,
                authorName = resolvedSenderName,
            )
        ) {
            val authorRoleLabel = if (row.channelIncludeCustomTitle) {
                when (com.maodouchat.domain.groups.ChannelPublisherPolicy.roleOf(row.memberRoleByUser[message.senderId])) {
                    com.maodouchat.domain.groups.ChannelPublisherRole.OWNER ->
                        resources.getString(R.string.group_detail_role_owner)
                    com.maodouchat.domain.groups.ChannelPublisherRole.ADMIN ->
                        resources.getString(R.string.group_detail_role_admin)
                    com.maodouchat.domain.groups.ChannelPublisherRole.SUBSCRIBER -> null
                }
            } else {
                null
            }
            com.maodouchat.domain.groups.ChannelPublisherPolicy.formatPostSignature(
                authorName = resolvedSenderName,
                authorTitle = authorRoleLabel,
                includeCustomTitle = row.channelIncludeCustomTitle,
            )
        } else {
            null
        }
        ChatMessageRow(
            state = ChatMessageRowState(
                message = displayMessage,
                isOwn = isOwn,
                showAvatar = groupPosition.isFirstInGroup,
                showSenderName = groupPosition.isFirstInGroup,
                isGroupEdge = groupPosition.isLastInGroup,
                senderName = resolvedSenderName,
                replyToPreview = meta.replyToId?.let { replyToId ->
                    val replyTo = row.messagesById[replyToId]
                    when {
                        replyTo != null -> ReplyPreview(
                            // 1:1 会话里 senderDisplayName(isOwn=false) 恒返回联系人名；回复自己
                            // 的消息时必须显式判定作者，否则引用块会错误显示成对方的昵称。
                            senderName = if (replyTo.senderId == row.currentUserId) {
                                replySelfLabel
                            } else {
                                callbacks.resolveSenderName(replyTo, false) ?: ""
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
                        row.hasMoreOlderMessages -> null
                        else -> ReplyPreview(senderName = "", preview = replyTargetMissingLabel)
                    }
                },
                isSearchHit = isSearchHit,
                animateEntry = index == 0,
                isAnimatingRemoval = message.id == inputs.animatingMessageId,
                isSelected = isSelected,
                selectionMode = row.messageSelectionMode,
                currentUserId = row.currentUserId,
                isVoiceTranscribing = message.id in row.transcribingVoiceMessageIds,
                isTranslating = message.id in row.translatingMessageIds,
                fileTransferProgress = row.fileTransferProgress[message.id],
                fileTransferState = row.fileTransferStates[message.id]
                    ?: AttachmentTransferState.PREPARING.takeIf { message.id in row.preparingAttachmentMessageIds },
                fileTransferError = row.fileTransferErrors[message.id],
                mediaDownloadFailed = message.id in row.mediaDownloadErrorMessageIds,
                safetyWarning = if (canShowSafety) messageSafetyWarning(displayContent, row.localSafetyEnabled) else null,
                isGroupChat = row.isGroupChat,
                groupReadCount = groupReadCount,
                // 0.65 新功能：发送者群内角色（群主/管理员徽章）
                memberRole = if (row.isGroupChat) row.memberRoleByUser[message.senderId] else null,
                secretChatId = if (row.isSecretChat) row.chatId else null,
                waitingForDevice = message.id in row.waitingDeviceMessageIds,
                replyCount = row.replyCounts[message.id] ?: 0,
                channelViewCount = if (row.isChannelChat) row.channelViewCounts[message.id] else null,
                channelPostSignature = channelPostSignature,
                pluginBadges = row.pluginBadges[message.id].orEmpty(),
            ),
            groupPosition = groupPosition,
            onImageClick = { callbacks.onShowFullscreenImage(it) },
            onVideoClick = { callbacks.onShowFullscreenVideo(it) },
            // 群聊回复自动 @ 发送者需要读 inputText，所以整段提到调用方，
            // 行内不再持有输入文本（否则每次敲键都会让所有气泡重组）。
            onReply = { callbacks.onReplyWithMention(message) },
            onReplyPreviewClick = { target ->
                // 点击引用预览跳转到被回复的消息（id 在 meta 中，而非当前消息自身）
                val replyTo = target.parsedMeta().replyToId
                if (!replyTo.isNullOrBlank()) callbacks.jumpToMessage(replyTo)
            },
            onBoundsMeasured = { offset, size -> callbacks.onBubblePlaced(message.id, BubbleBounds(offset, size)) },
            onFileClick = { callbacks.onRequestOpenFile(it.id) },
            onPauseFileTransfer = callbacks.onPauseFileTransfer,
            onResumeFileTransfer = callbacks.onResumeFileTransfer,
            onCancelFileTransfer = callbacks.onCancelFileTransfer,
            onRequestMediaAttachment = callbacks.onRequestMediaAttachment,
            onRequestVoiceTranscript = { id ->
                callbacks.onRequestVoiceTranscript(id)
            },
            onCopyVoiceTranscript = { transcript ->
                // 密聊 + SECRET_COPY_BLOCK 时转写文本不得进入剪贴板。
                if (SecretChatUiPrivacyPolicy.canCopyContent(
                        isSecretChat = liveInputs.value.isSecretChat,
                        copyBlockEnabled = RuntimeFlags.isEnabled(context, RuntimeFlags.SECRET_COPY_BLOCK),
                    )
                ) {
                    callbacks.onCopyTranscript(transcript)
                    Toast.makeText(context, transcriptCopiedTip, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, secretCopyBlockedTip, Toast.LENGTH_SHORT).show()
                }
            },
            onDismissSafety = if (canShowSafety) {
                { callbacks.onDismissSafetyForMessage(message.id) }
            } else null,
            onQuickReaction = { callbacks.onSetMessageReaction(it.id, DEFAULT_QUICK_REACTION) },
            onReactionClick = { msg, emoji -> callbacks.onSetMessageReaction(msg.id, emoji) },
            onPollVote = { pollId, idx -> callbacks.onVotePoll(pollId, idx) },
            onRevealSpoiler = { id -> callbacks.onRevealSpoilerMedia(id) },
            onViewOnceOpened = { id -> callbacks.onMarkViewOnceOpened(id) },
            onInlineKeyboardClick = { msgId, data ->
                val botId = liveInputs.value.messagesById[msgId]?.senderId
                    ?: MessageLookupPolicy.findById(liveInputs.value.messages, msgId)?.senderId
                if (!botId.isNullOrBlank()) callbacks.onSendBotCallback(msgId, botId, data)
            },
            onToggleSelection = {
                callbacks.onToggleSelection(toggleMessageSelection(selection.value, it.id))
            },
            onLongPress = {
                when {
                    isOwn && it.status == MessageStatus.FAILED -> callbacks.onRetryMessage(message)
                    else -> callbacks.onMessageActions(message)
                }
            },
            onWaitingDeviceClick = { callbacks.onRetryMessage(it) },
            // 点击消息内名片 → 打开对方资料（未接线时提示）
            onContactCardClick = { userId ->
                callbacks.onOpenProfile(userId)
            },
            // 点击消息发送者名称 → 打开其资料
            onSenderClick = { userId ->
                callbacks.onOpenProfile(userId)
            },
            // 点击已读状态图标 → 打开阅读详情（仅自己消息）
            onStatusClick = { msg ->
                if (ReadReceiptPolicy.canViewReceipts(
                        viewerId = liveInputs.value.currentUserId,
                        senderId = msg.senderId,
                        isGroup = liveInputs.value.chatIsGroup,
                        viewerRole = liveInputs.value.myMemberRole,
                    )
                ) {
                    callbacks.onShowReadReceipts(msg)
                    callbacks.onLoadReadReceipts(msg.id)
                }
            },
            watermarkBadge = row.watermarkBadges[message.id],
            onWatermarkBadgeClick = callbacks.onWatermarkBadgeClick,
            modifier = if (itemPlacementSpec != null) Modifier.animateItem(placementSpec = itemPlacementSpec) else Modifier
        )
        }
    }
    }
}

/** reverseLayout 下时间上更早的一条消息（跳过日期/未读分隔符）。 */
private fun List<ChatItem>.messageBefore(index: Int): Message? {
    for (i in index + 1 until size) {
        val item = get(i)
        if (item is ChatItem.Msg) return item.message
    }
    return null
}

/** reverseLayout 下时间上更晚的一条消息（跳过日期/未读分隔符）。 */
private fun List<ChatItem>.messageAfter(index: Int): Message? {
    if (isEmpty()) return null
    for (i in minOf(index - 1, lastIndex) downTo 0) {
        val item = get(i)
        if (item is ChatItem.Msg) return item.message
    }
    return null
}
