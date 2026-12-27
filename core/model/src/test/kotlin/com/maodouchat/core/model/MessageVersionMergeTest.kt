package com.maodouchat.core.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MessageVersionMergeTest {

    private fun sampleMessage(
        id: String = "m1",
        content: String = "hello",
        type: MessageType = MessageType.TEXT,
        timestamp: Long = 100L,
        status: MessageStatus = MessageStatus.SENT,
        editedAt: Long? = null,
        starred: Boolean = false,
        reactions: List<MessageReaction> = emptyList(),
    ) = Message(
        id = id,
        chatId = "c1",
        senderId = "u1",
        content = content,
        type = type,
        timestamp = timestamp,
        status = status,
        editedAt = editedAt,
        starred = starred,
        reactions = reactions,
    )

    @Test
    fun `revoked message is terminal and never regresses to text`() {
        val revoked = sampleMessage(type = MessageType.REVOKED, content = "[revoked]", editedAt = 10L)
        val newerText = sampleMessage(type = MessageType.TEXT, content = "edited", editedAt = 99L)

        assertEquals(revoked, chooseMessageVersion(revoked, newerText))
        assertEquals(revoked, chooseMessageVersion(newerText, revoked))
    }

    @Test
    fun `newer edit revision wins metadata but preserves readable plaintext over ciphertext`() {
        val readable = sampleMessage(content = "plain text", editedAt = 10L, starred = true, status = MessageStatus.READ)
        val ciphertext = sampleMessage(
            content = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9",
            editedAt = 20L,
            starred = false,
            status = MessageStatus.SENT,
        )

        val merged = chooseMessageVersion(readable, ciphertext)

        assertEquals("plain text", merged.content)
        assertEquals(20L, merged.editedAt)
        assertFalse(merged.starred)
        assertEquals(MessageStatus.READ, merged.status)
    }

    @Test
    fun `older incoming edit keeps newer local content and metadata while advancing status`() {
        val current = sampleMessage(content = "v2", editedAt = 20L, starred = true, status = MessageStatus.SENT)
        val stale = sampleMessage(content = "v1", editedAt = 10L, starred = false, status = MessageStatus.DELIVERED)

        val merged = chooseMessageVersion(current, stale)

        assertEquals("v2", merged.content)
        assertEquals(20L, merged.editedAt)
        assertTrue(merged.starred)
        assertEquals(MessageStatus.DELIVERED, merged.status)
    }

    @Test
    fun `equal revision keeps plaintext over failure placeholder and uses candidate metadata`() {
        val readable = sampleMessage(content = "local readable", editedAt = 5L, starred = true, status = MessageStatus.READ)
        val placeholder = sampleMessage(content = "[unable to decrypt message]", editedAt = null, starred = false, status = MessageStatus.SENT)

        val merged = mergeEqualRevision(readable, placeholder)

        assertEquals("local readable", merged.content)
        assertEquals(5L, merged.editedAt)
        assertFalse(merged.starred)
        assertEquals(MessageStatus.READ, merged.status)
    }

    @Test
    fun `preferReadableContent keeps current when both are failure placeholders`() {
        val first = sampleMessage(content = "[无法解密的消息]")
        val second = sampleMessage(content = "[unable to decrypt message]")

        assertEquals(first, preferReadableContent(first, second))
    }

    @Test
    fun `higherDeliveryStatus resolves failed against sending versus authoritative states`() {
        assertEquals(MessageStatus.FAILED, higherDeliveryStatus(MessageStatus.SENDING, MessageStatus.FAILED))
        assertEquals(MessageStatus.SENT, higherDeliveryStatus(MessageStatus.SENT, MessageStatus.FAILED))
        assertEquals(MessageStatus.DELIVERED, higherDeliveryStatus(MessageStatus.FAILED, MessageStatus.DELIVERED))
        assertEquals(MessageStatus.READ, higherDeliveryStatus(MessageStatus.DELIVERED, MessageStatus.READ))
    }

    @Test
    fun `looksLikeEncryptedEnvelope distinguishes envelopes from normal text`() {
        assertFalse(looksLikeEncryptedEnvelope("short"))
        assertTrue(looksLikeEncryptedEnvelope("eyJhbGciOiJIUzI1NiJ9"))
        assertTrue(looksLikeEncryptedEnvelope("{\"ciphertext\":\"abcd1234\"}"))
        assertTrue(looksLikeEncryptedEnvelope("SK:opaque-payload-123456"))
        assertFalse(looksLikeEncryptedEnvelope("ordinary chat message text"))
    }

    @Test
    fun `mergeMessageVersions deduplicates and sorts by timestamp then id`() {
        val merged = mergeMessageVersions(
            existing = listOf(
                sampleMessage(id = "m2", content = "old-2", timestamp = 200L),
                sampleMessage(id = "m1", content = "one", timestamp = 100L),
            ),
            incoming = listOf(
                sampleMessage(id = "m2", content = "new-2", timestamp = 200L, editedAt = 5L),
                sampleMessage(id = "m0", content = "zero", timestamp = 100L),
            ),
        )

        assertEquals(listOf("m0", "m1", "m2"), merged.map(Message::id))
        assertEquals("new-2", merged.last().content)
    }
}
