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

    /** 已通过校验的 `Undo`（目前只支持撤销 `Follow`）。 */
    data class UndoActivity(
        val activityId: String?,
        val actorUri: String,
        /** 被撤销的 Follow 的 `object`（即本实例频道 actor）。 */
        val followObjectUri: String,
    )

    /**
     * 解析并校验入站 `Undo`。`object` 既可以是**内嵌对象**（推荐、也最常见），
     * 也可以是一个 https URI 字符串（此时只校验 URI 形态与归属，不回溯原活动）。
     */
    fun parseUndo(body: String, localBaseUrl: String): UndoActivity? {
        val obj = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val type = obj.string("type") ?: return null
        if (!type.equals("Undo", ignoreCase = true)) return null
        val actor = obj.string("actor") ?: return null
        if (!isHttpsUri(actor)) return null
        val base = localBaseUrl.trimEnd('/')
        if (base.isEmpty()) return null
        val rawObject = obj["object"]
        val target: String? = when (rawObject) {
            is JsonObject -> {
                val innerType = rawObject.string("type")
                if (innerType == null || !innerType.equals("Follow", ignoreCase = true)) return null
                rawObject.string("object")
            }
            is kotlinx.serialization.json.JsonPrimitive -> rawObject.contentOrNull
            else -> null
        }
        if (target == null || !isHttpsUri(target)) return null
        if (!target.startsWith(base + CHANNEL_ACTOR_PREFIX)) return null
        return UndoActivity(
            activityId = obj.string("id")?.takeIf { isHttpsUri(it) },
            actorUri = actor,
            followObjectUri = target,
        )
    }

    /**
     * 从 `Signature` 头的 `keyId` 推导 actor URI（B1 最后一片的前置）。
     *
     * 常见形态是 `https://host/users/x#main-key` 或 `https://host/ap/channels/x#main-key`：
     * 取 `#` 之前的部分。要求 https 绝对 URI；**不校验 host 是否与 actor 一致**——那属于
     * 取钥后的校验，见 roadmap。
     */
    fun actorUriFromKeyId(keyId: String?): String? {
        if (keyId.isNullOrBlank()) return null
        val withoutFragment = keyId.substringBefore('#')
        if (!isHttpsUri(withoutFragment)) return null
        return withoutFragment
    }

    /**
     * 从远端 actor 文档里取它的 `inbox` 地址（回 `Accept` 要用）。
     *
     * 只接受 **https 绝对 URI**；`sharedInbox` 优先级低于个人 `inbox`——回执发给发起者本人更精确。
     */
    fun parseActorInbox(body: String): String? {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val inbox = root.string("inbox") ?: return null
        return inbox.takeIf { isHttpsUri(it) }
    }

    /** 已通过校验的入站 `Accept`（对端接受了**我们**发出的 Follow）。 */
    data class AcceptActivity(
        val activityId: String?,
        /** 发 `Accept` 的一方（对端 actor）。 */
        val actorUri: String,
        /** 被接受的 `Follow` 的 `object`——即**对端** actor（我们关注的那个）。 */
        val followObjectUri: String,
        /**
         * 被接受的 `Follow` 的 `actor`——即**本实例的频道 actor**（发起关注的一方）。
         *
         * 这个字段此前只在 `parseAccept` 里被校验、**随后丢弃**，于是入站 `Accept` 虽然能
         * 通过解析，路由层却不知道该把哪条出站关系置为已接受（`grep outcome.accept` 为 0）。
         */
        val followerUri: String,
    )

    /**
     * 解析并校验入站 `Accept`（B1 第二十三片）。
     *
     * 为什么需要它：我们会给对端回 `Accept`，对端也会在我们主动 Follow 时回 `Accept`。
     * 若入站只认 Follow/Undo，对端回的 Accept 会被判成 `UNSUPPORTED_ACTIVITY` → 回 401 →
     * **对方按策略重试到放弃**。所以「能收 Accept」是联邦互通的必要条件，不是可选项。
     *
     * @param localBaseUrl 本实例基址；`object.object` 必须落在它的 `/ap/channels/` 前缀下。
     */
    fun parseAccept(body: String, localBaseUrl: String): AcceptActivity? {
        val obj = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val type = obj.string("type") ?: return null
        if (!type.equals("Accept", ignoreCase = true)) return null
        val actor = obj.string("actor") ?: return null
        if (!isHttpsUri(actor)) return null
        val base = localBaseUrl.trimEnd('/')
        if (base.isEmpty()) return null
        val inner = obj["object"] as? JsonObject ?: return null
        val innerType = inner.string("type") ?: return null
        if (!innerType.equals("Follow", ignoreCase = true)) return null
        // 关键：这个 Accept 是在**接受我们发出的 Follow**，所以 Follow 的 `actor`（关注者）
        // 必须是**本实例**的 actor；而被关注的 `object` 是对方，天然在外域。
        // 早期版本把前缀校验错加到 `object` 上，会把对端合法的 Accept 全部拒掉。
        val follower = inner.string("actor") ?: return null
        if (!isHttpsUri(follower)) return null
        val ourHost = runCatching { java.net.URI(base).host }.getOrNull() ?: return null
        val followerHost = runCatching { java.net.URI(follower).host }.getOrNull() ?: return null
        if (!followerHost.equals(ourHost, ignoreCase = true)) return null
        val target = inner.string("object") ?: return null
        if (!isHttpsUri(target)) return null
        return AcceptActivity(
            activityId = obj.string("id")?.takeIf { isHttpsUri(it) },
            actorUri = actor,
            followObjectUri = target,
            followerUri = follower,
        )
    }

    /**
     * 构造出站 `Follow`（B1 第二十六片）：我们要主动关注对端时使用。
     *
     * `actor` 是本实例的频道 actor，`object` 是对端 actor；两处都必须是 https 绝对 URI。
     * 与 [buildAccept] 一样保持**字段顺序固定**，便于快照断言。
     */
    fun buildFollow(actorUri: String, objectUri: String, followId: String): String? {
        if (!isHttpsUri(actorUri) || !isHttpsUri(objectUri) || !isHttpsUri(followId)) return null
        if (actorUri == objectUri) return null
        return buildJsonObject {
            put("@context", "https://www.w3.org/ns/activitystreams")
            put("id", followId)
            put("type", "Follow")
            put("actor", actorUri)
            put("object", objectUri)
        }.toString()
    }
}
