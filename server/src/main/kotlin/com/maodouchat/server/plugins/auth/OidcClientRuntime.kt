package com.maodouchat.server.plugins

import com.maodouchat.server.auth.OidcIdTokenVerificationResult
import com.maodouchat.server.auth.OidcProviderClient
import com.maodouchat.server.auth.OidcProviderError
import com.maodouchat.server.auth.OidcProviderMetadata
import com.maodouchat.server.auth.OidcProviderResult
import com.maodouchat.server.auth.OidcTokenExchangeResult
import com.maodouchat.server.config.ServerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class ServerOidcClientKey(
    val issuer: String,
    val clientId: String,
    val clientSecret: String,
    val redirectUri: String,
    val scopes: String,
) {
    override fun toString(): String =
        "ServerOidcClientKey(issuer=$issuer, clientId=$clientId, clientSecret=[REDACTED], redirectUri=$redirectUri)"
}

private val serverOidcClientLock = Any()

@Volatile
private var cachedServerOidcClient: Pair<ServerOidcClientKey, OidcProviderClient>? = null

private fun currentServerOidcClient(): OidcProviderClient? {
    if (!ServerConfig.oidcConfigured()) return null
    val key = ServerOidcClientKey(
        issuer = ServerConfig.oidcIssuer,
        clientId = ServerConfig.oidcClientId,
        clientSecret = ServerConfig.oidcClientSecret,
        redirectUri = ServerConfig.oidcRedirectUri,
        scopes = ServerConfig.oidcScopes,
    )
    cachedServerOidcClient?.let { (cachedKey, client) ->
        if (cachedKey == key) return client
    }
    return synchronized(serverOidcClientLock) {
        cachedServerOidcClient?.let { (cachedKey, client) ->
            if (cachedKey == key) return client
        }
        val client = OidcProviderClient.fromServerConfig()
        cachedServerOidcClient = key to client
        client
    }
}

private fun resolveServerOidcClient(): OidcProviderResult<OidcProviderClient> {
    val client = try {
        currentServerOidcClient()
    } catch (_: IllegalArgumentException) {
        return OidcProviderResult.Failure(
            OidcProviderError.InvalidRequest("OIDC configuration is incomplete."),
        )
    } ?: return OidcProviderResult.Failure(
        OidcProviderError.InvalidRequest("OIDC is not configured."),
    )
    return OidcProviderResult.Ok(client)
}

internal suspend fun discoverOidcFromServerConfig(): OidcProviderResult<OidcProviderMetadata> =
    withContext(Dispatchers.IO) {
        when (val resolved = resolveServerOidcClient()) {
            is OidcProviderResult.Ok -> resolved.value.discover()
            is OidcProviderResult.Failure -> resolved
        }
    }

internal suspend fun exchangeOidcCodeFromServerConfig(
    code: String,
    codeVerifier: String,
): OidcTokenExchangeResult = withContext(Dispatchers.IO) {
    when (val resolved = resolveServerOidcClient()) {
        is OidcProviderResult.Ok -> resolved.value.exchangeAuthorizationCode(code = code, codeVerifier = codeVerifier)
        is OidcProviderResult.Failure -> OidcTokenExchangeResult.Failure(resolved.error)
    }
}

internal suspend fun verifyOidcIdTokenFromServerConfig(
    idToken: String,
    expectedNonce: String,
): OidcIdTokenVerificationResult = withContext(Dispatchers.IO) {
    when (val resolved = resolveServerOidcClient()) {
        is OidcProviderResult.Ok -> resolved.value.verifyIdToken(idToken = idToken, expectedNonce = expectedNonce)
        is OidcProviderResult.Failure -> OidcIdTokenVerificationResult.ProviderError(resolved.error)
    }
}
