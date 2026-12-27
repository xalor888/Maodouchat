package com.maodouchat.domain.groups

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.ChatDto
import com.maodouchat.core.model.PublicChannelPolicy
import org.json.JSONObject

/** 频道公开 @username 修改失败分类，供 UI 映射本地化文案。 */
enum class ChannelUsernameErrorKind {
    INVALID,
    CHANNELS_DISABLED,
    TAKEN,
    PERMISSION_DENIED,
    NOT_MEMBER,
    NOT_FOUND,
    NETWORK,
    UNKNOWN,
}

/** 频道讨论群绑定/解绑失败分类，供 UI 映射本地化文案。 */
enum class ChannelDiscussionErrorKind {
    CHANNEL_NOT_FOUND,
    NOT_A_CHANNEL,
    OWNER_REQUIRED,
    GROUP_NOT_FOUND,
    INVALID_GROUP,
    GROUP_ADMIN_REQUIRED,
    NETWORK,
    UNKNOWN,
}

/** 频道可绑定的讨论群候选项（普通群聊）。 */
data class ChannelDiscussionCandidate(
    val chatId: String,
    val title: String,
)

/**
 * 频道设置纯策略：公开 `@username` 校验/响应解析/链接生成、讨论群候选筛选与错误分类。
 */
object ChannelSettingsPolicy {

    fun normalizeUsernameDraft(raw: String): String =
        PublicChannelPolicy.normalizeUsername(raw)

    fun isValidUsernameOrClear(raw: String): Boolean {
        val normalized = normalizeUsernameDraft(raw)
        return normalized.isEmpty() || PublicChannelPolicy.isValidUsername(normalized)
    }

    fun buildPublicChannelLink(baseUrl: String, username: String): String? {
        val base = baseUrl.trim().trimEnd('/')
        val normalized = normalizeUsernameDraft(username)
        if (base.isEmpty() || !PublicChannelPolicy.isValidUsername(normalized)) return null
        return "$base/ch/$normalized"
    }

    fun parseUpdatedUsername(rawBody: String): Result<String?> = runCatching {
        val obj = JSONObject(rawBody)
        require(obj.optBoolean("ok", false)) { "channel_username_not_ok" }
        if (!obj.has("username") || obj.isNull("username")) {
            null
        } else {
            normalizeUsernameDraft(obj.optString("username")).takeIf { it.isNotEmpty() }
        }
    }

    fun classifyUsernameError(failure: Throwable): ChannelUsernameErrorKind {
        val api = failure as? ApiException ?: return ChannelUsernameErrorKind.UNKNOWN
        return when {
            api.serverCode == "CHANNELS_DISABLED" -> ChannelUsernameErrorKind.CHANNELS_DISABLED
            api.serverCode == "CHANNEL_USERNAME_INVALID" -> ChannelUsernameErrorKind.INVALID
            api.serverCode == "CHANNEL_USERNAME_TAKEN" -> ChannelUsernameErrorKind.TAKEN
            api.serverCode == "GROUP_ACTOR_NOT_MEMBER" -> ChannelUsernameErrorKind.NOT_MEMBER
            api.serverCode == "GROUP_PERMISSION_DENIED" -> ChannelUsernameErrorKind.PERMISSION_DENIED
            api.serverCode == "CHANNEL_NOT_FOUND" -> ChannelUsernameErrorKind.NOT_FOUND
            api.statusCode == 400 -> ChannelUsernameErrorKind.INVALID
            api.statusCode == 403 -> ChannelUsernameErrorKind.PERMISSION_DENIED
            api.statusCode == 404 -> ChannelUsernameErrorKind.NOT_FOUND
            api.statusCode == 409 -> ChannelUsernameErrorKind.TAKEN
            api.kind == ApiFailureKind.NETWORK || api.kind == ApiFailureKind.TIMEOUT ->
                ChannelUsernameErrorKind.NETWORK
            else -> ChannelUsernameErrorKind.UNKNOWN
        }
    }

    fun parseDiscussionMutationOk(rawBody: String): Boolean =
        runCatching { JSONObject(rawBody).optBoolean("ok", false) }.getOrDefault(false)

    fun classifyDiscussionError(failure: Throwable): ChannelDiscussionErrorKind {
        val api = failure as? ApiException ?: return ChannelDiscussionErrorKind.UNKNOWN
        return when {
            api.serverCode == "CHANNEL_NOT_FOUND" -> ChannelDiscussionErrorKind.CHANNEL_NOT_FOUND
            api.serverCode == "NOT_A_CHANNEL" -> ChannelDiscussionErrorKind.NOT_A_CHANNEL
            api.serverCode == "CHANNEL_OWNER_REQUIRED" -> ChannelDiscussionErrorKind.OWNER_REQUIRED
            api.serverCode == "DISCUSSION_GROUP_NOT_FOUND" -> ChannelDiscussionErrorKind.GROUP_NOT_FOUND
            api.serverCode == "INVALID_DISCUSSION_GROUP" -> ChannelDiscussionErrorKind.INVALID_GROUP
            api.serverCode == "DISCUSSION_GROUP_ADMIN_REQUIRED" -> ChannelDiscussionErrorKind.GROUP_ADMIN_REQUIRED
            api.kind == ApiFailureKind.NETWORK || api.kind == ApiFailureKind.TIMEOUT ->
                ChannelDiscussionErrorKind.NETWORK
            else -> ChannelDiscussionErrorKind.UNKNOWN
        }
    }

    fun candidateDiscussionGroups(
        chats: List<ChatDto>,
        channelId: String,
    ): List<ChannelDiscussionCandidate> = chats
        .asSequence()
        .filter { chat ->
            chat.id.isNotBlank() &&
                chat.id != channelId &&
                !chat.isChannel &&
                !chat.isSecret &&
                (chat.isGroup || chat.chatType == "GROUP")
        }
        .distinctBy { it.id }
        .map { chat ->
            ChannelDiscussionCandidate(
                chatId = chat.id,
                title = chat.groupName?.trim()?.takeIf(String::isNotEmpty) ?: chat.id,
            )
        }
        .sortedWith(compareBy<ChannelDiscussionCandidate> { it.title.lowercase() }.thenBy { it.chatId })
        .toList()
}
