package com.maodouchat.ui.screen.chatlist

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.Chat
import com.maodouchat.data.local.entity.ChatDraftEntity
import com.maodouchat.domain.conversation.ChatListAvatarPolicy
import com.maodouchat.domain.conversation.ChatListDisplayNamePolicy
import com.maodouchat.domain.conversation.ChatListItemPreviewPolicy
import com.maodouchat.domain.conversation.ChatListReceiptPolicy
import com.maodouchat.domain.conversation.Receipt
import com.maodouchat.domain.messaging.forwardPreviewText
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.MessageStatusIcon
import com.maodouchat.ui.component.mochi.MaodouStatusChip
import com.maodouchat.ui.screen.chatdetail.chatMessagePreviewTextResId
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.HapticGate
import com.maodouchat.util.RuntimeFlags

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatListItem(
    chat: Chat,
    modifier: Modifier = Modifier,
    draft: ChatDraftEntity? = null,
    typingUserId: String? = null,
    scheduledCount: Int = 0,
    searchQuery: String = "",
    isLocked: Boolean = false,
    isSecret: Boolean = false,
    identityChanged: Boolean = false,
    isDeleting: Boolean = false,
    isSelecting: Boolean = false,
    isSelected: Boolean = false,
    receipt: Receipt? = null,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onBadgeClick: (() -> Unit)? = null
) {
    val displayName = ChatListDisplayNamePolicy.resolve(
        chat, isSecret,
        channelDefault = stringResource(R.string.chat_channel_default_name),
        groupDefault = stringResource(R.string.chat_group),
        unknownLabel = stringResource(R.string.chat_unknown), ownerUserId = com.maodouchat.session.CurrentSession.ownerUserId(),
    )
    val haptic = LocalHapticFeedback.current
    val hapticContext = LocalContext.current
    val motion = LocalMotionSettings.current
    val interactionSource = remember(chat.id) { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.985f else 1f,
        animationSpec = motion.springSpec(dampingRatio = 0.82f, stiffness = 520f),
        label = "chatListPressScale"
    )
    val hasUnread = ChatListReceiptPolicy.showUnreadBadge(chat.unreadCount, chat.markedUnread)
    val unreadLabel = ChatListReceiptPolicy.unreadBadgeText(chat.unreadCount, chat.markedUnread)
    val secretListBlock = isSecret && RuntimeFlags.isEnabled(hapticContext, RuntimeFlags.SECRET_LIST_PREVIEW_BLOCK)
    val draftText = if (isLocked || secretListBlock) null else draft?.text?.takeIf(String::isNotBlank)
    val messagePreview = ChatListItemPreviewPolicy.resolveMessagePreview(
        isLocked = isLocked,
        lockedPreview = stringResource(R.string.chat_lock_list_preview),
        secretBlocked = secretListBlock,
        secretPreview = stringResource(R.string.secret_chat_notification_preview),
        lastMessageType = chat.lastMessageType,
        lastMessage = chat.lastMessage,
        nudgeLabel = stringResource(R.string.message_preview_nudge),
        mediaLabel = forwardPreviewText(chat.lastMessageType)?.let { stringResource(chatMessagePreviewTextResId(it)) },
        encryptedPlaceholder = stringResource(R.string.message_preview_encrypted)
    )
    val typingPreview = if (typingUserId != null && !isLocked && !secretListBlock) stringResource(R.string.chat_typing) else null
    val scheduledLabel = if (scheduledCount > 0 && !isLocked)
        stringResource(R.string.chat_scheduled_list_preview, scheduledCount) else null
    val finalPreview = ChatListItemPreviewPolicy.resolveFinalPreview(
        typingPreview = typingPreview,
        draftPreview = if (!draftText.isNullOrBlank()) stringResource(R.string.chat_draft_prefix) + draftText else null,
        messagePreview = messagePreview,
        scheduledLabel = scheduledLabel
    )
    val formattedTime = rememberFormattedChatTime(chat.lastMessageTime)
    val markReadDesc = stringResource(if (hasUnread) R.string.chat_mark_read else R.string.chat_mark_unread)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = pressScale; scaleY = pressScale }
            .alpha(if (isDeleting) 0.45f else 1f)
            .background(
                when {
                    isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
                    chat.pinnedAt > 0 -> MaterialTheme.colorScheme.surfaceContainerLow
                    else -> MaterialTheme.colorScheme.surface
                }
            )
            .combinedClickable(
                interactionSource = interactionSource,
                onClick = { if (!isDeleting) onClick() },
                onLongClick = {
                    HapticGate.perform(hapticContext, haptic, HapticFeedbackType.LongPress)
                    if (!isDeleting) onLongClick()
                }
            )
            .padding(start = MaodouDesign.Spacing.chatRowStart, top = MaodouDesign.Spacing.contentRowInset, end = MaodouDesign.Spacing.chatRowEnd, bottom = MaodouDesign.Spacing.contentRowInset),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isSelecting) {
            Icon(
                imageVector = if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                contentDescription = null,
                tint = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(MaodouDesign.Size.iconAction)
            )
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
        }
        Avatar(
            name = displayName,
            avatarUrl = ChatListAvatarPolicy.avatarUrl(chat, isSecret, com.maodouchat.session.CurrentSession.ownerUserId()),
            size = AvatarSize.CHAT_LIST,
            isOnline = ChatListAvatarPolicy.showOnlineDot(chat, isSecret, com.maodouchat.session.CurrentSession.ownerUserId())
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.chatAvatarGap))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (searchQuery.isNotBlank()) accentHighlightedText(displayName, searchQuery) else AnnotatedString(displayName),
                    style = ChatListTitleStyle,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (isSecret || chat.isSecret) {
                    Spacer(Modifier.width(MaodouDesign.Spacing.xs))
                    MaodouStatusChip(
                        text = stringResource(R.string.secret_chat_list_indicator),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                if (chat.pinnedAt > 0L) {
                    Spacer(Modifier.width(MaodouDesign.Spacing.xs))
                    Icon(
                        imageVector = Icons.Filled.PushPin,
                        contentDescription = stringResource(R.string.chat_pin),
                        tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                        modifier = Modifier.size(MaodouDesign.Size.chatPinIcon).rotate(40f)
                    )
                }
                Spacer(Modifier.width(MaodouDesign.Spacing.tight))
                Text(
                    text = formattedTime,
                    style = ChatListTimeStyle,
                    color = if (hasUnread && !chat.notificationsMuted) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.dense))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (identityChanged) {
                    Icon(
                        Icons.Outlined.WarningAmber,
                        contentDescription = stringResource(R.string.chat_identity_changed_warning_short),
                        modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator),
                        tint = MaterialTheme.colorScheme.error
                    )
                    Spacer(Modifier.width(MaodouDesign.Spacing.xs))
                }
                if (!draftText.isNullOrBlank() && scheduledLabel == null && typingPreview == null) {
                    Icon(Icons.Outlined.EditNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(MaodouDesign.Size.chatInlineIndicator))
                    Spacer(Modifier.width(MaodouDesign.Spacing.xs))
                }
                Text(
                    text = if (searchQuery.isNotBlank()) accentHighlightedText(finalPreview, searchQuery) else AnnotatedString(finalPreview),
                    style = ChatListSubtitleStyle,
                    color = if (typingPreview != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (receipt?.fromMe == true && scheduledLabel == null && typingPreview == null && draftText.isNullOrBlank()) {
                    Spacer(Modifier.width(MaodouDesign.Spacing.xs))
                    MessageStatusIcon(status = receipt.status, tint = LocalChatPalette.current.textHint)
                }
                if (chat.notificationsMuted) {
                    Spacer(Modifier.width(MaodouDesign.Spacing.tight))
                    Icon(
                        Icons.Outlined.NotificationsOff,
                        contentDescription = null,
                        modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                        tint = MaterialTheme.colorScheme.outline
                    )
                }
                if (hasUnread) {
                    Spacer(Modifier.width(MaodouDesign.Spacing.xs))
                    ChatListUnreadBadge(
                        unreadLabel = unreadLabel,
                        notificationsMuted = chat.notificationsMuted,
                        markReadDesc = markReadDesc,
                        onBadgeClick = onBadgeClick
                    )
                }
            }
        }
    }
}
