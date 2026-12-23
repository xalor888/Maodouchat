package com.maodouchat.server.plugins

/**
 * 把"取远端 actor 文档"这一步做成可测的纯适配器（补齐 `b1-wiring-patch.md` 里的最后一处待写代码）。
 *
 * [ActivityPubRemoteKeyResolver] 需要 `fetch: suspend (uri) -> Result<String>`；本类把那件事
 * 从 HTTP 细节里剥出来：只做**状态码判定 + 体积上限 + 只允许 https**，真正的传输由注入的 [get] 完成。
 *
 * ## 边界
 * - **SSRF 校验不在本类**：它是传输层职责，落在
 *   [`FederationOutboundGuard`](../../../../../../common/FederationOutboundGuard.kt) 与
 *   `Routing.kt` 的 `federationHttpGet` 出口上。本类只做"状态码/体积/协议"这层判定，
 *   这样单测可以用假的 `get` 而不触发真实 DNS。
 *   （历史：本类早先的注释写着"不做 DNS/私网校验，因为目标是对方 actor"——
 *   那句话在"服务端自选对端"时成立；`followRemote` 接上用户可调用的端点后**不再成立**。）
 * - 不做缓存（缓存由 `ActivityPubRemoteKeyResolver` 负责，避免两处 TTL 打架）；
 * - 不做重定向跟随（由传输层决定），`3xx` 一律视为失败——静默跟随会把请求带到未校验的主机。
 */
class ActivityPubKeyFetcher(
    private val get: suspend (uri: String) -> Pair<Int, String>,
    private val maxBodyChars: Int = MAX_BODY_CHARS,
) {
    /** 供 [ActivityPubRemoteKeyResolver] 使用的 fetch。 */
    fun fetcher(): suspend (String) -> Result<String> = { uri -> fetch(uri) }

    suspend fun fetch(uri: String): Result<String> {
        if (!uri.startsWith("https://")) return Result.failure(IllegalArgumentException("https required"))
        val (status, body) = runCatching { get(uri) }.getOrElse {
            return Result.failure(it)
        }
        if (status !in 200..299) return Result.failure(IllegalStateException("actor fetch http $status"))
        if (body.isBlank()) return Result.failure(IllegalStateException("empty actor document"))
        if (body.length > maxBodyChars) return Result.failure(IllegalStateException("actor document too large"))
        return Result.success(body)
    }

    companion object {
        /** 单个 actor 文档的体积上限：正常文档几 KB，1 MB 足够且能挡住恶意膨胀。 */
        const val MAX_BODY_CHARS: Int = 1_048_576
    }
}
