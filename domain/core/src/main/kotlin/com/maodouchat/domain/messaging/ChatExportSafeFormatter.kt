package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageType
import java.io.Writer
import java.time.Instant

enum class ChatExportFormat(
    val extension: String,
    val mimeType: String,
) {
    JSON(extension = "json", mimeType = "application/json"),
    TEXT(extension = "txt", mimeType = "text/plain");

    companion object {
        fun fromNameOrDefault(name: String?): ChatExportFormat =
            entries.firstOrNull { it.name == name } ?: JSON
    }
}

enum class ChatExportScope(
    val maxMessages: Int,
    val wireValue: String,
) {
    RECENT_200(maxMessages = 200, wireValue = "recent_200"),
    RECENT_2000(maxMessages = 2000, wireValue = "recent_2000");

    companion object {
        fun fromNameOrDefault(name: String?): ChatExportScope =
            entries.firstOrNull { it.name == name } ?: RECENT_2000
    }
}

sealed interface ChatExportProgress {
    data object Idle : ChatExportProgress
    data class Exporting(val current: Int, val total: Int) : ChatExportProgress
}

data class ChatExportMetadata(
    val formatVersion: Int = ChatExportSafeFormatter.FORMAT_VERSION,
    val chatId: String,
    val chatName: String,
    val isGroup: Boolean,
    val ownerUserId: String,
    val scope: ChatExportScope,
    val exportedAtMs: Long,
    val exportedAtIso: String = Instant.ofEpochMilli(exportedAtMs).toString(),
    val exportedAtText: String = exportedAtIso,
    val skippedCount: Int,
    val partial: Boolean,
)

data class PreparedChatExport(
    val messages: List<Message>,
    val skippedCount: Int,
    val partial: Boolean,
)

sealed interface ChatExportWriteResult {
    data class Success(val exportedCount: Int, val skippedCount: Int) : ChatExportWriteResult
    data object Empty : ChatExportWriteResult
    data object Cancelled : ChatExportWriteResult
    data object SessionInvalid : ChatExportWriteResult
    data object Failed : ChatExportWriteResult
}

object ChatExportSafeFormatter {
    const val FORMAT_VERSION = 2
    private const val SESSION_CHECK_INTERVAL = 16
    private val singleLineControlRegex = Regex("[\\r\\n\\u0000-\\u001F\\u007F]+")
    private val fileControlRegex = Regex("[\\u0000-\\u001F\\u007F]+")

    fun prepareMessages(
        chatId: String,
        newestFirstMessages: List<Message>,
        maxMessages: Int,
        nowMs: Long,
    ): PreparedChatExport {
        if (maxMessages <= 0) {
            return PreparedChatExport(emptyList(), skippedCount = newestFirstMessages.size, partial = newestFirstMessages.isNotEmpty())
        }
        val sameChat = newestFirstMessages.filter { it.chatId == chatId }
        val crossChatSkipped = newestFirstMessages.size - sameChat.size
        val partial = sameChat.size > maxMessages
        val boundedChronological = sameChat.take(maxMessages).asReversed()
        val exportable = ArrayList<Message>(boundedChronological.size)
        var skipped = crossChatSkipped
        for (message in boundedChronological) {
            if (shouldSkipMessage(message, nowMs)) {
                skipped += 1
            } else {
                exportable.add(message)
            }
        }
        return PreparedChatExport(
            messages = exportable,
            skippedCount = skipped,
            partial = partial,
        )
    }

    fun shouldSkipMessage(message: Message, nowMs: Long): Boolean {
        if (message.type == MessageType.SYSTEM || message.type == MessageType.SK_DIST) return true
        val expiresAt = message.expiresAt
        if (expiresAt != null && expiresAt > 0L && expiresAt <= nowMs) return true
        return renderSafeContent(message).isEmpty()
    }

    private fun resolveEffectiveMeta(message: Message): MessageMeta {
        val parsed = message.parsedMeta()
        return if (message.meta != MessageMeta()) {
            message.meta.copy(viewOnce = message.meta.viewOnce || parsed.viewOnce)
        } else {
            parsed
        }
    }

    fun renderSafeContent(message: Message): String {
        if (message.type == MessageType.SYSTEM || message.type == MessageType.SK_DIST) return ""
        if (message.type == MessageType.REVOKED) return "[消息已撤回]"
        val meta = resolveEffectiveMeta(message)
        if (meta.viewOnce) return "[阅后即焚]"
        return when (message.type) {
            MessageType.TEXT, MessageType.MARKDOWN -> message.parsedContent()
            MessageType.IMAGE -> "[图片]"
            MessageType.GIF -> "[动图]"
            MessageType.STICKER -> "[表情]"
            MessageType.LOCATION -> "[位置]"
            MessageType.VOICE -> "[语音]"
            MessageType.VIDEO -> "[视频]"
            MessageType.FILE -> safeFileName(meta.fileName)?.let { "[文件] $it" } ?: "[文件]"
            MessageType.NUDGE -> "[戳一戳]"
            MessageType.REVOKED -> "[消息已撤回]"
            MessageType.SYSTEM, MessageType.SK_DIST -> ""
        }
    }

