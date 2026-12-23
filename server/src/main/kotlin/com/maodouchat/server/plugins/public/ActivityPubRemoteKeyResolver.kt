package com.maodouchat.server.plugins

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * 远端 actor 公钥解析（B1 最后一片的前置）。
 *
 * 入站验签需要 `keyId` 对应的公钥，而公钥在**对方的 actor 文档**里。本类负责：
 * 1. 拉取 actor 文档（HTTP 由注入的 [fetch] 完成，便于单测与替换传输层）；
 * 2. 从 `publicKey` 里取出与该 `keyId` **完全匹配**的那把公钥（`publicKey.id == keyId`）；
 * 3. 校验 `publicKey.owner` 与 `keyId` 推导出的 actor URI **一致**（防止用 A 的 keyId 声明 B 的密钥）；
 * 4. 带 TTL 缓存成功结果（失败不缓存，避免一次网络抖动把对方永久拉黑）。
 *
 * ## 边界（诚实标注）
 * - **没有任何信任锚**：本类只保证「文档自洽」，不保证「这个域名确实属于那个人」；
 * - 不做撤销/轮换通知（keyId 变了就是新 key，旧 key 仍能验旧签名——这是 ActivityPub 的常态）；
 * - 不做请求节流（属于调用方/HTTP 层职责）。
 */
class ActivityPubRemoteKeyResolver(
    private val fetch: suspend (uri: String) -> Result<String>,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private val cache = object : LinkedHashMap<String, Entry>(64, 0.75f, false) {}

    private data class Entry(val pem: String, val expiresAt: Long)

    /** 解析结果：公钥 PEM 与其声明所属的 actor URI。 */
    data class ResolvedKey(val keyId: String, val ownerUri: String, val publicKeyPem: String)

    /**
     * 解析 [keyId] 对应公钥。任何不合法、文档缺字段、owner 不一致、网络失败都返回 `failure`。
     */
    suspend fun resolve(keyId: String): Result<ResolvedKey> {
        val actorUri = ActivityPubActivities.actorUriFromKeyId(keyId)
            ?: return Result.failure(IllegalArgumentException("invalid keyId"))
        synchronized(cache) {
            val hit = cache[keyId]
            if (hit != null && clock() < hit.expiresAt) {
                return Result.success(ResolvedKey(keyId, actorUri, hit.pem))
            }
        }
        return fetch(actorUri).mapCatching { body ->
            val resolved = parseActorKey(body, keyId, actorUri)
                ?: error("actor document does not expose a matching publicKey")
            synchronized(cache) {
                if (cache.size >= maxEntries) cache.clear()
                cache[keyId] = Entry(resolved.publicKeyPem, clock() + ttlMs)
            }
            resolved
        }
    }

    /** 清空缓存（测试或手动失效用）。 */
    fun clear() = synchronized(cache) { cache.clear() }

    companion object {
        const val DEFAULT_TTL_MS: Long = 60L * 60L * 1000L
        const val DEFAULT_MAX_ENTRIES: Int = 512

        private val json = Json { ignoreUnknownKeys = true }

        /**
         * 从 actor 文档里提取与 [keyId] 匹配的公钥，并校验 `owner` 与 [actorUri] 一致。
         * 供单测直接使用；任何不符合都返回 null。
         */
        fun parseActorKey(body: String, keyId: String, actorUri: String): ResolvedKey? {
            val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
            val publicKey = root["publicKey"] as? JsonObject ?: return null
            val id = publicKey.string("id") ?: return null
            if (id != keyId) return null
            val owner = publicKey.string("owner") ?: return null
            if (owner != actorUri) return null
            val pem = publicKey.string("publicKeyPem") ?: return null
            if (!pem.contains("BEGIN PUBLIC KEY")) return null
            return ResolvedKey(keyId = keyId, ownerUri = owner, publicKeyPem = pem)
        }

        private fun JsonObject.string(key: String): String? =
            (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    }
}
