package com.maodouchat.core.model

import kotlinx.serialization.Serializable

/** Per-user, per-channel publisher signature settings response. */
@Serializable
data class ChannelPublisherSettingsDto(
    val channelId: String = "",
    val signMessages: Boolean = false,
    val includeCustomTitle: Boolean = true,
    val version: Long = 0L,
    val updatedAt: Long = 0L,
)

/** Update payload for per-user, per-channel publisher signature settings. */
@Serializable
data class UpdateChannelPublisherSettingsRequest(
    val signMessages: Boolean,
    val includeCustomTitle: Boolean,
    val expectedVersion: Long? = null,
)
