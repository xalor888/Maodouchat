package com.maodouchat.server.plugins

import com.maodouchat.server.auth.JwtConfig
import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.model.AuthResponse
import com.maodouchat.server.model.UserResponse
import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.repository.getAccessTokenVersion
import com.maodouchat.server.repository.issueRefreshToken
import com.maodouchat.server.repository.IssuedRefreshToken
import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall

/**
 * 认证/地址/账号 helper 簇（从 RoutingHelpers.kt 按域拆出，零行为改动）。
 */

// ── 地址解析 ──────────────────────────

internal fun ApplicationCall.remoteHost(): String {
    val trustProxyHeaders = ServerConfig.trustProxyHeaders
    return resolveClientAddress(
        trustProxyHeaders = trustProxyHeaders,
        // 不信任代理时不要读这两个头：Netty 的 header 查找是按名字做 ASCII 哈希的，
        // 每请求白付两次查找（JFR 里 remoteHost 1.2%）。入参语义不变。
        xRealIp = if (trustProxyHeaders) request.headers["X-Real-IP"] else null,
        xForwardedFor = if (trustProxyHeaders) request.headers[HttpHeaders.XForwardedFor] else null,
        // remoteAddress 是 IP 字面量；remoteHost 会走 InetAddress.getHostName() 反向 DNS，
        // 在 Netty 事件循环线程上同步阻塞（thread dump 实测停在 getHostByAddr）。
        directAddress = request.local.remoteAddress
    )
}

internal fun resolveClientAddress(
    trustProxyHeaders: Boolean,
    xRealIp: String?,
    xForwardedFor: String?,
    directAddress: String?
): String {
    fun proxyIp(value: String?): String? = value
        ?.trim()
        ?.takeIf { it.isNotEmpty() && it.length <= 64 && it.all { char -> char.isDigit() || char in "abcdefABCDEF:." } }

    if (trustProxyHeaders) {
        proxyIp(xRealIp)?.let { return it }
        proxyIp(xForwardedFor?.substringAfterLast(','))?.let { return it }
    }
    return directAddress
        ?.trim()
        ?.take(100)
        ?.takeIf { it.isNotBlank() }
        ?: "unknown"
}

/**
 * 从 Authorization 头取出 Bearer token；不合法返回 null。
 *
 * 口径 = 「Ktor `parseAuthorizationHeader` 会解析成 `HttpAuthHeader.Single(scheme, blob)`，
 * 且 scheme 是 Bearer」：scheme 与 token 之间只认空格（tab 不算分隔符），token 必须是
 * RFC 6750 的 token68 字符集（`[A-Za-z0-9-._~+/]+=*`）。
 *
 * 为什么要卡到 token68：限流器验签成功后会把结果挂到 call 上，`authenticate` 直接复用、
 * **不再二次解析** Authorization 头（上一版两次解析中第二次的 `parseAuthorizationHeader`
 * 在 JFR 里占 7%）。只有在「本函数接受的 token 一定是 Ktor 会解析成 Single 的 token」时，
 * 跳过第二次解析才与旧行为逐字等价——否则像 `Bearer a@b` 这种头旧代码会 401（Ktor 解析成
 * Parameterized），新代码却会放行。收紧字符集只会让畸形 token 回到「未认证 IP 预算 +
 * 401」，不会放松鉴权。
 *
 * 实现保持单次扫描、只做一次 `substring`（旧版两次 trim + 三次 substring，是本轮 JFR 里
 * 限流路径最大单项 CPU）。
 */
internal fun String?.bearerTokenOrNull(): String? {
    val header = this ?: return null
    var start = 0
    var end = header.length
    while (start < end && header[start].isWhitespace()) start++
    while (end > start && header[end - 1].isWhitespace()) end--
    if (start >= end) return null

    // scheme 固定 6 个字符（"Bearer"），且必须由空格分隔。
    val separator = header.indexOf(' ', start)
    if (separator <= start || separator - start != 6) return null
    if (!header.regionMatches(start, "Bearer", 0, 6, ignoreCase = true)) return null

    var tokenStart = separator + 1
    while (tokenStart < end && header[tokenStart].isWhitespace()) tokenStart++
    if (tokenStart >= end) return null

    // token68：允许尾部 '=' 填充，填充之后不允许再出现其它字符。
    var sawPadding = false
    for (index in tokenStart until end) {
        when (header[index]) {
            in 'A'..'Z', in 'a'..'z', in '0'..'9',
            '-', '.', '_', '~', '+', '/' -> if (sawPadding) return null
            '=' -> sawPadding = true
            else -> return null
        }
    }
    return header.substring(tokenStart, end)
}

// ── 认证辅助 ──────────────────────────

internal fun issueAuthResponse(
    user: UserResponse,
    authTokenRepo: AuthTokenRepository,
    issuedRefreshToken: IssuedRefreshToken? = null
): AuthResponse {
    val refreshToken = issuedRefreshToken ?: authTokenRepo.issueRefreshToken(user.id)
    val access = JwtConfig.generateAccessToken(
        userId = user.id,
        tokenVersion = authTokenRepo.getAccessTokenVersion(user.id),
        authSessionId = refreshToken.sessionId
    )
    return AuthResponse(
        token = access.token,
        userId = user.id,
        name = user.name,
        refreshToken = refreshToken.token,
        expiresAt = access.expiresAtMs,
        refreshExpiresAt = refreshToken.expiresAt
    )
}

// ── 账号辅助 ──────────────────────────

internal fun String.normalizedEmail(): String = trim().lowercase()

/** Returns whether [email]'s normalized domain is forbidden for new registrations. */
internal fun isRegistrationEmailDomainBlocked(
    email: String,
    blocklist: Set<String> = ServerConfig.emailDomainBlocklist,
): Boolean {
    val domain = email.normalizedEmail().substringAfterLast('@', "")
    return domain.isNotBlank() && domain in blocklist
}
