package com.maodouchat.domain.messaging

import com.maodouchat.core.model.ChatTextDisplayPolicy
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.DecodedContentPayload
import com.maodouchat.core.model.JsonFormat
import com.maodouchat.domain.messaging.LegacyBody
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.model.withoutLocalOnlyState
import com.maodouchat.domain.messaging.MessagingV2Content

/** Versioned read/write adapter for v2 content and the legacy `<meta>` representation. */
object ContentPayloadCodec {
    private const val STRUCTURED_VERSION = 2
    private const val META_PREFIX = "<meta>"
    private const val META_SUFFIX = "</meta>"

    fun encode(payload: DecodedContentPayload): MessagingV2Content = MessagingV2Content(
        version = STRUCTURED_VERSION,
        type = payload.type.name,
        body = payload.body,
        replyToMessageId = payload.replyToMessageId,
        attachmentIds = payload.attachmentIds,
        mentionedUserIds = payload.mentionedUserIds,
        expiresInSeconds = payload.expiresInSeconds,
        attributes = payload.attributes,
        // 「阅后即燃已打开」「剧透已揭示」是**接收端本地状态**：原会话打开过 ≠ 目标会话
        // 打开过。带着出站，收件人拿到的副本一到达就是「已经烧掉 / 已经点开」的样子——
        // 转发路径尤其致命（转发的阅后即燃图永远打不开）。剥掉它们，接收端从「未打开」起步。
        metadata = payload.metadata.withoutLocalOnlyState(),
    )

    fun decode(content: MessagingV2Content): DecodedContentPayload {
        val legacy = if (content.metadata == null) {
            decodeLegacyBody(content.body)
        } else {
            LegacyBody(content.body, MessageMeta())
        }
        val rawMetadata = content.metadata ?: legacy.metadata
        // 入站同样剥一次本地态：旧客户端 / 历史数据可能把「已打开」写进了密文载荷，
        // 接收端的阅后即燃必须从「未打开」起步，不能被上游的脏状态预锁。
        val metadata = rawMetadata.withoutLocalOnlyState().copy(
            replyToId = content.replyToMessageId ?: rawMetadata.replyToId,
            mentions = content.mentionedUserIds.ifEmpty { rawMetadata.mentions },
            attachmentId = content.attachmentIds.firstOrNull() ?: rawMetadata.attachmentId,
        )
        return DecodedContentPayload(
            type = MessageType.fromWire(content.type),
            body = legacy.body,
            metadata = metadata,
            replyToMessageId = content.replyToMessageId ?: metadata.replyToId,
            attachmentIds = content.attachmentIds.ifEmpty {
                metadata.attachmentId?.let(::listOf) ?: emptyList()
            },
            mentionedUserIds = content.mentionedUserIds.ifEmpty { metadata.mentions },
            expiresInSeconds = content.expiresInSeconds,
            attributes = content.attributes,
        )
    }

    /** Reads legacy stored messages without creating a marker in the resulting payload. */
    fun fromLegacyMessage(
        message: Message,
        transportBody: String = message.parsedContent(),
        transportType: MessageType = message.type,
    ): DecodedContentPayload {
        val metadata = message.parsedMeta()
        return DecodedContentPayload(
            type = transportType,
            body = decodeLegacyBody(transportBody).body,
            metadata = metadata,
            replyToMessageId = metadata.replyToId,
            attachmentIds = metadata.attachmentId?.let(::listOf) ?: emptyList(),
            mentionedUserIds = metadata.mentions,
        )
    }

    /** Canonical local form: metadata belongs in `Message.meta`, never in `Message.content`. */
    fun normalizeLocalMessage(message: Message): Message = message.copy(
        content = message.parsedContent(),
        meta = message.parsedMeta(),
    )

    private fun decodeLegacyBody(rawBody: String): LegacyBody {
        val index = rawBody.lastIndexOf(META_PREFIX)
        if (index < 0) return LegacyBody(ChatTextDisplayPolicy.unescapeHtmlEntities(rawBody), MessageMeta())
        // M01 子项 5：字面 `<meta>` 文本（无闭合 `</meta>`）不得被当作 metadata 标记而截断正文。
        val suffixIndex = rawBody.indexOf(META_SUFFIX, index + META_PREFIX.length)
        if (suffixIndex < 0) {
            return LegacyBody(ChatTextDisplayPolicy.unescapeHtmlEntities(rawBody), MessageMeta())
        }
        val encoded = rawBody.substring(index + META_PREFIX.length, suffixIndex)
        val metadata = runCatching { JsonFormat.fromJsonString(encoded) }.getOrDefault(MessageMeta())
        return LegacyBody(
            body = ChatTextDisplayPolicy.unescapeHtmlEntities(rawBody.substring(0, index)),
            metadata = metadata,
        )
    }

}

