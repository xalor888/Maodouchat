package com.maodouchat.core.model

import com.maodouchat.core.realtime.SyncEventKind
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChannelPublisherModelsTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `settings dto round trips and ignores unknown fields`() {
        val decoded = json.decodeFromString(
            ChannelPublisherSettingsDto.serializer(),
            """{"channelId":"ch_1","signMessages":true,"includeCustomTitle":false,"version":4,"updatedAt":1234,"extra":"ok"}""",
        )
        assertEquals(
            ChannelPublisherSettingsDto(
                channelId = "ch_1",
                signMessages = true,
                includeCustomTitle = false,
                version = 4L,
                updatedAt = 1234L,
            ),
            decoded,
        )
        val encoded = json.encodeToString(ChannelPublisherSettingsDto.serializer(), decoded)
        assertEquals(decoded, json.decodeFromString(ChannelPublisherSettingsDto.serializer(), encoded))
    }

    @Test
    fun `settings dto defaults safely on empty payload`() {
        assertEquals(
            ChannelPublisherSettingsDto(),
            json.decodeFromString(ChannelPublisherSettingsDto.serializer(), "{}"),
        )
    }

    @Test
    fun `update request round trips with optional expectedVersion`() {
        val withoutVersion = UpdateChannelPublisherSettingsRequest(
            signMessages = true,
            includeCustomTitle = true,
        )
        assertNull(withoutVersion.expectedVersion)
        val withVersion = withoutVersion.copy(expectedVersion = 7L)
        val encoded = json.encodeToString(UpdateChannelPublisherSettingsRequest.serializer(), withVersion)
        assertEquals(
            withVersion,
            json.decodeFromString(UpdateChannelPublisherSettingsRequest.serializer(), encoded),
        )
        assertEquals("CHANNEL_PUBLISHER_SETTINGS", SyncEventKind.CHANNEL_PUBLISHER_SETTINGS)
    }
}
