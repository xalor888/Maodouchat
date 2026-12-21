package com.maodouchat.core.model

import kotlinx.serialization.Serializable

/** `GET /api/auth/oidc/status` response. */
@Serializable
data class OidcStatusDto(
    val enabled: Boolean = false,
    val registrationAllowed: Boolean = false,
)

/** `POST /api/auth/oidc/start` request body. */
@Serializable
data class OidcStartRequest(
    val redirectTo: String,
)

/** `POST /api/auth/oidc/start` response. */
@Serializable
data class OidcStartResponse(
    val ok: Boolean = false,
    val authorizationUrl: String = "",
    val expiresInSeconds: Int = 0,
)

/** `POST /api/auth/oidc/exchange` request body. */
@Serializable
data class OidcExchangeRequest(
    val code: String,
)

/** `POST /api/auth/oidc/unlink` request body. */
@Serializable
data class OidcUnlinkRequest(
    val provider: String? = null,
)

/** `POST /api/auth/oidc/unlink` response. */
@Serializable
data class OidcUnlinkResponse(
    val ok: Boolean = false,
    val unlinked: Boolean = false,
)
