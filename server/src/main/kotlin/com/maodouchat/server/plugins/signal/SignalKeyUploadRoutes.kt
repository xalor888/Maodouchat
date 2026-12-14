package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.model.UploadKeysRequest
import com.maodouchat.server.repository.PreKeyUpload
import com.maodouchat.server.repository.SignalKeyRepository
import com.maodouchat.server.repository.UploadKeyPackageResult
import com.maodouchat.server.repository.uploadKeyPackage
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post

/** Signal 密钥包上传簇：POST /api/keys/upload。 */
internal fun Route.configureSignalKeyUploadRoutes(
    signalKeyRepository: SignalKeyRepository,
) {

    post("/api/keys/upload") {
        val userId = call.requireUserId()
        val authSessionId = call.requireAuthSessionId()
        val request = call.receiveJson<UploadKeysRequest>()
        if (request == null) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("参数无效"))
            return@post
        }
        if (!request.isValid()) {
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("密钥包无效"))
            return@post
        }

        val result = signalKeyRepository.uploadKeyPackage(
            userId = userId,
            authSessionId = authSessionId,
            deviceId = request.deviceId,
            identityKey = request.identityKey,
            registrationId = request.registrationId,
            signedPreKeyId = request.signedPreKeyId,
            signedPreKey = request.signedPreKey,
            signedPreKeySignature = request.signedPreKeySignature,
            preKeys = request.preKeys.map { PreKeyUpload(it.keyId, it.publicKey) },
            deviceName = request.deviceName,
        )
        val failure = result.toUploadFailure()
        if (failure == null) {
            call.respondOk()
        } else {
            call.respond(failure.first, failure.second)
        }
    }
}

internal fun UploadKeyPackageResult.toUploadFailure(): Pair<HttpStatusCode, ErrorResponse>? = when (this) {
    UploadKeyPackageResult.UPLOADED -> null
    UploadKeyPackageResult.SESSION_REVOKED -> HttpStatusCode.Unauthorized to
        ErrorResponse("设备会话已失效，请重新登录", code = "SESSION_REVOKED")
    is UploadKeyPackageResult.SessionSlotMismatch -> HttpStatusCode.Conflict to ErrorResponse(
        "设备会话绑定了另一个设备槽位，请按服务端绑定重试",
        code = "DEVICE_SESSION_SLOT_MISMATCH",
        boundDeviceId = boundDeviceId,
    )
    UploadKeyPackageResult.DEVICE_ID_CONFLICT -> HttpStatusCode.Conflict to
        ErrorResponse("设备编号冲突，请重新分配设备编号", code = "DEVICE_ID_CONFLICT")
    UploadKeyPackageResult.DEVICE_IDENTITY_MISMATCH -> HttpStatusCode.Conflict to
        ErrorResponse("设备身份密钥与服务器记录不一致，请重新登录", code = "DEVICE_IDENTITY_MISMATCH")
    UploadKeyPackageResult.INVALID_SIGNATURE -> HttpStatusCode.BadRequest to
        ErrorResponse("密钥包签名校验失败，请更新客户端重新生成密钥", code = "INVALID_KEY_SIGNATURE")
    UploadKeyPackageResult.INVALID_PRE_KEY -> HttpStatusCode.BadRequest to
        ErrorResponse("一次性预密钥无效", code = "INVALID_PRE_KEY")
}
