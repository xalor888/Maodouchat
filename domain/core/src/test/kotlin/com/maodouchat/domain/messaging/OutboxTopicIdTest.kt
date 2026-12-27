package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageMeta
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class OutboxTopicIdTest {
    private val json = Json { ignoreUnknownKeys = false; encodeDefaults = true }

    @Test
    fun `extracts trimmed topicId from v2 outbox metadata and ignores blank or invalid payloads`() {
        val payload = json.encodeToString(
            MessagingV2Content.serializer(),
            MessagingV2Content(
                version = 2,
                type = "TEXT",
                body = "secret-plaintext",
                metadata = MessageMeta(topicId = "  topic_42  "),
            ),
        )
        assertEquals("topic_42", outboxTopicId(payload))

        val blankTopic = json.encodeToString(
            MessagingV2Content.serializer(),
            MessagingV2Content(
                version = 2,
                type = "TEXT",
                body = "hi",
                metadata = MessageMeta(topicId = "   "),
            ),
        )
        assertNull(outboxTopicId(blankTopic))
        assertNull(outboxTopicId("""{"body":"legacy"}"""))
        assertNull(outboxTopicId("not json"))
    }
}
