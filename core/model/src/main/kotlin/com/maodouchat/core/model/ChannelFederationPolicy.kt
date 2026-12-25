package com.maodouchat.core.model

import org.json.JSONObject

/**
 * 频道联邦关注（B1 客户端面）的纯逻辑：解析服务端两个列表响应 + 校验要关注的 actor URI。
 *
 * 服务端契约（`ChannelFederationRoutes.kt`）：
 * - `GET /api/channels/{chatId}/federation-followers` → `{channelActorUri, followers:[{id, actorUri, actorName?, followedAt}]}`
 * - `GET /api/channels/{chatId}/federation-following` → `{channelActorUri, following:[{id, actorUri, status, followedAt, acceptedAt?}]}`
 * - `POST /api/channels/{chatId}/federation-follow {actorUri}` → `{ok, activityId}`
 */
object ChannelFederationPolicy {
    /** 与服务端 `MAX_ACTOR_URI_LENGTH` 对齐。 */
    const val MAX_ACTOR_URI_LENGTH = 512

    data class Follower(val actorUri: String, val actorName: String?)

    data class Following(val actorUri: String, val status: String, val accepted: Boolean)

    /**
     * 解析 followers 数组。坏 JSON / 缺字段 → 空列表（调用方按"暂无订阅者"展示，不抛异常）。
     * 没有 `actorUri` 的行直接跳过（展示出来也无法辨识是谁）。
     */
    fun parseFollowers(raw: String): List<Follower> {
        val arr = runCatching { JSONObject(raw).optJSONArray("followers") }.getOrNull() ?: return emptyList()
        val out = ArrayList<Follower>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val uri = o.optString("actorUri").trim()
            if (uri.isEmpty()) continue
            val name = if (o.isNull("actorName")) null else o.optString("actorName").trim().takeIf { it.isNotEmpty() }
            out += Follower(uri, name)
        }
        return out
    }

    /**
     * 解析 following 数组。`accepted` 只认 `status == "ACCEPTED"`（服务端只有 PENDING / ACCEPTED 两态）。
     */
    fun parseFollowing(raw: String): List<Following> {
        val arr = runCatching { JSONObject(raw).optJSONArray("following") }.getOrNull() ?: return emptyList()
        val out = ArrayList<Following>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val uri = o.optString("actorUri").trim()
            if (uri.isEmpty()) continue
            val status = o.optString("status").trim().ifEmpty { "PENDING" }
            out += Following(uri, status, accepted = status == "ACCEPTED")
        }
        return out
    }

    /**
     * 要关注的 actor URI 是否可提交：https 绝对地址、无空白、长度 ≤ 512。
     * （与服务端 `INVALID_ACTOR_URI` 的判据一致：`startsWith("https://") && length <= MAX_ACTOR_URI_LENGTH`。）
     */
    fun isAcceptableActorUri(input: String): Boolean {
        val u = input.trim()
        if (u.length <= "https://".length || u.length > MAX_ACTOR_URI_LENGTH) return false
        if (!u.startsWith("https://", ignoreCase = true)) return false
        if (u.any { it.isWhitespace() }) return false
        return u.substringAfter("https://", "").isNotBlank()
    }

    /** 从 follow 响应里取 activityId；`ok != true` 或解析失败 → null。 */
    fun parseFollowAccepted(raw: String): String? {
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (!o.optBoolean("ok", false)) return null
        return o.optString("activityId").trim().takeIf { it.isNotEmpty() }
    }
}
