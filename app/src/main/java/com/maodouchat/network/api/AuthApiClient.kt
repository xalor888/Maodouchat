package com.maodouchat.network.api

import com.maodouchat.core.model.AuthResponse
import com.maodouchat.core.model.ChangePasswordRequest
import com.maodouchat.core.model.DeleteAccountRequest
import com.maodouchat.core.model.DeleteAccountResponse
import com.maodouchat.core.model.LoginRequest
import com.maodouchat.core.model.OidcExchangeRequest
import com.maodouchat.core.model.OidcStartRequest
import com.maodouchat.core.model.OidcStartResponse
import com.maodouchat.core.model.OidcStatusDto
import com.maodouchat.core.model.OidcUnlinkRequest
import com.maodouchat.core.model.OidcUnlinkResponse
import com.maodouchat.core.model.RefreshTokenRequest
import com.maodouchat.core.model.RegisterRequest
import com.maodouchat.core.model.RegisterWithCodeRequest
import com.maodouchat.core.model.ResetPasswordRequest
import com.maodouchat.core.model.SendCodeRequest
import com.maodouchat.core.network.AuthApi
import com.maodouchat.domain.messaging.TotpResponsePolicy
import com.maodouchat.network.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.builtins.serializer
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal object AuthApiClient : AuthApi {
private val json get() = ApiService.json
private val JSON_MEDIA get() = ApiService.JSON_MEDIA
private fun jsonBody(value: String) = value.toRequestBody(ApiService.JSON_MEDIA)
private suspend fun <T> send(request: Request, serializer: kotlinx.serialization.KSerializer<T>): Result<T> = ApiService.send(request, serializer)
private suspend fun sendUnit(request: Request): Result<Unit> = ApiService.sendUnit(request)
private suspend fun executeForText(request: Request, errorPrefix: String): Result<String> = ApiService.executeForText(request, errorPrefix)


override suspend fun getTotpStatus(token: String): Result<String> = executeForText(
    Request.Builder()
        .url("${ApiConfig.BASE_URL}/api/auth/totp/status")
        .header("Authorization", "Bearer $token")
        .get()
        .build(),
    "totp_status"
)

override suspend fun setupTotp(token: String): Result<String> = executeForText(
    Request.Builder()
        .url("${ApiConfig.BASE_URL}/api/auth/totp/setup")
        .header("Authorization", "Bearer $token")
        .post("{}".toRequestBody("application/json".toMediaType()))
        .build(),
    "totp_setup"
)

/** 查询 2FA 是否已启用。 */

override suspend fun totpStatus(token: String): Result<Boolean> = try {
    val body = executeForText(
        Request.Builder()
            .url("${ApiConfig.BASE_URL}/api/auth/totp/status")
            .header("Authorization", "Bearer $token")
            .get()
            .build(),
        "totp_status"
    ).getOrThrow()
    Result.success(TotpResponsePolicy.parseTotpEnabled(body))
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    Result.failure(error)
}

/** 验证当前 TOTP 后重新生成恢复码（返回新恢复码）。 */

override suspend fun regenerateTotpCodes(token: String, code: String): Result<List<String>> = try {
    val body = executeForText(
        Request.Builder()
            .url("${ApiConfig.BASE_URL}/api/auth/totp/recover-codes")
            .header("Authorization", "Bearer $token")
            .post(org.json.JSONObject().put("code", code).toString().toRequestBody("application/json".toMediaType()))
            .build(),
        "totp_recover"
    ).getOrThrow()
    Result.success(TotpResponsePolicy.parseBackupCodes(body))
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    Result.failure(error)
}

override suspend fun confirmTotp(token: String, code: String): Result<List<String>> = try {
    val body = executeForText(
        Request.Builder()
            .url("${ApiConfig.BASE_URL}/api/auth/totp/confirm")
            .header("Authorization", "Bearer $token")
            .post(org.json.JSONObject().put("code", code).toString().toRequestBody("application/json".toMediaType()))
            .build(),
        "totp_confirm"
    ).getOrThrow()
    // 解析恢复码（启用成功后一次性返回）
    Result.success(TotpResponsePolicy.parseBackupCodes(body))
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    Result.failure(error)
}

override suspend fun disableTotp(token: String, code: String): Result<String> = executeForText(
    Request.Builder()
        .url("${ApiConfig.BASE_URL}/api/auth/totp/disable")
        .header("Authorization", "Bearer $token")
        .post(org.json.JSONObject().put("code", code).toString().toRequestBody("application/json".toMediaType()))
        .build(),
    "totp_disable"
)

override suspend fun login(email: String, password: String, totpCode: String): Result<AuthResponse> =
    send(Request.Builder().url("${ApiConfig.BASE_URL}/api/auth/login").post(jsonBody(json.encodeToString(LoginRequest.serializer(), LoginRequest(email, password, totpCode)))).build(), AuthResponse.serializer())

override suspend fun getOidcStatus(): Result<OidcStatusDto> =
    send(Request.Builder().url("${ApiConfig.BASE_URL}/api/auth/oidc/status").get().build(), OidcStatusDto.serializer())

override suspend fun startOidc(redirectTo: String): Result<OidcStartResponse> =
    send(
        Request.Builder()
            .url("${ApiConfig.BASE_URL}/api/auth/oidc/start")
            .post(jsonBody(json.encodeToString(OidcStartRequest.serializer(), OidcStartRequest(redirectTo))))
            .build(),
        OidcStartResponse.serializer()
    )

override suspend fun exchangeOidc(code: String): Result<AuthResponse> =
    send(
        Request.Builder()
            .url("${ApiConfig.BASE_URL}/api/auth/oidc/exchange")
            .post(jsonBody(json.encodeToString(OidcExchangeRequest.serializer(), OidcExchangeRequest(code))))
            .build(),
        AuthResponse.serializer()
    )

override suspend fun unlinkOidc(token: String, provider: String): Result<OidcUnlinkResponse> {
    val cleanProvider = provider.trim().takeIf { it.isNotEmpty() }
    return send(
        Request.Builder()
            .url("${ApiConfig.BASE_URL}/api/auth/oidc/unlink")
            .header("Authorization", "Bearer $token")
            .post(
                jsonBody(
                    json.encodeToString(
                        OidcUnlinkRequest.serializer(),
                        OidcUnlinkRequest(provider = cleanProvider),
                    )
                )
            )
            .build(),
        OidcUnlinkResponse.serializer()
    )
}

override suspend fun register(name: String, email: String, password: String): Result<AuthResponse> =
    send(Request.Builder().url("${ApiConfig.BASE_URL}/api/auth/register").post(jsonBody(json.encodeToString(RegisterRequest.serializer(), RegisterRequest(name, email, password)))).build(), AuthResponse.serializer())

override suspend fun logout(refreshToken: String, accessToken: String?, deviceId: String): Result<Unit> {
    val builder = Request.Builder()
        .url("${ApiConfig.BASE_URL}/api/auth/logout")
        .post(
            jsonBody(
                json.encodeToString(
                    RefreshTokenRequest.serializer(),
                    RefreshTokenRequest(refreshToken, deviceId = deviceId)
                )
            )
        )
    if (!accessToken.isNullOrBlank()) {
        builder.addHeader("Authorization", "Bearer $accessToken")
    }
    return sendUnit(builder.build())
}

override suspend fun logoutAll(token: String): Result<Unit> =
    sendUnit(Request.Builder().url("${ApiConfig.BASE_URL}/api/auth/logout-all").addHeader("Authorization", "Bearer $token").post(ByteArray(0).toRequestBody(null)).build())

override suspend fun sendVerificationCode(email: String, purpose: String): Result<Unit> =
    sendUnit(Request.Builder().url("${ApiConfig.BASE_URL}/api/auth/send-code").post(jsonBody(json.encodeToString(SendCodeRequest.serializer(), SendCodeRequest(email, purpose)))).build())

override suspend fun registerWithCode(name: String, email: String, password: String, code: String): Result<AuthResponse> =
    send(Request.Builder().url("${ApiConfig.BASE_URL}/api/auth/register-with-code").post(jsonBody(json.encodeToString(RegisterWithCodeRequest.serializer(), RegisterWithCodeRequest(name, email, password, code)))).build(), AuthResponse.serializer())

override suspend fun resetPassword(email: String, code: String, newPassword: String): Result<Unit> =
    sendUnit(Request.Builder().url("${ApiConfig.BASE_URL}/api/auth/reset-password").post(jsonBody(json.encodeToString(ResetPasswordRequest.serializer(), ResetPasswordRequest(email, code, newPassword)))).build())

// 好友申请

override suspend fun changePassword(token: String, oldPassword: String, newPassword: String): Result<Unit> =
    sendUnit(Request.Builder().url("${ApiConfig.BASE_URL}/api/users/change-password").addHeader("Authorization", "Bearer $token").post(jsonBody(json.encodeToString(ChangePasswordRequest.serializer(), ChangePasswordRequest(oldPassword, newPassword)))).build())

override suspend fun deleteAccount(token: String, password: String): Result<DeleteAccountResponse> =
    send(Request.Builder().url("${ApiConfig.BASE_URL}/api/users/me").addHeader("Authorization", "Bearer $token").delete(jsonBody(json.encodeToString(DeleteAccountRequest.serializer(), DeleteAccountRequest(password)))).build(), DeleteAccountResponse.serializer())
}
