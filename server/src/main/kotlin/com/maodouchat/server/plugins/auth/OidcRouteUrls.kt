package com.maodouchat.server.plugins

import com.maodouchat.server.auth.oidcSanitizeRedirectTo
import java.net.URLDecoder
import java.net.URLEncoder

internal fun buildOidcAuthorizationUrl(
    authorizationEndpoint: String,
    clientId: String,
    redirectUri: String,
    scopes: String,
    state: String,
    codeChallenge: String,
    nonce: String,
): String {
    val query = listOf(
        "response_type" to "code",
        "client_id" to clientId,
        "redirect_uri" to redirectUri,
        "scope" to scopes,
        "state" to state,
        "code_challenge" to codeChallenge,
        "code_challenge_method" to "S256",
        "nonce" to nonce,
    ).joinToString("&") { (key, value) ->
        "${encodeOidcQueryComponent(key)}=${encodeOidcQueryComponent(value)}"
    }
    val separator = when {
        authorizationEndpoint.endsWith('?') || authorizationEndpoint.endsWith('&') -> ""
        '?' in authorizationEndpoint -> "&"
        else -> "?"
    }
    return "$authorizationEndpoint$separator$query"
}

internal fun buildOidcCallbackRedirectUrl(redirectTo: String?, oidcCode: String): String {
    val base = oidcSanitizeRedirectTo(redirectTo)
    val fragmentIndex = base.indexOf('#')
    val rawPathAndQuery = if (fragmentIndex >= 0) base.substring(0, fragmentIndex) else base
    val fragment = if (fragmentIndex >= 0) base.substring(fragmentIndex) else ""
    // 防止 redirectTo 自带 oidc_code 造成参数污染（客户端取首个会拿到攻击者值）：先剔除同名键。
    val pathAndQuery = if ('?' in rawPathAndQuery) {
        val path = rawPathAndQuery.substringBefore('?')
        val kept = rawPathAndQuery.substringAfter('?').split('&').filter { pair ->
            if (pair.isEmpty()) return@filter false
            val key = runCatching {
                URLDecoder.decode(pair.substringBefore('='), Charsets.UTF_8)
            }.getOrDefault(pair.substringBefore('='))
            key != "oidc_code"
        }
        if (kept.isEmpty()) path else "$path?${kept.joinToString("&")}"
    } else {
        rawPathAndQuery
    }
    val separator = when {
        pathAndQuery.endsWith('?') || pathAndQuery.endsWith('&') -> ""
        '?' in pathAndQuery -> "&"
        else -> "?"
    }
    return "${pathAndQuery}${separator}oidc_code=${encodeOidcQueryComponent(oidcCode)}$fragment"
}

private fun encodeOidcQueryComponent(value: String): String =
    URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")
