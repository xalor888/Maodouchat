package com.maodouchat.domain.calls

import java.net.URI

/**
 * ABI + checksum helpers for WebRtcNativeLibraryLoader.
 * Release APK is arm64-only; debug emulator is typically x86_64.
 */
object WebRtcNativeDownloadPolicy {
    val HOSTED_ABIS: Set<String> = setOf("arm64-v8a", "x86_64")

    private val OFFICIAL_HOSTS = setOf("chat.mdou.me", "mdou.me")
    private const val OFFICIAL_SUFFIX = ".mdou.me"
    private val LOOPBACK_HOSTS = setOf("10.0.2.2", "localhost", "127.0.0.1")

    fun requestAbi(supportedAbis: Array<String>): String {
        for (abi in supportedAbis) {
            if (abi in HOSTED_ABIS) return abi
        }
        return supportedAbis.firstOrNull { it.startsWith("arm64") }
            ?: "arm64-v8a"
    }

    /**
     * 原生库下载源门禁：动态下载的 .so 会被 System.load，必须按 RFC 3986 解析，
     * 不能手工截 authority（否则 userinfo/query/fragment 可把实际主机藏到白名单之后）。
     *
     * 规则：禁止 userinfo；host 必须非空且不含空白/反斜杠；本地回环只认
     * 10.0.2.2 / localhost / 127.0.0.1；其余仅允许 https 精确匹配官服白名单、
     * .mdou.me 子域或运行时配置的自建服务器主机。
     */
    fun isOriginTrusted(url: String, runtimeHost: String? = null): Boolean {
        val uri = parseUri(url) ?: return false
        if (uri.rawUserInfo != null) return false
        val authority = uri.rawAuthority ?: return false
        if (!isSafeAuthority(authority)) return false
        val host = uri.host ?: return false
        if (!isSafeHost(host)) return false
        val normalizedHost = host.lowercase()
        val scheme = uri.scheme?.lowercase() ?: return false
        if (normalizedHost in LOOPBACK_HOSTS) {
            // 本地回环用于 debug/emulator，http/https 均可，但绝不允许 userinfo。
            return scheme == "http" || scheme == "https"
        }
        if (scheme != "https") return false
        if (normalizedHost in OFFICIAL_HOSTS || normalizedHost.endsWith(OFFICIAL_SUFFIX)) return true
        val runtime = runtimeHost?.trim().orEmpty()
        return runtime.isNotBlank() && isSafeHost(runtime) && normalizedHost == runtime.lowercase()
    }

    /**
     * 从配置的 API base URL 提取自建服务器主机；解析失败或带 userinfo 时返回 null，
     * 避免调用方再用 substring 手工拼接出可被伪装的主机名。
     */
    fun trustedRuntimeHost(baseUrl: String): String? {
        val uri = parseUri(baseUrl) ?: return null
        if (uri.rawUserInfo != null) return null
        if (uri.rawQuery != null || uri.rawFragment != null) return null
        val authority = uri.rawAuthority ?: return null
        if (!isSafeAuthority(authority)) return null
        val host = uri.host ?: return null
        return host.lowercase().takeIf(::isSafeHost)
    }

    private fun parseUri(value: String): URI? = try {
        URI(value.trim())
    } catch (_: Exception) {
        null
    }

    private fun isSafeAuthority(authority: String): Boolean =
        authority.isNotEmpty() && authority.none { it.isWhitespace() || it == '\\' }

    private fun isSafeHost(host: String): Boolean =
        host.isNotEmpty() && host.none { it.isWhitespace() || it == '\\' }

    /**
     * Prefer an explicit content hash header. Fall back to ETag, stripping
     * weak-validator prefix and quotes (Caddy/Ktor may wrap SHA-256).
     */
    fun parseChecksum(etag: String?, contentSha256: String?): String? {
        contentSha256?.trim()?.lowercase()?.takeIf { it.length == 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
            ?.let { return it }
        val raw = etag?.trim().orEmpty()
        if (raw.isBlank()) return null
        val stripped = raw
            .removePrefix("W/")
            .removePrefix("w/")
            .trim()
            .trim('"')
            .lowercase()
        return stripped.takeIf { it.length == 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
    }

    /**
     * Cryptographically verify downloaded native library against checksum.
     */
    fun verifyIntegrity(actualSha256: String, expectedChecksum: String?): Boolean {
        if (actualSha256.isBlank() || actualSha256.length != 64) return false
        val expected = expectedChecksum?.trim()?.lowercase() ?: return false
        return actualSha256.trim().lowercase() == expected
    }
}
