package com.maodouchat.ui.screen.chatdetail

import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import android.annotation.SuppressLint
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import com.maodouchat.ui.component.SearchHighlightAccent
import com.maodouchat.ui.component.mochi.MaodouDialog
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.ui.component.rememberSecretPageWatermarkPayload
import com.maodouchat.ui.component.secretPageBlindWatermark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.maodouchat.R
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.ChatDateDisplay
import com.maodouchat.domain.messaging.StarredMessageSearchPolicy
import com.maodouchat.domain.messaging.StarredSearchQueryPolicy
import com.maodouchat.domain.messaging.WireEnvelopePreviewPolicy
import com.maodouchat.domain.messaging.forwardPreviewText
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.EmptyState
import com.maodouchat.core.model.EmptyStateType
import com.maodouchat.ui.component.ShimmerBox
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.RuntimeFlags
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@SuppressLint("LocalContextGetResourceValueCall") // 资源字符串均在回调/协程内读取，非组合作用域
fun StarredMessagesScreen(
    onBack: () -> Unit,
    onOpenMessage: (chatId: String, messageId: String) -> Unit = { _, _ -> },
    viewModel: StarredMessagesViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val motion = LocalMotionSettings.current
    var searchQuery by rememberSaveable { mutableStateOf("") }
    // 1.161：清空全部确认
    var showClearStarredConfirm by rememberSaveable { mutableStateOf(false) }
    val title = if (state.globalScope) {
        stringResource(R.string.settings_starred_messages)
    } else {
        stringResource(R.string.chat_starred_messages)
    }
    val meLabel = stringResource(R.string.chat_sender_me)
    val groupLabel = stringResource(R.string.chat_group)
    val memberLabel = stringResource(R.string.chat_group_member)
    val filteredMessages = remember(state.messages, state.chatsById, state.chat, state.currentUserId, searchQuery, meLabel, groupLabel, memberLabel) {
        StarredMessageSearchPolicy.filter(
            state.messages, state.chatsById, state.chat, state.currentUserId,
            searchQuery, meLabel, groupLabel, memberLabel
        )
    }
    val secretPagePayload = rememberSecretPageWatermarkPayload(
        isSecretChat = state.isSecretChat,
        userId = state.currentUserId,
        chatId = state.secretChatId,
        deviceHint = com.maodouchat.watermark.DeviceHint.androidId(context)
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .secretPageBlindWatermark(secretPagePayload)
    ) {
    if (state.isChatLocked && !state.isChatUnlocked) {
        ChatLockGate(
            chatName = state.chat?.groupName?.takeIf { it.isNotBlank() }
                ?: state.chat?.participants?.firstOrNull { it.id != state.currentUserId }?.displayName
                ?: stringResource(R.string.chat_this_chat),
            onUnlock = { pin, onResult -> viewModel.unlockChatWithPin(pin, onResult) },
            onForgotPin = onBack
        )
    } else {
    Scaffold(
        containerColor = LocalChatPalette.current.chatBackground,
        topBar = {
            TopAppBar(
                title = { Text(title, modifier = Modifier.semantics { heading() }, color = MaterialTheme.colorScheme.onSurface) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = MaterialTheme.colorScheme.primary)
                    }
                },
                actions = {
                    // 1.161：清空全部收藏
                    if (state.messages.isNotEmpty()) {
                        IconButton(onClick = { showClearStarredConfirm = true }) {
                            Icon(Icons.Outlined.DeleteSweep, contentDescription = stringResource(R.string.starred_clear_all), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.shadow(MaodouDesign.Elevation.subtle)
            )
        }
    ) { padding ->
        when {
            state.isLoading -> Column(
                modifier = Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.bubbleBadgeInset)
            ) {
                repeat(6) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md)
                    ) {
                        ShimmerBox(modifier = Modifier.size(MaodouDesign.Size.controlDense), cornerRadius = MaodouDesign.Radius.pill)
                        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)) {
                            ShimmerBox(modifier = Modifier.width(120.dp).height(MaodouDesign.Size.chatInlineIndicator))
                            ShimmerBox(modifier = Modifier.fillMaxWidth(0.8f).height(MaodouDesign.Spacing.md))
                        }
                    }
                }
            }
            state.error != null -> EmptyState(
                title = stringResource(R.string.starred_load_failed),
                subtitle = state.error,
                type = EmptyStateType.NETWORK_ERROR,
                actionText = stringResource(R.string.chat_refresh),
                onAction = { viewModel.load() },
                modifier = Modifier.padding(padding)
            )
            state.messages.isEmpty() -> EmptyState(
                title = stringResource(R.string.starred_empty),
                type = EmptyStateType.GENERIC,
                modifier = Modifier.padding(padding)
            )
            else -> Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = StarredSearchQueryPolicy.filterQuery(it) },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.starred_search_hint)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm)
                )
                if (filteredMessages.isEmpty()) {
                    EmptyState(
                        title = stringResource(R.string.starred_search_empty),
                        type = EmptyStateType.GENERIC,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(filteredMessages, key = { it.id }, contentType = { "starred_${it.type.name}" }) { message ->
                            val scopeChat = state.chatsById[message.chatId] ?: state.chat
                            val starredCopyPreview = message.starredPreview(context)
                            StarredMessageRow(
                                message = message,
                                senderName = senderName(scopeChat, message, state.currentUserId),
                                chatTitle = if (state.globalScope) chatTitle(scopeChat, state.currentUserId) else null,
                                // 1.232：搜索高亮
                                searchQuery = searchQuery,
                                // 1.243：长按复制内容
                                onCopy = {
                                    // P0-02：密聊 + SECRET_COPY_BLOCK 时星标正文不得进入剪贴板。
                                    if (!SecretChatUiPrivacyPolicy.canCopyContent(
                                            isSecretChat = state.isSecretChat,
                                            copyBlockEnabled = RuntimeFlags.isEnabled(context, RuntimeFlags.SECRET_COPY_BLOCK),
                                        )
                                    ) {
                                        Toast.makeText(context, context.getString(R.string.secret_chat_copy_blocked), Toast.LENGTH_SHORT).show()
                                    } else {
                                        SensitiveClipboard.copyNonSensitive(
                                            context = context,
                                            label = context.getString(R.string.settings_starred_messages),
                                            text = starredCopyPreview,
                                            reason = SensitiveClipboard.NonSensitiveReason.CHAT_MESSAGE,
                                        )
                                        Toast.makeText(context, context.getString(R.string.chat_copied), Toast.LENGTH_SHORT).show()
                                    }
                                },
                                onClick = {
                                    if (message.chatId.isNotBlank()) {
                                        onOpenMessage(message.chatId, message.id)
                                    }
                                },
                                onUnstar = { viewModel.unstarMessage(message.id) },
                                modifier = Modifier.animateItem(
                                    fadeInSpec = motion.listItemFadeInSpec(),
                                    fadeOutSpec = motion.listItemFadeOutSpec(),
                                    placementSpec = motion.listItemPlacementSpec()
                                )
                            )
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f), modifier = Modifier.padding(start = MaodouDesign.Size.listIndent))
                        }
                    }
                }
            }
        }
    }
    } // end else(Scaffold)
    } // secret watermark Box

    // 1.161：清空全部收藏确认
    if (showClearStarredConfirm) {
        MaodouDialog(
            onDismissRequest = { showClearStarredConfirm = false },
            title = stringResource(R.string.starred_clear_all),
            message = stringResource(R.string.starred_clear_all_confirm),
            confirmButton = {
                TextButton(onClick = {
                    showClearStarredConfirm = false
                    viewModel.clearAllStarred()
                }) { Text(stringResource(R.string.common_clear), color = LocalChatPalette.current.unreadRed) }
            },
            dismissButton = {
                TextButton(onClick = { showClearStarredConfirm = false }) { Text(stringResource(R.string.common_cancel)) }
            }
        )
    }
}

