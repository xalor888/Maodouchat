package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.util.RuntimeFlags
import android.net.Uri
import android.util.Log
import androidx.lifecycle.viewModelScope
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.ViewOncePolicy
import com.maodouchat.util.MediaCache
import com.maodouchat.domain.messaging.MessageLookupPolicy
import com.maodouchat.domain.messaging.withEncodedMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch


fun ChatDetailViewModel.revealSpoilerMedia(messageId: String) {
    if (messageId.isBlank()) return
    val current = MessageLookupPolicy.findById(_uiState.value.messages, messageId) ?: return
    val currentMeta = current.parsedMeta()
    if (!currentMeta.spoilerMedia || currentMeta.spoilerRevealed) return
    val revealed = current.withEncodedMeta(currentMeta.copy(spoilerRevealed = true))
    _uiState.update { state ->
        state.copy(
            messages = state.messages.map { msg ->
                if (msg.id != messageId) msg
                else {
                    val meta = msg.parsedMeta()
                    if (!meta.spoilerMedia || meta.spoilerRevealed) msg
                    else msg.withEncodedMeta(meta.copy(spoilerRevealed = true))
                }
            }
        )
    }
    persistLocalMediaMeta(revealed)
}

fun ChatDetailViewModel.markViewOnceOpened(messageId: String) {
    if (messageId.isBlank()) return
    val current = MessageLookupPolicy.findById(_uiState.value.messages, messageId) ?: return
    val opened = ViewOncePolicy.markOpened(current)
    if (opened == current) return
    _uiState.update { state ->
        val updated = state.messages.map { msg ->
            if (msg.id != messageId) msg
            else ViewOncePolicy.markOpened(msg)
        }
        state.copy(messages = updated)
    }
    viewModelScope.launch(Dispatchers.IO) {
        val persisted = try {
            messageRepo.persistLocalMediaMeta(opened)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (!persisted) {
            Log.w("ChatDetailViewModel", "Failed to persist view-once opened state for $messageId")
        }
        // 删除媒体须与 ensureLocalAttachment 同锁串行，并发自动下载会把
        // 刚被擦除的阅后即焚媒体重新写回缓存（隐私失效），或在下载中途删出残缺文件
        attachmentDownloadCoordinator.withAttachmentLock(messageId) {
            runCatching {
                com.maodouchat.util.MediaCache.deleteCachedMediaForMessage(getApplication(), messageId)
            }
        }
    }
}

internal fun ChatDetailViewModel.persistLocalMediaMeta(message: Message) {
    viewModelScope.launch(Dispatchers.IO) {
        val ok = try {
            messageRepo.persistLocalMediaMeta(message)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (!ok) {
            Log.w("ChatDetailViewModel", "Failed to persist local media metadata for ${message.id}")
        }
    }
}

fun ChatDetailViewModel.sendImage(uri: Uri, fixedMessageId: String? = null) {
    if (!RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.IMAGE_SEND)) {
        _uiState.update { it.copy(errorMessage = text(R.string.image_send_disabled)) }
        return
    }
    sendEncryptedAttachment(uri, MessageType.IMAGE, fixedMessageId = fixedMessageId)
}
fun ChatDetailViewModel.sendViewOnceImage(uri: Uri) {
    if (_uiState.value.chatIsGroup) {
        _uiState.update { it.copy(groupEncryptionWarning = text(R.string.view_once_direct_only)) }
        return
    }
    if (!RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.VIEW_ONCE)) {
        _uiState.update { it.copy(groupEncryptionWarning = text(R.string.view_once_disabled)) }
        return
    }
    sendEncryptedAttachment(uri, MessageType.IMAGE, viewOnce = true)
}
fun ChatDetailViewModel.sendViewOnceVideo(uri: Uri) {
    if (_uiState.value.chatIsGroup) {
        _uiState.update { it.copy(groupEncryptionWarning = text(R.string.view_once_direct_only)) }
        return
    }
    if (!RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.VIEW_ONCE)) {
        _uiState.update { it.copy(groupEncryptionWarning = text(R.string.view_once_disabled)) }
        return
    }
    sendEncryptedAttachment(uri, MessageType.VIDEO, viewOnce = true)
}
fun ChatDetailViewModel.sendSpoilerImage(uri: Uri) {
    if (!RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.SPOILER_MEDIA)) {
        _uiState.update { it.copy(errorMessage = text(R.string.spoiler_media_disabled)) }
        return
    }
    sendEncryptedAttachment(uri, MessageType.IMAGE, spoilerMedia = true)
}
fun ChatDetailViewModel.sendSpoilerVideo(uri: Uri) {
    if (!RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.SPOILER_MEDIA)) {
        _uiState.update { it.copy(errorMessage = text(R.string.spoiler_media_disabled)) }
        return
    }
    sendEncryptedAttachment(uri, MessageType.VIDEO, spoilerMedia = true)
}
fun ChatDetailViewModel.sendGif(uri: Uri) {
    if (!RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.GIF_SEND)) {
        _uiState.update { it.copy(errorMessage = text(R.string.gif_send_disabled)) }
        return
    }
    sendEncryptedAttachment(uri, MessageType.GIF)
}
fun ChatDetailViewModel.sendVideo(uri: Uri, fixedMessageId: String? = null) {
    if (!RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.VIDEO_SEND)) {
        _uiState.update { it.copy(errorMessage = text(R.string.video_send_disabled)) }
        return
    }
    sendEncryptedAttachment(uri, MessageType.VIDEO, fixedMessageId = fixedMessageId)
}
fun ChatDetailViewModel.sendFile(uri: Uri, fixedMessageId: String? = null) {
    if (!RuntimeFlags.isEnabled(getApplication(), RuntimeFlags.FILE_SHARE)) {
        _uiState.update { it.copy(errorMessage = text(R.string.file_share_disabled)) }
        return
    }
    sendEncryptedAttachment(uri, MessageType.FILE, fixedMessageId = fixedMessageId)
}

