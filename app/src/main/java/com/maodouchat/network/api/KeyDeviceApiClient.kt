package com.maodouchat.network.api

import com.maodouchat.core.model.ConfirmDeviceRequest
import com.maodouchat.core.model.DeviceInfoDto
import com.maodouchat.core.model.DevicePreKeyBundleDto
import com.maodouchat.core.model.PreKeyBundleDto
import com.maodouchat.core.model.ResetDeviceIdentityRequest
import com.maodouchat.core.model.UpdateDeviceNameRequest
import com.maodouchat.core.model.UploadKeysRequest
import com.maodouchat.core.network.KeyDeviceApi
import com.maodouchat.network.*
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal object KeyDeviceApiClient : KeyDeviceApi {
private val json get() = ApiService.json
private val JSON_MEDIA get() = ApiService.JSON_MEDIA
private fun jsonBody(value: String) = value.toRequestBody(ApiService.JSON_MEDIA)
private suspend fun <T> send(request: Request, serializer: kotlinx.serialization.KSerializer<T>): Result<T> = ApiService.send(request, serializer)
private suspend fun sendUnit(request: Request): Result<Unit> = ApiService.sendUnit(request)
private suspend fun executeForText(request: Request, errorPrefix: String): Result<String> = ApiService.executeForText(request, errorPrefix)


override suspend fun getSealedSenderCertificate(token: String, deviceId: Int): Result<String> = executeForText(
    Request.Builder()
        .url("${ApiConfig.BASE_URL}/api/e2ee/sealed-sender/certificate?deviceId=$deviceId")
        .header("Authorization", "Bearer $token")
        .get()
        .build(),
    "sealed_sender_cert"
)

override suspend fun getDevices(token: String, userId: String, currentDeviceId: Int?): Result<List<DeviceInfoDto>> {
    val suffix = currentDeviceId?.let { "?currentDeviceId=$it" }.orEmpty()
    return send(
        Request.Builder().url("${ApiConfig.BASE_URL}/api/keys/$userId/devices$suffix").addHeader("Authorization", "Bearer $token").get().build(),
        ListSerializer(DeviceInfoDto.serializer())
    )
}

/** Signal 密钥包上传：走 executeWithRefresh，冷启动 JWT 过期时先 refresh */

override suspend fun uploadKeys(token: String, request: UploadKeysRequest): Result<Unit> =
    sendUnit(
        Request.Builder()
            .url("${ApiConfig.BASE_URL}/api/keys/upload")
            .addHeader("Authorization", "Bearer $token")
            .post(jsonBody(json.encodeToString(UploadKeysRequest.serializer(), request)))
            .build()
    )

override suspend fun getPreKeyBundle(token: String, userId: String): Result<PreKeyBundleDto> =
    send(
        Request.Builder()
            .url("${ApiConfig.BASE_URL}/api/keys/$userId/prekey-bundle")
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build(),
        PreKeyBundleDto.serializer()
    )

override suspend fun getDevicePreKeyBundle(token: String, userId: String, deviceId: Int): Result<DevicePreKeyBundleDto> =
    send(
        Request.Builder()
            .url("${ApiConfig.BASE_URL}/api/keys/$userId/devices/$deviceId/prekey-bundle")
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build(),
        DevicePreKeyBundleDto.serializer()
    )

override suspend fun getDevicePreKeyBundles(token: String, userId: String): Result<List<DevicePreKeyBundleDto>> =
    send(
        Request.Builder()
            .url("${ApiConfig.BASE_URL}/api/keys/$userId/prekey-bundles")
            .addHeader("Authorization", "Bearer $token")
            .get()
            .build(),
        ListSerializer(DevicePreKeyBundleDto.serializer())
    )

override suspend fun removeMyDevice(token: String, deviceId: Int): Result<Unit> =
    sendUnit(Request.Builder().url("${ApiConfig.BASE_URL}/api/keys/devices/$deviceId").addHeader("Authorization", "Bearer $token").delete().build())

override suspend fun renameMyDevice(token: String, deviceId: Int, deviceName: String): Result<Unit> =
    sendUnit(Request.Builder().url("${ApiConfig.BASE_URL}/api/keys/devices/$deviceId/name").addHeader("Authorization", "Bearer $token").put(jsonBody(json.encodeToString(UpdateDeviceNameRequest.serializer(), UpdateDeviceNameRequest(deviceName)))).build())

override suspend fun confirmMyDevice(token: String, deviceId: Int, approverDeviceId: Int, signature: String): Result<Unit> =
    sendUnit(Request.Builder().url("${ApiConfig.BASE_URL}/api/keys/devices/$deviceId/confirm").addHeader("Authorization", "Bearer $token").post(jsonBody(json.encodeToString(ConfirmDeviceRequest.serializer(), ConfirmDeviceRequest(approverDeviceId, signature)))).build())

/** D10：身份重置。凭证错误由服务端回 403（不是 401），避免被当成会话过期清本地库。 */
override suspend fun resetDeviceIdentity(token: String, password: String): Result<Unit> =
    sendUnit(
        Request.Builder()
            .url("${ApiConfig.BASE_URL}/api/keys/devices/reset")
            .addHeader("Authorization", "Bearer $token")
            .post(jsonBody(json.encodeToString(ResetDeviceIdentityRequest.serializer(), ResetDeviceIdentityRequest(password = password))))
            .build()
    )
}
