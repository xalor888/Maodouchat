package com.maodouchat.server.plugins

import com.maodouchat.server.auth.JwtConfig
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.repository.isAccessTokenAllowed
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.response.*

private const val USER_JWT_PROVIDER = "auth-jwt"
private const val ADMIN_JWT_PROVIDER = "admin-jwt"

fun Application.configureAuthentication() {
    val authTokenRepo = AuthTokenRepository()

    // 两个 provider 共用同一份准入判定：复用路径与原生 provider 的 validate 必须逐字一致。
    val userValidate: suspend (ApplicationCall, JWTCredential) -> Principal? = { _, credential ->
        val userId = credential.payload.subject
        if (
            userId != null &&
            authTokenRepo.isAccessTokenAllowed(
                userId = userId,
                tokenVersion = JwtConfig.tokenVersion(credential.payload),
                tokenId = credential.payload.id,
                authSessionId = JwtConfig.authSessionId(credential.payload),
                requireAuthSession = true
            )
        ) {
            JWTPrincipal(credential.payload)
        } else {
            null
        }
    }
    val adminValidate: suspend (ApplicationCall, JWTCredential) -> Principal? = { _, credential ->
        val userId = credential.payload.subject
        if (
            userId != null &&
            JwtConfig.isAdminSession(credential.payload) &&
            authTokenRepo.isAccessTokenAllowed(
                userId = userId,
                tokenVersion = JwtConfig.tokenVersion(credential.payload),
                tokenId = credential.payload.id
            )
        ) {
            JWTPrincipal(credential.payload)
        } else {
            null
        }
    }

    install(Authentication) {
        // 限流器（Plugins 阶段）已验过签的请求在这里直接复用，一次请求只做一次 HMAC 校验。
        register(
            ReusingJwtAuthenticationProvider(
                providerName = USER_JWT_PROVIDER,
                validateCredential = userValidate,
                respondUnauthorized = { call ->
                    call.respond(HttpStatusCode.Unauthorized, ErrorResponse("Token 无效或已过期"))
                },
            )
        )

        jwt(ADMIN_JWT_PROVIDER) {
            verifier(JwtConfig.verifier)
            validate(adminValidate)
            challenge { _, _ ->
                call.respond(HttpStatusCode.Unauthorized, ErrorResponse("管理员会话无效或已过期"))
            }
        }
    }
}
