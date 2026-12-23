package com.maodouchat.server.common

import java.net.InetAddress
import java.net.URI

/**
 * 联邦**出站请求**的目标校验（SSRF 防线）。
 *
 * ## 为什么需要它
 * 在 B1 第二十八片把 `followRemote` 接到 HTTP 端点之后，**普通频道主就能让服务器去连任意地址**：
 * `POST /api/channels/{id}/federation-follow` 的 `actorUri` 由调用方给，服务器随后对
 * `{scheme}://{host}/...` 发真实请求。`ActivityPubKeyFetcher` 的 KDoc 明确写了"不做 DNS/私网校验"——
 * 那在"服务端自己配置对端"时成立，一旦目标由**用户输入**决定就不成立了。
 *
 * 攻击面（盲 SSRF，响应不回显但副作用真实存在）：
 * - 打内网 HTTP 服务（`https://internal-jenkins:8443/job/x/build`）；
 * - 探测端口存活（连不上与连得上耗时不同）；
 * - 云元数据（多数要求 http，但自建环境常见 https）。
 *
 * ## 校验内容
 * 1. 必须是 `https`（明文 http 一律拒绝：联邦身份不该走明文）；
 * 2. 主机名解析出的**每一条** A/AAAA 记录都必须通过 [isAllowedFederationAddress]；
 * 3. 主机名本身不能是 `localhost` 之类的别名。
 *
 * ## 局限（如实说明）
 * 解析与真正建立连接之间仍有 DNS rebinding 的 TOCTOU 窗口——JDK/CIO 客户端会各自再解析一次。
 * 彻底消除需要在 socket 层固定 IP（例如自定义 `DnsResolver`）。当前实现**显著收窄**了攻击面，
 * 且成本极低；更强的方案留作后续。
 */
internal object FederationOutboundGuard {

    /** 校验结果：`null` 表示通过，否则是拒绝原因（供日志与 4xx 提示）。 */
    fun rejectReason(uri: String, resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }): String? {
        val parsed = runCatching { URI(uri) }.getOrNull() ?: return "uri unparsable"
        if (!parsed.scheme.equals("https", ignoreCase = true)) return "https required"
        val host = parsed.host ?: return "host missing"
        if (host.equals("localhost", ignoreCase = true)) return "loopback host"
        val addresses = runCatching { resolve(host) }.getOrNull()
        if (addresses.isNullOrEmpty()) return "host unresolved"
        return if (addresses.any { !it.isAllowedFederationAddress() }) "resolved to disallowed address" else null
    }

    /** 是否允许作为联邦出站目标（不允许回环 / 私网 / 链路本地 / CGNAT / 保留段）。 */
    fun isAllowed(uri: String): Boolean = rejectReason(uri) == null
}

/**
 * 联邦出站允许的地址：复用 [isAllowedWebhookAddress] 的判定（同一套保留段清单），
 * 并**额外**要求不是回环——webhook 允许显式放行回环用于本地测试，联邦不允许。
 */
internal fun InetAddress.isAllowedFederationAddress(): Boolean = isAllowedWebhookAddress(allowLoopback = false)
