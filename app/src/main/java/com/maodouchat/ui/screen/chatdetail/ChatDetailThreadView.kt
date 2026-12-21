package com.maodouchat.ui.screen.chatdetail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.MessagePreviewText
import com.maodouchat.domain.messaging.ReplyThreadPolicy
import com.maodouchat.domain.messaging.forwardPreviewText
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 回复话题串视图：全屏覆盖层。
 *
 * - 顶部：返回 + 「回复串」标题 + 回复条数。
 * - 主体：根消息（被删时降级为占位）+ 全部后代回复（时间升序，按层级缩进）。
 * - 底部：输入框；发送时自动 replyTo 根消息。
 * - 点单条回复：关闭串并回到主列表定位（scrollTo + 高亮）。
 */
@Composable
internal fun ChatDetailThreadView(
    state: ChatDetailUiState,
    resolveSenderName: (Message) -> String?,
    onClose: () -> Unit,
    onSend: (Message, String) -> Unit,
    onJumpToMessage: (String) -> Unit,
) {
    val rootId = state.threadRootMessageId ?: return
    val thread = state.threadMessages
    val root = thread.firstOrNull { it.id == rootId }
    val replies = remember(thread, rootId) { thread.filter { it.id != rootId } }
    val depths = remember(thread, rootId) {
        val anchor = root ?: Message(id = rootId, chatId = state.chat?.id.orEmpty(), senderId = "", content = "")
        ReplyThreadPolicy.replyDepths(anchor, replies)
    }
    val listState = rememberLazyListState()
    var input by rememberSaveable(rootId) { mutableStateOf("") }
    var sendPending by remember(rootId) { mutableStateOf(false) }
    val sendLock = remember(rootId) { AtomicBoolean(false) }
    val encryptedLabel = stringResource(R.string.message_preview_encrypted)
    val youLabel = stringResource(R.string.chat_message_info_you)
    val sendHint = stringResource(R.string.chat_thread_send_hint)
    val palette = LocalChatPalette.current
    val resources = LocalResources.current
    val mediaLabel: (com.maodouchat.core.model.MessageType) -> String = { type ->
        forwardPreviewText(type)?.let { resources.getString(chatMessagePreviewTextResId(it)) }
            ?: encryptedLabel
    }

    BackHandler { onClose() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.chatBackground)
            .imePadding()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.xs)
        ) {
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.common_back),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(MaodouDesign.Size.iconMedium)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.chat_reply_thread),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (replies.isNotEmpty()) {
                    Text(
                        text = "${replies.size}",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textHint,
                    )
                }
            }
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.md),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        ) {
            item(key = "root-$rootId") {
                if (root != null) {
                    ThreadMessageCard(
                        message = root,
                        senderName = if (root.senderId == state.currentUserId) youLabel else resolveSenderName(root).orEmpty(),
                        preview = threadPreview(root, mediaLabel, encryptedLabel),
                        depth = 0,
                        isRoot = true,
                        onClick = null,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(MaodouDesign.Radius.control))
                            .background(palette.systemMessageBackground)
                            .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
                    ) {
                        Text(
                            text = stringResource(R.string.chat_thread_root_deleted),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.textHint,
                        )
                    }
                }
            }
            if (replies.isEmpty() && root != null) {
                item(key = "empty-$rootId") {
                    Text(
                        text = stringResource(R.string.chat_thread_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textHint,
                        modifier = Modifier.padding(top = MaodouDesign.Spacing.lg),
                    )
                }
            }
            itemsIndexed(replies, key = { _, message -> message.id }) { _, message ->
                ThreadMessageCard(
                    message = message,
                    senderName = if (message.senderId == state.currentUserId) youLabel else resolveSenderName(message).orEmpty(),
                    preview = threadPreview(message, mediaLabel, encryptedLabel),
                    depth = depths[message.id] ?: 1,
                    isRoot = false,
                    onClick = {
                        onJumpToMessage(message.id)
                    },
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(MaodouDesign.Radius.pill))
                    .background(palette.chatInputBackground)
                    .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.compact),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (input.isBlank()) {
                    Text(
                        text = sendHint,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.chatInputPlaceholder,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = input,
                    onValueChange = {
                        input = it
                        if (it.isNotBlank() && sendLock.get()) {
                            sendLock.set(false)
                            sendPending = false
                        }
                    },
                    singleLine = true,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = sendHint },
                )
            }
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
            IconButton(
                enabled = input.isNotBlank() && !sendPending,
                onClick = {
                    val body = input.trim()
                    if (body.isNotEmpty() && sendLock.compareAndSet(false, true)) {
                        sendPending = true
                        input = ""
                        val target = root ?: Message(
                            id = rootId,
                            chatId = state.chat?.id.orEmpty(),
                            senderId = state.currentUserId,
                            content = "",
                        )
                        onSend(target, body)
                    }
                },
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Send,
                    contentDescription = stringResource(R.string.chat_send),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                )
            }
        }
    }
}

@Composable
private fun ThreadMessageCard(
    message: Message,
    senderName: String,
    preview: String,
    depth: Int,
    isRoot: Boolean,
    onClick: (() -> Unit)?,
) {
    val palette = LocalChatPalette.current
    val indent = MaodouDesign.Spacing.md * depth.coerceIn(0, 4)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = indent),
        verticalAlignment = Alignment.Top,
    ) {
        if (!isRoot && depth > 1) {
            Box(
                modifier = Modifier
                    .padding(top = MaodouDesign.Spacing.xxs, bottom = MaodouDesign.Spacing.xxs)
                    .width(MaodouDesign.Stroke.emphasis)
                    .heightIn(min = MaodouDesign.Size.controlDense)
                    .clip(RoundedCornerShape(MaodouDesign.Radius.xxs))
                    .background(palette.divider)
            )
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(MaodouDesign.Radius.control))
                .background(if (isRoot) palette.chatElevatedSurfaceHigh else palette.chatBubbleReceived)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
        ) {
            if (senderName.isNotBlank()) {
                Text(
                    text = senderName,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = if (isRoot) MaterialTheme.colorScheme.primary else palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = preview,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun threadPreview(
    message: Message,
    mediaLabel: (com.maodouchat.core.model.MessageType) -> String,
    encryptedLabel: String,
): String =
    MessagePreviewText.replyOrQuote(
        message = message,
        mediaLabel = mediaLabel,
        encryptedPlaceholder = encryptedLabel,
    )
