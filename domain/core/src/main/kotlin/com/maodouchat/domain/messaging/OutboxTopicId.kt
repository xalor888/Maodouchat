package com.maodouchat.domain.messaging

import kotlinx.serialization.json.Json

private val outboxTopicJson = Json { ignoreUnknownKeys = true }

fun outboxTopicId(localPayload: String): String? =
    runCatching {
        outboxTopicJson.decodeFromString<MessagingV2Content>(localPayload)
            .metadata
            ?.topicId
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }.getOrNull()
