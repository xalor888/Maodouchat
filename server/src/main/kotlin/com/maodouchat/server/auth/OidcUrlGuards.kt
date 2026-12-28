package com.maodouchat.server.auth

import java.net.InetAddress
import java.net.URI

internal sealed class UrlValidation {
    data class Valid(val uri: URI, val normalized: String) : UrlValidation()
    data class Invalid(val error: OidcProviderError.InvalidUrl) : UrlValidation()
}

private val IPV4_LITERAL_REGEX = Regex("""^\d{1,3}(\.\d{1,3}){3}$""")

internal fun validateOidcUrl(
    raw: String,
    field: String,
    allowLoopbackHttp: Boolean,
    allowQuery: Boolean,
): UrlValidation {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) {
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, "$field must not be blank."))
    }
    val uri = try {
        URI(trimmed)
    } catch (_: Exception) {
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, "$field is not a valid URI."))
    }
    if (!uri.isAbsolute || uri.isOpaque) {
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, "$field must be an absolute URL."))
    }
    val host = uri.host
    if (host.isNullOrBlank()) {
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, "$field must include a valid host."))
    }
    if (uri.rawUserInfo != null) {
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, "$field must not contain userinfo."))
    }
    if (uri.rawFragment != null) {
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, "$field must not contain a fragment."))
    }
    if (!allowQuery && uri.rawQuery != null) {
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, "$field must not contain a query string."))
    }
    val scheme = uri.scheme?.lowercase() ?: ""
    val isHttps = scheme == "https"
    val isAllowedLoopbackHttp = allowLoopbackHttp && scheme == "http" && isLoopbackHost(host)
    if (!isHttps && !isAllowedLoopbackHttp) {
        val reason = if (allowLoopbackHttp) {
            "$field must use https:// (or http:// on a loopback host in test mode)."
        } else {
            "$field must use https://."
        }
        return UrlValidation.Invalid(OidcProviderError.InvalidUrl(field, reason))
    }
    // SSRF 硬防线：拒绝字面量私网/回环/链路本地/元数据 IP（含 IPv4 CGNAT 与 IPv6 ULA）。
    if (isDisallowedLiteralIp(host) && !(allowLoopbackHttp && isLoopbackHost(host))) {
        return UrlValidation.Invalid(
            OidcProviderError.InvalidUrl(field, "$field must not target a private, loopback, or link-local address.")
        )
    }
    val normalizedScheme = scheme + trimmed.substring(trimmed.indexOf("://"))
    return UrlValidation.Valid(uri, normalizedScheme)
}

/**
 * DNS 解析后的第二道 SSRF 检查：字面量 IP 已被 [validateOidcUrl] 拦下，但普通域名也可能解析到
 * 回环/私网/链路本地/元数据地址。这里在发请求前解析所有 A/AAAA 记录并拒绝任一命中。
 * （注：JDK HttpClient 会独立再解析一次，仍存在 DNS rebinding TOCTOU 的理论窗口；
 * 生产部署应同时限制 OIDC_ISSUER 为可信域名并监控 DNS。）
 */
internal fun validateResolvedOidcHost(
    uri: URI,
    allowLoopbackHttp: Boolean,
    hostResolver: (String) -> List<InetAddress> = { host -> InetAddress.getAllByName(host).toList() },
) {
    val host = uri.host ?: throw IllegalArgumentException("OIDC endpoint missing host.")
    if (allowLoopbackHttp && isLoopbackHost(host)) return
    val addresses = try {
        hostResolver(host)
    } catch (error: Exception) {
        throw IllegalArgumentException("OIDC endpoint host could not be resolved.", error)
    }
    if (addresses.isEmpty() || addresses.any { isDisallowedAddress(it) }) {
        throw IllegalArgumentException("OIDC endpoint resolved to a disallowed address.")
    }
}

internal fun isDisallowedLiteralIp(host: String): Boolean {
    val normalized = host.removePrefix("[").removeSuffix("]")
    val isV4 = IPV4_LITERAL_REGEX.matches(normalized)
    val isV6 = normalized.contains(':')
    if (!isV4 && !isV6) return false
    val address = runCatching { InetAddress.getByName(normalized) }.getOrNull() ?: return true
    return isDisallowedAddress(address)
}

internal fun isDisallowedAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress
    ) {
        return true
    }
    val bytes = address.address
    if (bytes.size == 4) {
        val firstOctet = bytes[0].toInt() and 0xff
        val secondOctet = bytes[1].toInt() and 0xff
        if (firstOctet == 100 && secondOctet in 64..127) return true
    } else if (bytes.size == 16) {
        val firstByte = bytes[0].toInt() and 0xff
        if ((firstByte and 0xfe) == 0xfc) return true
    }
    return false
}

internal fun isLoopbackHost(host: String): Boolean =
    host.equals("localhost", ignoreCase = true) ||
        host == "127.0.0.1" ||
        host == "::1" ||
        host == "[::1]"