    fun safeFileName(raw: String?): String? {
        val baseName = raw
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.replace(fileControlRegex, "")
            ?.trim()
            ?.take(180)
            ?.ifBlank { null }
        return baseName
    }

    fun sanitizeSingleLine(raw: String): String =
        raw.replace(singleLineControlRegex, " ").trim().ifBlank { "-" }

    fun writeStream(
        writer: Writer,
        format: ChatExportFormat,
        metadata: ChatExportMetadata,
        messages: List<Message>,
        ownerId: String,
        resolveSenderName: (String) -> String,
        isCancelled: () -> Boolean = { false },
        isSessionValid: () -> Boolean = { true },
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): ChatExportWriteResult {
        if (messages.isEmpty()) return ChatExportWriteResult.Empty
        if (isCancelled()) return ChatExportWriteResult.Cancelled
        if (!isSessionValid()) return ChatExportWriteResult.SessionInvalid
        return when (format) {
            ChatExportFormat.JSON -> writeJsonStream(
                writer = writer,
                metadata = metadata,
                messages = messages,
                ownerId = ownerId,
                resolveSenderName = resolveSenderName,
                isCancelled = isCancelled,
                isSessionValid = isSessionValid,
                onProgress = onProgress,
            )
            ChatExportFormat.TEXT -> writeTextStream(
                writer = writer,
                metadata = metadata,
                messages = messages,
                ownerId = ownerId,
                resolveSenderName = resolveSenderName,
                isCancelled = isCancelled,
                isSessionValid = isSessionValid,
                onProgress = onProgress,
            )
        }
    }

    private fun writeJsonStream(
        writer: Writer,
        metadata: ChatExportMetadata,
        messages: List<Message>,
        ownerId: String,
        resolveSenderName: (String) -> String,
        isCancelled: () -> Boolean,
        isSessionValid: () -> Boolean,
        onProgress: (Int, Int) -> Unit,
    ): ChatExportWriteResult {
        return try {
            writer.write("{")
            writeJsonField(writer, "formatVersion", metadata.formatVersion, first = true)
            writeJsonField(writer, "source", "local_decrypted")
            writeJsonField(writer, "exportedAt", metadata.exportedAtIso)
            writeJsonField(writer, "exportedAtMs", metadata.exportedAtMs)
            writeJsonField(writer, "chatId", metadata.chatId)
            writeJsonField(writer, "chatName", metadata.chatName)
            writeJsonField(writer, "isGroup", metadata.isGroup)
            writeJsonField(writer, "ownerUserId", metadata.ownerUserId)
            writeJsonField(writer, "scope", metadata.scope.wireValue)
            writeJsonField(writer, "maxMessages", metadata.scope.maxMessages)
            writeJsonField(writer, "messageCount", messages.size)
            writeJsonField(writer, "skippedCount", metadata.skippedCount)
            writeJsonField(writer, "partial", metadata.partial)
            writeJsonField(writer, "mediaIncluded", false)
            writer.write(",\"messages\":[")

            val total = messages.size
            for ((index, message) in messages.withIndex()) {
                if (isCancelled()) return ChatExportWriteResult.Cancelled
                if (index % SESSION_CHECK_INTERVAL == 0 && !isSessionValid()) {
                    return ChatExportWriteResult.SessionInvalid
                }
                if (index > 0) writer.write(",")
                writer.write(MessageJsonPolicy.encode(toSafeJsonMessage(message, ownerId, resolveSenderName)))
                onProgress(index + 1, total)
            }

            if (isCancelled()) return ChatExportWriteResult.Cancelled
            if (!isSessionValid()) return ChatExportWriteResult.SessionInvalid
            writer.write("]}")
            writer.flush()
            ChatExportWriteResult.Success(exportedCount = total, skippedCount = metadata.skippedCount)
        } catch (_: Exception) {
            if (isCancelled()) ChatExportWriteResult.Cancelled else ChatExportWriteResult.Failed
        }
    }

