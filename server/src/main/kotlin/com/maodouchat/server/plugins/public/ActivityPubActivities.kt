package com.maodouchat.server.plugins

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * ActivityPub **活动对象**的解析与构造（B1 第四片）：`Follow` / `Accept` / `Undo`。
 *
 * 只做纯数据转换，不发网络、不落库：
 * - `parseFollow` 把入站 JSON 收敛成 [FollowActivity]，并在解析期就拒绝明显不合法的活动
 *   （`type` 不是 `Follow`、`actor` 不是 https、`object` 不是本实例频道 actor URI）；
 * - `buildAccept` 生成 `Accept{actor=本实例频道, object=原始 Follow}`，字段顺序固定便于快照测试。
 *
 * ## 严格性
 * - `actor` / `object` 必须是 `https://` 绝对 URI（拒绝 `http://`、相对路径、空串）；
 * - `object` 必须落在**本实例**的 `/ap/channels/{username}` 前缀下，否则视为「不是给我们的」；
 * - 缺字段、类型不符、JSON 非法 → `null`（fail-closed）。
 */
internal object ActivityPubActivities {

    /** 本实例频道 actor 的路径前缀。 */
    const val CHANNEL_ACTOR_PREFIX: String = "/ap/channels/"

    private val json = Json { ignoreUnknownKeys = true }

    /** 已通过校验的 `Follow`。 */
    data class FollowActivity(
        val activityId: String?,
        val actorUri: String,
        val objectUri: String,
    )

    /**
     * 解析并校验入站 `Follow`。
     *
     * @param localBaseUrl 本实例基址（如 `https://a.test`），用于判断 `object` 是否指向本实例。
     */
    fun parseFollow(body: String, localBaseUrl: String): FollowActivity? {
        val obj = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val type = obj.string("type") ?: return null
        if (!type.equals("Follow", ignoreCase = true)) return null
        val actor = obj.string("actor") ?: return null
        val target = obj.string("object") ?: return null
        if (!isHttpsUri(actor)) return null
        if (!isHttpsUri(target)) return null
        val base = localBaseUrl.trimEnd('/')
        if (base.isEmpty() || !target.startsWith(base + CHANNEL_ACTOR_PREFIX)) return null
        val activityId = obj.string("id")?.takeIf { isHttpsUri(it) }
        return FollowActivity(activityId = activityId, actorUri = actor, objectUri = target)
    }

    /**
     * 构造 `Accept` 活动 JSON：`actor` 是被跟随的本实例频道，`object` 内嵌原始 Follow。
     * 字段顺序固定（`@context, id, type, actor, object`），便于快照断言。
     */
    fun buildAccept(follow: FollowActivity, channelActorUri: String, acceptId: String): String =
        buildJsonObject {
            put("@context", "https://www.w3.org/ns/activitystreams")
            put("id", acceptId)
            put("type", "Accept")
            put("actor", channelActorUri)
            put(
                "object",
                buildJsonObject {
                    follow.activityId?.let { put("id", it) }
                    put("type", "Follow")
                    put("actor", follow.actorUri)
                    put("object", follow.objectUri)
                },
            )
        }.toString()

    /** 是否是合法 https 绝对 URI（不含空白、必须有 host）。 */
    fun isHttpsUri(value: String?): Boolean {
        if (value.isNullOrBlank() || value.any { it.isWhitespace() }) return false
        val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
}
