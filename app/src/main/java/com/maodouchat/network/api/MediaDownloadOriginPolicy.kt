package com.maodouchat.network.api

import java.net.URI

/**
 * P1-SEC-01：动态图下载的鉴权边界。
 *
 * 只允许把 Bearer token 发给与 API base 完全同源（scheme + host + port）的地址。
 * 跨域图片仍可下载，但不带 token——第三方/CDN 地址拿不到登录凭证。
 *
 * 用 [URI] 解析后比较结构化的 origin，不做字符串前缀判断：
 * userinfo、空 host、空白/反斜杠、非 http(s) scheme 一律视为不可信。
 */
internal object MediaDownloadOriginPolicy {

    fun shouldAttachBearer(imageUrl: String, apiBaseUrl: String): Boolean {
        val imageOrigin = parseOrigin(imageUrl) ?: return false
        val apiOrigin = parseOrigin(apiBaseUrl) ?: return false
        return imageOrigin == apiOrigin
    }

    private data class Origin(val scheme: String, val host: String, val port: Int)

    private fun parseOrigin(value: String): Origin? {
        val uri = try {
            URI(value.trim())
        } catch (_: Exception) {
            return null
        }
        val rawAuthority = uri.rawAuthority ?: return null
        if (rawAuthority.any { it.isWhitespace() || it == '\\' }) return null
        // userinfo 会让实际连接目标与视觉上的首段主机不一致，直接拒绝。
        if (uri.rawUserInfo != null) return null
        if (uri.isOpaque) return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase() ?: return null
        if (host.isBlank() || host.any { it.isWhitespace() || it == '\\' }) return null
        val port = uri.port
        if (port !in -1..65535) return null
        return Origin(scheme, host, effectivePort(scheme, port))
    }

    private fun effectivePort(scheme: String, port: Int): Int = when {
        port != -1 -> port
        scheme == "https" -> 443
        else -> 80
    }
}
