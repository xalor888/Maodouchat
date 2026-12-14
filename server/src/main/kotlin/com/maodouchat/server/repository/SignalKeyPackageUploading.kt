package com.maodouchat.server.repository

// 密钥包上传簇：上传 key package 并入库（原 SignalKeyPackageUpload 扩展按域拆出，零行为改动）。

import com.maodouchat.server.db.AuthSessions
import com.maodouchat.server.db.SignalKeys
import com.maodouchat.server.service.IdentitySecurityEventPolicy
import com.maodouchat.server.service.IdentitySecurityEventRecorder
import java.util.UUID
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.neq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update

fun SignalKeyRepository.uploadKeyPackage(
    userId: String,
    authSessionId: String,
    deviceId: Int,
    identityKey: String,
    registrationId: Int,
    signedPreKeyId: Int,
    signedPreKey: String,
    signedPreKeySignature: String,
    preKeys: List<PreKeyUpload>,
    deviceName: String? = null,
): UploadKeyPackageResult {
    // 9.298：上传前验签——signedPreKey 签名必须用 identityKey 验证通过。
    // 实测事故：旧版客户端 identity 重生后残留旧 SPK 上传，坏 bundle 入库后所有
    // 与该用户建会话的对端永远报「密钥包无效」（发图/发消息全挂）。入库前拦住
    if (!verifyKeyPackageSignature(identityKey, signedPreKey, signedPreKeySignature)) {
        return UploadKeyPackageResult.INVALID_SIGNATURE
    }
    // Validate every one-time public key before opening the write transaction.  The route
    // performs shape checks as well, but repository callers (jobs/tests) must get the same
    // deterministic result and, importantly, must not leave a partially published bundle.
    if (!preKeys.all(::isValidPreKeyUpload) || hasConflictingPreKeyIds(preKeys)) {
        return UploadKeyPackageResult.INVALID_PRE_KEY
    }
    return transaction {
        com.maodouchat.server.db.Users.selectAll()
            .where { com.maodouchat.server.db.Users.id eq userId }
            .forUpdate()
            .firstOrNull()
            ?: return@transaction UploadKeyPackageResult.SESSION_REVOKED

        val authSession = AuthSessions.selectAll().where {
            (AuthSessions.id eq authSessionId) and
                (AuthSessions.userId eq userId)
        }.forUpdate().firstOrNull()
            ?: return@transaction UploadKeyPackageResult.SESSION_REVOKED
        if (authSession[AuthSessions.revokedAt] != null) {
            return@transaction UploadKeyPackageResult.SESSION_REVOKED
        }
        val boundDeviceId = authSession[AuthSessions.signalDeviceId]
        if (boundDeviceId != null && boundDeviceId != deviceId) {
            val boundIdentity = SignalKeys.selectAll().where {
                (SignalKeys.userId eq userId) and
                    (SignalKeys.deviceId eq boundDeviceId) and
                    (SignalKeys.keyType eq "identity_key")
            }.firstOrNull()?.get(SignalKeys.keyData)
            if (boundIdentity != null && boundIdentity != identityKey) {
                recordIdentityMismatchAndEscalateSessionInTx(
                    userId = userId,
                    deviceId = boundDeviceId,
                    authSessionId = authSessionId,
                )
                return@transaction UploadKeyPackageResult.DEVICE_IDENTITY_MISMATCH
            }
            // 返回真实绑定槽位，客户端据此纠正 localDeviceId 后原槽重试；
            // 不在这里改绑到调用方随机带来的槽位（会留下重复/PENDING 设备）。
            return@transaction UploadKeyPackageResult.SessionSlotMismatch(boundDeviceId)
        }
        val existingIdentity = SignalKeys.selectAll().where {
            (SignalKeys.userId eq userId) and
                (SignalKeys.deviceId eq deviceId) and
                (SignalKeys.keyType eq "identity_key")
        }.forUpdate().firstOrNull()?.get(SignalKeys.keyData)
        // 同槽位上服务端已有的 identity 与本次上传不同 = 身份不一致。
        //
        // 服务端已有的 identity **绝不覆盖**（这条安全保证与吊销与否无关），但也不再
        // 「一次就吊销会话」：吊销会堵死客户端的自愈路径（换槽重传用的还是那枚已吊销的
        // session），一次不一致会被放大成「整台设备登出 + 后续全部 401」的 401 风暴。
        // 现在统一处理：审计 + 连续计数（连续 N 次才吊销），并回
        // **DEVICE_IDENTITY_MISMATCH**。已确认会话的槽位绑定保持不动；否则一次后台补 key
        // 的冲突会把正常设备改绑到新 PENDING 槽，后续全部 v2 请求被 DEVICE_NOT_READY 挡住。
        if (existingIdentity != null && existingIdentity != identityKey) {
            recordIdentityMismatchAndEscalateSessionInTx(
                userId = userId,
                deviceId = deviceId,
                authSessionId = authSessionId,
            )
            return@transaction UploadKeyPackageResult.DEVICE_IDENTITY_MISMATCH
        }
        if (boundDeviceId == null) {
            val occupiedByAnotherSession = AuthSessions.selectAll().where {
                (AuthSessions.userId eq userId) and
                    (AuthSessions.signalDeviceId eq deviceId) and
                    (AuthSessions.id neq authSessionId) and
                    AuthSessions.revokedAt.isNull()
            }.forUpdate().firstOrNull() != null
            if (occupiedByAnotherSession) {
                return@transaction UploadKeyPackageResult.DEVICE_ID_CONFLICT
            }
        }
        if (boundDeviceId == null) {
            AuthSessions.update({ AuthSessions.id eq authSessionId }) {
                it[signalDeviceId] = deviceId
                it[updatedAt] = System.currentTimeMillis()
            }
        }

        val identityFirstPublish = existingIdentity == null
        upsertSingleKeyInTx(userId, deviceId, "identity_key", identityKey)
        if (identityFirstPublish) {
            IdentitySecurityEventRecorder.recordInTx(
                userId = userId,
                action = IdentitySecurityEventPolicy.ACTION_PUBLISHED,
                detail = IdentitySecurityEventPolicy.publishedDetail(deviceId),
            )
        }
        upsertSingleKeyInTx(userId, deviceId, "registration_id", registrationId.toString())
        upsertSingleKeyInTx(userId, deviceId, "device_id", deviceId.toString())

        SignalKeys.deleteWhere {
            (SignalKeys.userId eq userId) and
                (SignalKeys.deviceId eq deviceId) and
                (SignalKeys.keyType eq "signed_pre_key")
        }
        SignalKeys.insert {
            it[SignalKeys.id] = "sk_${UUID.randomUUID()}"
            it[SignalKeys.userId] = userId
            it[SignalKeys.deviceId] = deviceId
            it[keyType] = "signed_pre_key"
            it[keyData] = signedPreKey
            it[SignalKeys.keyId] = signedPreKeyId
            it[createdAt] = System.currentTimeMillis()
        }
        upsertSingleKeyInTx(userId, deviceId, "signed_pre_key_signature", signedPreKeySignature)

        preKeys.forEach { preKeyStore.uploadPreKeyInTx(userId, deviceId, it) }

        touchDeviceInTx(userId, deviceId, deviceName)
        resetIdentityMismatchCountInTx(authSessionId)
        UploadKeyPackageResult.UPLOADED
    }
}