    private fun writeTextStream(
        writer: Writer,
        metadata: ChatExportMetadata,
        messages: List<Message>,
        ownerId: String,
        resolveSenderName: (String) -> String,
        isCancelled: () -> Boolean,
        isSessionValid: () -> Boolean,
        onProgress: (Int, Int) -> Unit,
    ): ChatExportWriteResult {
        return try {
            writer.write("=== ${sanitizeSingleLine(metadata.chatName)} ===\n")
            writer.write("format_version=${metadata.formatVersion}\n")
            writer.write("source=local_decrypted\n")
            writer.write("exported_at=${sanitizeSingleLine(metadata.exportedAtText)}\n")
            writer.write("scope=${metadata.scope.wireValue}\n")
            writer.write("count=${messages.size}\n")
            writer.write("skipped=${metadata.skippedCount}\n")
            writer.write("partial=${metadata.partial}\n")
            writer.write("media_included=false\n\n")

            val total = messages.size
            for ((index, message) in messages.withIndex()) {
                if (isCancelled()) return ChatExportWriteResult.Cancelled
                if (index % SESSION_CHECK_INTERVAL == 0 && !isSessionValid()) {
                    return ChatExportWriteResult.SessionInvalid
                }
                val body = renderSafeContent(message)
                val sender = if (message.senderId == ownerId) {
                    "我"
                } else {
                    sanitizeSingleLine(resolveSenderName(message.senderId).ifBlank { message.senderId })
                }
                writer.write("[${formatAiTaskDue(message.timestamp)}] $sender: $body\n")
                onProgress(index + 1, total)
            }

            if (isCancelled()) return ChatExportWriteResult.Cancelled
            if (!isSessionValid()) return ChatExportWriteResult.SessionInvalid
            writer.flush()
            ChatExportWriteResult.Success(exportedCount = total, skippedCount = metadata.skippedCount)
        } catch (_: Exception) {
            if (isCancelled()) ChatExportWriteResult.Cancelled else ChatExportWriteResult.Failed
        }
    }

    private fun writeJsonField(writer: Writer, key: String, value: Any?, first: Boolean = false) {
        if (!first) writer.write(",")
        writer.write(MessageJsonPolicy.encode(key))
        writer.write(":")
        writer.write(MessageJsonPolicy.encode(value))
    }

    internal fun toSafeJsonMessage(
        message: Message,
        ownerId: String,
        resolveSenderName: (String) -> String,
    ): Map<String, Any?> {
        val meta = resolveEffectiveMeta(message)
        val isSelf = message.senderId == ownerId
        val senderName = resolveSenderName(message.senderId).ifBlank { message.senderId }
        val payload = LinkedHashMap<String, Any?>()
        payload["id"] = message.id
        payload["senderId"] = message.senderId
        payload["senderName"] = senderName
        payload["isSelf"] = isSelf
        payload["type"] = message.type.name
        payload["timestamp"] = message.timestamp
        payload["status"] = message.status.name
        payload["content"] = renderSafeContent(message)
        payload["starred"] = message.starred
        message.editedAt?.let { payload["editedAt"] = it }
        if (message.type != MessageType.REVOKED) {
            if (!meta.viewOnce) {
                meta.replyToId?.takeIf { it.isNotBlank() }?.let { payload["replyToId"] = it }
                meta.forwardedFrom?.takeIf { it.isNotBlank() }?.let { payload["forwardedFrom"] = it }
            }
            buildSafeMediaMap(message.type, meta)?.let { payload["media"] = it }
        }
        return payload
    }

    private fun buildSafeMediaMap(type: MessageType, meta: MessageMeta): Map<String, Any?>? {
        val isMediaType = type == MessageType.IMAGE ||
            type == MessageType.VIDEO ||
            type == MessageType.VOICE ||
            type == MessageType.FILE ||
            type == MessageType.GIF ||
            type == MessageType.STICKER
        if (!isMediaType && !meta.viewOnce) return null
        val media = LinkedHashMap<String, Any?>()
        media["included"] = false
        if (meta.viewOnce) {
            media["viewOnce"] = true
            return media
        }
        when (type) {
            MessageType.FILE -> {
                safeFileName(meta.fileName)?.let { media["fileName"] = it }
                meta.fileMimeType?.takeIf { it.isNotBlank() }?.let { media["mimeType"] = it }
                meta.fileSizeBytes?.takeIf { it >= 0L }?.let { media["sizeBytes"] = it }
            }
            MessageType.VOICE -> {
                meta.voiceDurationMs?.takeIf { it >= 0L }?.let { media["durationMs"] = it }
                meta.fileSizeBytes?.takeIf { it >= 0L }?.let { media["sizeBytes"] = it }
            }
            MessageType.IMAGE, MessageType.VIDEO, MessageType.GIF, MessageType.STICKER -> {
                meta.fileMimeType?.takeIf { it.isNotBlank() }?.let { media["mimeType"] = it }
                meta.fileSizeBytes?.takeIf { it >= 0L }?.let { media["sizeBytes"] = it }
            }
            else -> Unit
        }
        return media
    }
}
