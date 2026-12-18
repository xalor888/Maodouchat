package com.maodouchat.ui.screen.chatdetail

import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.domain.messaging.ChatMarkdown
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.conversation.isMessageCopyable
import com.maodouchat.domain.conversation.ContactCardMarkerPolicy
import com.maodouchat.domain.messaging.ChatDateDisplay
import com.maodouchat.domain.messaging.MessageShareMimePolicy
import com.maodouchat.domain.messaging.MessageSharePreviewKind
import com.maodouchat.domain.messaging.MessageSharePolicy
import com.maodouchat.domain.messaging.WireEnvelopePreviewPolicy
import com.maodouchat.domain.messaging.copyMessageLabelWithSender
import com.maodouchat.domain.messaging.copyMessageLabelWithSenderTime
import com.maodouchat.domain.messaging.messageSharePreviewKind
import com.maodouchat.util.MediaExport
import com.maodouchat.util.RuntimeFlags
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.core.model.ChatDetailUiState

// 长按弹层的复制/分享按钮组：复制、带发送者/时间复制、系统分享、纯文本/名片/翻译/转写/ID 复制。
@Composable
internal fun ChatDetailMessageCopyActions(
    message: Message,
    state: ChatDetailUiState,
    context: android.content.Context,
    senderName: String?,
    voiceTranscript: String?,
    displayedTranslation: String?,
    chatCopiedMsg: String,
    chatTranslationCopiedMsg: String,
    chatTranscriptCopiedMsg: String,
    chatClipboardMessageLabel: String,
    chatClipboardTranslationLabel: String,
    chatClipboardTranscriptLabel: String,
    onMessageToActions: (Message?) -> Unit,
) {
    // P0-02：密聊 + SECRET_COPY_BLOCK 时，转写文本同样不得进入剪贴板。
    val secretCopyBlocked = !SecretChatUiPrivacyPolicy.canCopyContent(
        isSecretChat = state.isSecretChat == true,
        copyBlockEnabled = RuntimeFlags.isEnabled(context, RuntimeFlags.SECRET_COPY_BLOCK),
    )
    if (isMessageCopyable(message.type, isSecretChat = state.isSecretChat == true, copyBlockEnabled = RuntimeFlags.isEnabled(context, RuntimeFlags.SECRET_COPY_BLOCK))) {
        TextButton(
            onClick = {
                SensitiveClipboard.copyNonSensitive(
                    context = context,
                    label = chatClipboardMessageLabel,
                    text = WireEnvelopePreviewPolicy.redactedIfWire(
                        message.parsedContent(),
                        context.getString(R.string.chat_decrypt_failed)
                    ),
                    reason = SensitiveClipboard.NonSensitiveReason.CHAT_MESSAGE,
                )
                Toast.makeText(context, chatCopiedMsg, Toast.LENGTH_SHORT).show()
                onMessageToActions(null)
            },
            modifier = MessageActionSheetRowModifier
        ) { Text(stringResource(R.string.chat_copy), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
        // 1.73：复制带发送者（引用/记录用，格式「发送者: 内容」）
        TextButton(
            onClick = {
                val sender = senderName ?: ""
                val copied = WireEnvelopePreviewPolicy.redactedIfWire(
                    message.parsedContent(),
                    context.getString(R.string.chat_decrypt_failed)
                )
                val label = copyMessageLabelWithSender(sender, copied)
                SensitiveClipboard.copyNonSensitive(
                    context = context,
                    label = chatClipboardMessageLabel,
                    text = label,
                    reason = SensitiveClipboard.NonSensitiveReason.CHAT_MESSAGE,
                )
                Toast.makeText(context, chatCopiedMsg, Toast.LENGTH_SHORT).show()
                onMessageToActions(null)
            },
            modifier = MessageActionSheetRowModifier
        ) { Text(stringResource(R.string.chat_copy_with_sender), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
        // 1.160：复制带发送者与时间（格式「MM-dd HH:mm 发送者: 内容」）
        TextButton(
            onClick = {
                val sender = senderName ?: ""
                val time = ChatDateDisplay.formatMonthDayTime(message.timestamp, java.util.Locale.getDefault())
                val body = WireEnvelopePreviewPolicy.redactedIfWire(
                    message.parsedContent(),
                    context.getString(R.string.chat_decrypt_failed)
                )
                val label = copyMessageLabelWithSenderTime(time, sender, body)
                SensitiveClipboard.copyNonSensitive(
                    context = context,
                    label = chatClipboardMessageLabel,
                    text = label,
                    reason = SensitiveClipboard.NonSensitiveReason.CHAT_MESSAGE,
                )
                Toast.makeText(context, chatCopiedMsg, Toast.LENGTH_SHORT).show()
                onMessageToActions(null)
            },
            modifier = MessageActionSheetRowModifier
        ) { Text(stringResource(R.string.chat_copy_with_sender_time), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
        // 0.71：Markdown 消息提供「复制为纯文本」（剥离 **、# 等标记）
        if (message.type == MessageType.MARKDOWN) {
            TextButton(
                onClick = {
                    SensitiveClipboard.copyNonSensitive(
                        context = context,
                        label = chatClipboardMessageLabel,
                        text = ChatMarkdown.toPlainText(message.parsedContent()),
                        reason = SensitiveClipboard.NonSensitiveReason.CHAT_MESSAGE,
                    )
                    Toast.makeText(context, chatCopiedMsg, Toast.LENGTH_SHORT).show()
                    onMessageToActions(null)
                },
                modifier = MessageActionSheetRowModifier
            ) { Text(stringResource(R.string.chat_copy_plain), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
        }
        // 1.84：名片消息复制干净文本（不含 [contactUser:...] 标记）
        if (ContactCardMarkerPolicy.containsMarker(message.parsedContent())) {
            TextButton(
                onClick = {
                    val clean = ContactCardMarkerPolicy.stripContactCardMarker(message.parsedContent()).trim()
                    SensitiveClipboard.copyNonSensitive(
                        context = context,
                        label = chatClipboardMessageLabel,
                        text = clean,
                        reason = SensitiveClipboard.NonSensitiveReason.CHAT_MESSAGE,
                    )
                    Toast.makeText(context, chatCopiedMsg, Toast.LENGTH_SHORT).show()
                    onMessageToActions(null)
                },
                modifier = MessageActionSheetRowModifier
            ) { Text(stringResource(R.string.chat_copy_contact_card), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
        }
        if (!displayedTranslation.isNullOrBlank()) {
            TextButton(
                onClick = {
                    SensitiveClipboard.copyNonSensitive(
                        context = context,
                        label = chatClipboardTranslationLabel,
                        text = displayedTranslation,
                        reason = SensitiveClipboard.NonSensitiveReason.CHAT_MESSAGE,
                    )
                    Toast.makeText(context, chatTranslationCopiedMsg, Toast.LENGTH_SHORT).show()
                    onMessageToActions(null)
                },
                modifier = MessageActionSheetRowModifier
            ) { Text(stringResource(R.string.chat_copy_translation), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
        }
    }
    // P1-UI-09：只保留一个分享入口；文本分享与复制同门禁，媒体分享走 FileProvider，
    // 阅后即焚媒体（无论是否已打开）一律不得分享。
    val shareMime = MessageShareMimePolicy.shareMimeType(message.type)
    val blocksViewOnceMedia = MessageSharePolicy.blocksViewOnceMedia(message)
    val canShareText = MessageSharePolicy.canShareText(
        textCopyable = isMessageCopyable(
            message.type,
            isSecretChat = state.isSecretChat == true,
            copyBlockEnabled = RuntimeFlags.isEnabled(context, RuntimeFlags.SECRET_COPY_BLOCK),
        ),
        blocksViewOnceMedia = blocksViewOnceMedia,
    )
    val canShareMedia = MessageSharePolicy.canShareMedia(
        hasFileMime = shareMime != null,
        isSecretChat = state.isSecretChat == true,
        blocksViewOnceMedia = blocksViewOnceMedia,
    )
    if (canShareText || canShareMedia) {
        val chatShareMessageTitle = stringResource(R.string.chat_share_message_title)
        val previewImageLabel = stringResource(R.string.message_preview_image)
        val previewGifLabel = stringResource(R.string.message_preview_gif)
        val previewStickerLabel = stringResource(R.string.message_preview_sticker)
        val previewLocationLabel = stringResource(R.string.message_preview_location)
        val previewFileLabel = stringResource(R.string.message_preview_file)
        val shareFailedLabel = stringResource(R.string.chat_message_share_failed)
        TextButton(
            onClick = {
                val content = message.parsedContent()
                val shared = if (shareMime != null) {
                    MediaExport.share(context, content, shareMime, chatShareMessageTitle)
                } else {
                    val shareText = WireEnvelopePreviewPolicy.redactedIfWire(
                        ChatMarkdown.toPlainText(content).ifBlank {
                            when (messageSharePreviewKind(message.type)) {
                                MessageSharePreviewKind.IMAGE -> previewImageLabel
                                MessageSharePreviewKind.GIF -> previewGifLabel
                                MessageSharePreviewKind.STICKER -> previewStickerLabel
                                MessageSharePreviewKind.LOCATION -> previewLocationLabel
                                MessageSharePreviewKind.FILE -> previewFileLabel
                            }
                        },
                        context.getString(R.string.chat_decrypt_failed),
                    )
                    val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_TEXT, shareText)
                    }
                    val chooser = android.content.Intent.createChooser(shareIntent, chatShareMessageTitle)
                    if (context !is android.app.Activity) chooser.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(chooser) }.isSuccess
                }
                if (!shared) {
                    Toast.makeText(context, shareFailedLabel, Toast.LENGTH_SHORT).show()
                }
                onMessageToActions(null)
            },
            modifier = MessageActionSheetRowModifier
        ) { Text(stringResource(R.string.chat_share_message), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
    }
    if (message.type == MessageType.VOICE && !voiceTranscript.isNullOrBlank() && !secretCopyBlocked) {
        TextButton(
            onClick = {
                SensitiveClipboard.copyNonSensitive(
                    context = context,
                    label = chatClipboardTranscriptLabel,
                    text = voiceTranscript,
                    reason = SensitiveClipboard.NonSensitiveReason.CHAT_MESSAGE,
                )
                Toast.makeText(context, chatTranscriptCopiedMsg, Toast.LENGTH_SHORT).show()
                onMessageToActions(null)
            },
            modifier = MessageActionSheetRowModifier
        ) { Text(stringResource(R.string.chat_copy_transcript), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
    }
    // 1.299：复制消息 ID（反查排障；ID 本身不涉密，密聊也可用）
    TextButton(
        onClick = {
            SensitiveClipboard.copyNonSensitive(
                context = context,
                label = context.getString(R.string.chat_copy_message_id),
                text = message.id,
                reason = SensitiveClipboard.NonSensitiveReason.MESSAGE_ID,
            )
            Toast.makeText(context, chatCopiedMsg, Toast.LENGTH_SHORT).show()
            onMessageToActions(null)
        },
        modifier = MessageActionSheetRowModifier
    ) { Text(stringResource(R.string.chat_copy_message_id), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.onSurface) }
}
