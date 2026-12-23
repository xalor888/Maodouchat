package com.maodouchat.server.plugins

import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.util.Base64

/**
 * 出站联邦请求的**签名头构造**（B1 第十二片）。
 *
 * 与 [ActivityPubSignature] 成对：这里签、那边验。产出三件对端需要的东西：
 * `Signature`（cavage 风格，覆盖 `(request-target) host date`）、`Digest`（body 的 SHA-256）、`Date`。
 *
 * ## 为什么签名头只覆盖三个字段
 * 覆盖面越大越容易因为代理改写头而失败。`(request-target) + host + date` 是 Mastodon 等实现的
 * 最小公共集；`Digest` 单独覆盖 body，两者合起来等价于"方法+路径+主机+时间+正文"都被约束。
 *
 * ## 边界
 * - 不做 HTTP、不重试（由 [ActivityPubDeliveryWorker] 与传输层负责）；
 * - 私钥来自 [FederationActorKey] 的派生结果；轮换 `JWT_SECRET` 会让出站签名与已发布公钥错位，
 *   这一点在 [FederationActorKey] 的 KDoc 里已有警示。
 */
object ActivityPubOutboundSigner {

    /** 参与签名的头（顺序即签名串顺序，必须与对端解析一致）。 */
    val SIGNED_HEADERS: List<String> = listOf("(request-target)", "host", "date")

    /**
     * 构造可直接挂到请求上的头。返回值包含 `host`/`date`/`digest`/`signature`。
     *
     * @param method HTTP 方法（内部小写化，符合 cavage 的 `(request-target)` 规范）
     * @param path 请求路径（含前缀，不含 scheme/host）
     */
    fun buildSignedHeaders(
        method: String,
        path: String,
        host: String,
        dateHeader: String,
        body: ByteArray,
        keyId: String,
        privateKey: PrivateKey,
    ): Map<String, String> {
        require(path.startsWith("/")) { "path must start with /" }
        require(host.isNotBlank()) { "host must not be blank" }
        require(keyId.isNotBlank()) { "keyId must not be blank" }

        val requestTarget = "${method.lowercase()} $path"
        val signingString = buildString {
            append("(request-target): ").append(requestTarget)
            append("\nhost: ").append(host)
            append("\ndate: ").append(dateHeader)
        }
        val signer = Signature.getInstance("Ed25519")
        signer.initSign(privateKey)
        signer.update(signingString.toByteArray(Charsets.UTF_8))
        val signatureBase64 = Base64.getEncoder().encodeToString(signer.sign())

        val digest = "SHA-256=" + Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(body),
        )
        return mapOf(
            "host" to host,
            "date" to dateHeader,
            "digest" to digest,
            "signature" to
                """keyId="$keyId",headers="${SIGNED_HEADERS.joinToString(" ")}",signature="$signatureBase64"""",
        )
    }
}
