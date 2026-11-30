package com.maodouchat.data.local

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageMetaJson
import com.maodouchat.data.local.entity.toDomain
import com.maodouchat.data.local.entity.toEntity
import com.maodouchat.domain.messaging.ContentPayloadCodec
import com.maodouchat.domain.messaging.MessageContentProjection
import com.maodouchat.domain.messaging.MessagingV2Content
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageEntityMetaPersistenceTest {

    @Test
    fun `v2 canonical meta survives room round trip`() {
        val original = Message(
            id = "m_reply",
            chatId = "c1",
            senderId = "u1",
            content = "回复正文",
            meta = MessageMeta(
                replyToId = "m_target",
                mentions = listOf("u2"),
                forwardedFrom = "Alice",
            ),
        )

        val entity = original.toEntity()
        val restored = entity.toDomain()

        assertTrue("meta must be stored outside content", entity.metaJson.contains("\"m_target\""))
        assertEquals("回复正文", entity.content)
        assertEquals("m_target", restored.meta.replyToId)
        assertEquals(listOf("u2"), restored.meta.mentions)
        assertEquals("Alice", restored.meta.forwardedFrom)
        assertEquals("m_target", restored.parsedMeta().replyToId)
    }

    @Test
    fun `legacy content meta still parses when column is empty`() {
        val legacyContent = "旧消息" + Message.META_TAG_PREFIX +
            MessageMetaJson.encodeMessageMeta(MessageMeta(replyToId = "m_old")) +
            "</meta>"

        val entity = Message(
            id = "m_legacy",
            chatId = "c1",
            senderId = "u1",
            content = legacyContent,
        ).toEntity()
        val restored = entity.toDomain()

        assertEquals("", entity.metaJson)
        assertEquals("m_old", restored.meta.replyToId)
        assertEquals("旧消息", restored.parsedContent())
    }

    @Test
    fun `default meta keeps column empty`() {
        val entity = Message(
            id = "m_plain",
            chatId = "c1",
            senderId = "u1",
            content = "hello",
        ).toEntity()

        assertEquals("", entity.metaJson)
        assertEquals(MessageMeta(), entity.toDomain().meta)
    }

    @Test
    fun `v2 receive chain keeps replyToId from decrypted payload to room`() {
        // 收件侧链路：wire payload → ContentPayloadCodec.decode → projectMetadata → Room 往返。
        val wire = MessagingV2Content(
            version = 2,
            type = "TEXT",
            body = "收到的回复",
            replyToMessageId = "m_source",
            metadata = MessageMeta(replyToId = "m_source"),
        )

        val payload = ContentPayloadCodec.decode(wire)
        assertEquals("m_source", payload.metadata.replyToId)

        val projectedMeta = MessageContentProjection.projectMetadata(payload) { null }
        val stored = Message(
            id = "m_received",
            chatId = "c1",
            senderId = "u2",
            content = payload.body,
            meta = projectedMeta,
        ).toEntity()

        assertEquals("m_source", stored.toDomain().meta.replyToId)
    }
}