@Composable
private fun StarredMessageRow(
    message: Message,
    senderName: String,
    chatTitle: String?,
    modifier: Modifier = Modifier,
    // 1.232：搜索高亮
    searchQuery: String = "",
    // 1.243：长按复制内容
    onCopy: (() -> Unit)? = null,
    onClick: () -> Unit,
    onUnstar: () -> Unit
) {
    val context = LocalContext.current
    val locale = remember { Locale.getDefault() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .then(
                if (onCopy != null) Modifier.combinedClickable(onClick = onClick, onLongClick = onCopy)
                else Modifier.clickable(onClick = onClick)
            )
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
        verticalAlignment = Alignment.Top
    ) {
        Avatar(name = senderName, size = AvatarSize.SM)
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.dense)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(senderName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                IconButton(
                    onClick = onUnstar,
                    modifier = Modifier.size(MaodouDesign.Size.iconMedium)
                ) {
                    Icon(Icons.Filled.Star, contentDescription = stringResource(R.string.starred_unstar), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(MaodouDesign.Size.iconSmall))
                }
            }
            if (!chatTitle.isNullOrBlank()) {
                Text(chatTitle, style = MaterialTheme.typography.labelSmall, color = LocalChatPalette.current.textHint, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // 1.232：搜索时高亮匹配关键词
            val previewText = message.starredPreview(context)
            Text(
                if (searchQuery.isNotBlank()) highlightedText(previewText, searchQuery) else androidx.compose.ui.text.AnnotatedString(previewText),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalChatPalette.current.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(ChatDateDisplay.formatChatDateTime(message.timestamp, locale), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
        }
    }
}

@Composable
private fun senderName(chat: Chat?, message: Message, currentUserId: String): String =
    StarredMessageSearchPolicy.senderLabel(
        chat, message, currentUserId,
        stringResource(R.string.chat_sender_me), stringResource(R.string.chat_group_member)
    )

@Composable
private fun chatTitle(chat: Chat?, currentUserId: String): String =
    StarredMessageSearchPolicy.chatTitle(
        chat, currentUserId,
        stringResource(R.string.chat_group), stringResource(R.string.chat_group_member)
    )

@Composable
private fun Message.starredPreview(context: android.content.Context): String =
    forwardPreviewText(type)?.let { stringResource(chatMessagePreviewTextResId(it)) } ?: when (type) {
        MessageType.TEXT, MessageType.MARKDOWN ->
            WireEnvelopePreviewPolicy.redactedIfWire(
                parsedContent(),
                context.getString(R.string.starred_encrypted_message),
            )
        MessageType.REVOKED -> stringResource(R.string.chat_message_revoked_placeholder)
        else -> content
    }

@Composable
private fun highlightedText(text: String, query: String): AnnotatedString {
    val (c, bg) = SearchHighlightAccent
    return com.maodouchat.ui.component.highlightedText(text, query, c, bg)
}
