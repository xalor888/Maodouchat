package com.maodouchat.server.plugins

import java.security.PrivateKey

/**
 * 出站投递的**HTTP 层**（B1 第十三片）：把签名、请求构造与状态码判定包成 worker 需要的
 * `suspend (Pending) -> Boolean`。
 *
 * 传输本身由注入的 [post] 完成（签名 → 发请求 → 返回状态码），因此本类可在无网络环境完整单测；
 * 生产把 [post] 接到项目的 HTTP 客户端即可。
 *
 * ## 判定
 * - `2xx` 视为成功（`202 Accepted` 是 ActivityPub 的常见成功码）；
 * - `3xx` 也视为成功：对端重定向通常意味着"已接受、去别处取"，重投不会更好；
 * - `4xx` / `5xx` / 抛异常 / 非法 URI → **失败**（交给 worker 按策略退避，见 [ActivityPubDeliveryPolicy]）。
 *
 * ## 边界
 * 不做 DNS/私网校验（这是**出站**，目标是对端声明的 inbox；入站侧的 SSRF 防护不适用），
 * 不做请求体压缩、不做 `Accept` 协商。
 */
class ActivityPubHttpSender(
    private val keyId: String,
    private val privateKey: () -> PrivateKey,
    private val hostFor: (uri: String) -> String?,
    private val dateHeader: () -> String,
    private val post: suspend (uri: String, headers: Map<String, String>, body: ByteArray) -> Int,
) {
    /**
     * 交给 [ActivityPubDeliveryWorker] 的 sender。
     *
     * 非 suspend：本方法只是**返回**一个 suspend lambda，自身不做挂起工作，
     * 因此可以在普通装配代码里直接调用（早期写成 suspend 会导致装配处必须处于协程内）。
     */
    fun sender(): suspend (ActivityPubDeliveryQueue.Pending) -> Boolean = { pending ->
        deliver(pending)
    }

    /** 单条投递；任何异常都归为失败。 */
    suspend fun deliver(pending: ActivityPubDeliveryQueue.Pending): Boolean {
        val uri = pending.inboxUri
        if (!uri.startsWith("https://")) return false
        val host = hostFor(uri)?.takeIf { it.isNotBlank() } ?: return false
        val body = pending.payload.toByteArray(Charsets.UTF_8)
        val path = pathOf(uri) ?: return false
        val headers = runCatching {
            ActivityPubOutboundSigner.buildSignedHeaders(
                method = "POST",
                path = path,
                host = host,
                dateHeader = dateHeader(),
                body = body,
                keyId = keyId,
                privateKey = privateKey(),
            ).toMutableMap().apply { put("content-type", "application/activity+json") }
        }.getOrNull() ?: return false

        val status = runCatching { post(uri, headers, body) }.getOrNull() ?: return false
        return status in 200..399
    }

    /** 取 URI 的 path（含 query），失败返回 null。 */
    internal fun pathOf(uri: String): String? = runCatching {
        val parsed = java.net.URI(uri)
        val path = parsed.rawPath?.takeIf { it.isNotEmpty() } ?: return null
        parsed.rawQuery?.let { "$path?$it" } ?: path
    }.getOrNull()
}