/**
 * 多选出来的一批附件：逐个走上面那三条单附件流水线。
 *
 * 两个关键点：
 * 1. 每份一个独立的 messageId（也就是 `AttachmentIntent.idempotencyKey`）。
 *    复用同一个 key 的话，后几份会被幂等去重吞掉，用户选了 3 张只发出 1 张。
 * 2. 预生成 messageId 是必须的。`sendEncryptedAttachment` 有一道守卫：
 *    「已有附件正在准备中（`preparingAttachmentMessageIds.isNotEmpty()`）且没有指定 messageId 就不发」，那是防用户连点发送键的。
 *    批量发送时第一份会把自己的 id 加入 `preparingAttachmentMessageIds`，后面几份若被守卫拦下就只剩一张发出去了。
 *    指定了 messageId 就绕开了这道守卫（守卫只拦「没指定 id 的新发」）。
 *
 * 这里没有把 `AttachmentIntent` 改成多 URI 形态，那会波及
 * `AttachmentIntentController`、加密上传、Room 落库、消息发送整条链。
 */
internal fun ChatDetailViewModel.sendMediaPicks(picks: List<PendingMediaPick>) {
    picks.forEach { pick ->
        val messageId = "m_${java.util.UUID.randomUUID()}"
        when (pick.kind) {
            PendingMediaKind.IMAGE -> sendImage(pick.uri, messageId)
            PendingMediaKind.VIDEO -> sendVideo(pick.uri, messageId)
            PendingMediaKind.FILE -> sendFile(pick.uri, messageId)
        }
    }
}

fun ChatDetailViewModel.sendSticker(sticker: String) {
    if (!requireStickers()) return
    val content = sticker.trim().take(32)
    if (content.isBlank()) return
    // 最近使用按账号本地记录，与发送解耦
    runCatching {
        com.maodouchat.util.StickerPreferences.recordRecent(getApplication(), content)
    }
    sendInlineContent(content, MessageType.STICKER, text(R.string.message_preview_sticker))
}
