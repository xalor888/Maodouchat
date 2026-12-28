package com.maodouchat.server.plugins

import com.maodouchat.server.auth.OidcIdTokenVerificationResult
import com.maodouchat.server.auth.OidcProviderMetadata
import com.maodouchat.server.auth.OidcProviderResult
import com.maodouchat.server.auth.OidcTokenExchangeResult
import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.repository.OidcAuthRepository
import com.maodouchat.server.repository.UserRepository
import io.ktor.server.routing.Route
import org.slf4j.LoggerFactory

internal val oidcRoutesLogger = LoggerFactory.getLogger("OidcRoutes")
internal const val DEFAULT_OIDC_PROVIDER = "oidc"

/** OIDC status, PKCE login start/callback, one-time code exchange, and authenticated unlink routes. */
internal fun Route.configureOidcRoutes(
    oidcStartRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    oidcCallbackRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    oidcExchangeRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    oidcAuthRepo: OidcAuthRepository = OidcAuthRepository(),
    userRepo: UserRepository = UserRepository(),
    authTokenRepo: AuthTokenRepository = AuthTokenRepository(),
    discover: suspend () -> OidcProviderResult<OidcProviderMetadata> = ::discoverOidcFromServerConfig,
    exchangeAuthorizationCode: suspend (code: String, codeVerifier: String) -> OidcTokenExchangeResult = ::exchangeOidcCodeFromServerConfig,
    verifyIdToken: suspend (idToken: String, expectedNonce: String) -> OidcIdTokenVerificationResult = ::verifyOidcIdTokenFromServerConfig,
    clockMs: () -> Long = System::currentTimeMillis,
) {
    configureOidcStartRoutes(
        oidcStartRateLimiter = oidcStartRateLimiter,
        oidcAuthRepo = oidcAuthRepo,
        discover = discover,
    )
    configureOidcCallbackRoutes(
        oidcCallbackRateLimiter = oidcCallbackRateLimiter,
        oidcAuthRepo = oidcAuthRepo,
        userRepo = userRepo,
        discover = discover,
        exchangeAuthorizationCode = exchangeAuthorizationCode,
        verifyIdToken = verifyIdToken,
        clockMs = clockMs,
    )
    configureOidcSessionRoutes(
        oidcExchangeRateLimiter = oidcExchangeRateLimiter,
        oidcAuthRepo = oidcAuthRepo,
        userRepo = userRepo,
        authTokenRepo = authTokenRepo,
        clockMs = clockMs,
    )
}
