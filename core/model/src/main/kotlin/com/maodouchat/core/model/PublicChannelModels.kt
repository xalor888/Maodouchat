package com.maodouchat.core.model

import kotlinx.serialization.Serializable

/**
 * 公开频道元数据 DTO（对应 `GET /api/public/channel/{username}` 的 `channel` 对象）。
 */
@Serializable
data class PublicChannelDto(
    val id: String,
    val username: String? = null,
    val name: String,
    val description: String? = null,
    val avatar: String? = null,
    val subscriberCount: Int = 0,
    val isEncrypted: Boolean = true,
)

/**
 * 公开频道元数据响应（`GET /api/public/channel/{username}`）。
 */
@Serializable
data class PublicChannelResponse(
    val ok: Boolean = false,
    val channel: PublicChannelDto? = null,
)

/**
 * 公开频道预览页展示数据（纯元数据，不包含消息内容）。
 */
data class PublicChannelData(
    val id: String,
    val username: String,
    val name: String,
    val description: String? = null,
    val avatar: String? = null,
    val subscriberCount: Int = 0,
    val isEncrypted: Boolean = true,
)

/** 订阅频道失败分类，供 UI 映射本地化文案。 */
enum class PublicChannelJoinErrorKind {
    CHANNELS_DISABLED,
    BLOCKED,
    MEMBER_LIMIT_EXCEEDED,
    NOT_FOUND,
    UNAUTHORIZED,
    RATE_LIMITED,
    NETWORK,
    UNKNOWN,
}

object PublicChannelPolicy {
    private val USERNAME_REGEX = Regex("^[a-z0-9_-]{3,50}$")

    fun normalizeUsername(raw: String?): String =
        ExplorePublicProfilePolicy.normalizeUsername(raw).lowercase()

    fun isValidUsername(username: String): Boolean = USERNAME_REGEX.matches(username)

    fun toPreviewData(
        response: PublicChannelResponse,
        fallbackUsername: String,
    ): PublicChannelData? {
        val dto = response.channel ?: return null
        if (!response.ok || dto.id.isBlank()) return null
        val resolvedUsername = dto.username?.takeIf { it.isNotBlank() } ?: fallbackUsername
        return PublicChannelData(
            id = dto.id,
            username = resolvedUsername,
            name = dto.name,
            description = dto.description?.takeIf { it.isNotBlank() },
            avatar = dto.avatar?.takeIf { it.isNotBlank() },
            subscriberCount = dto.subscriberCount.coerceAtLeast(0),
            isEncrypted = dto.isEncrypted,
        )
    }

    fun classifyJoinError(failure: Throwable): PublicChannelJoinErrorKind {
        val api = failure as? ApiException ?: return PublicChannelJoinErrorKind.UNKNOWN
        return when {
            api.serverCode == "CHANNELS_DISABLED" -> PublicChannelJoinErrorKind.CHANNELS_DISABLED
            api.serverCode == "CHANNEL_JOIN_BLOCKED" -> PublicChannelJoinErrorKind.BLOCKED
            api.serverCode == "CHANNEL_MEMBER_LIMIT_EXCEEDED" -> PublicChannelJoinErrorKind.MEMBER_LIMIT_EXCEEDED
            api.statusCode == 401 -> PublicChannelJoinErrorKind.UNAUTHORIZED
            api.statusCode == 404 || api.statusCode == 410 -> PublicChannelJoinErrorKind.NOT_FOUND
            api.statusCode == 429 -> PublicChannelJoinErrorKind.RATE_LIMITED
            api.kind == ApiFailureKind.NETWORK || api.kind == ApiFailureKind.TIMEOUT ->
                PublicChannelJoinErrorKind.NETWORK
            else -> PublicChannelJoinErrorKind.UNKNOWN
        }
    }
}
