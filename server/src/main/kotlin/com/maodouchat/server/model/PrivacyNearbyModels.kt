package com.maodouchat.server.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

// 隐私与附近 DTO：隐私设置、位置上报与附近的人。


@Serializable
data class UserPrivacyResponse(
    val showOnline: Boolean = true,
    val showStatus: Boolean = true,
    val searchable: Boolean = true,
    val defaultPostVisibility: String = "PUBLIC",
    val onlineVisibility: String = "everyone"
)


@Serializable
data class UpdatePrivacyRequest(
    val showOnline: Boolean? = null,
    val showStatus: Boolean? = null,
    val searchable: Boolean? = null,
    val defaultPostVisibility: String? = null,
    val onlineVisibility: String? = null
)


@Serializable
data class UpdateNearbyLocationRequest(
    val latitude: Double,
    val longitude: Double
)


@Serializable
data class NearbyLocationStatusResponse(
    val sharing: Boolean,
    val expiresAt: Long = 0
)


@Serializable
data class NearbyUserResponse(
    val user: UserResponse,
    val distanceMeters: Int,
    val locationUpdatedAt: Long
)


@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PresenceExceptionsResponse(
    @EncodeDefault(EncodeDefault.Mode.ALWAYS) val ok: Boolean = true,
    @EncodeDefault(EncodeDefault.Mode.ALWAYS) val allow: List<String> = emptyList(),
    @EncodeDefault(EncodeDefault.Mode.ALWAYS) val deny: List<String> = emptyList()
)


@Serializable
data class UpdatePresenceExceptionsRequest(
    val allow: List<String> = emptyList(),
    val deny: List<String> = emptyList()
)
