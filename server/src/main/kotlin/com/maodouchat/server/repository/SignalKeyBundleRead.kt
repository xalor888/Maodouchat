package com.maodouchat.server.repository

import com.maodouchat.server.db.SignalDevices
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll

suspend fun SignalKeyRepository.getBundle(
    userId: String,
    deviceId: Int,
    consumeOneTimePreKey: Boolean = true,
    includeOneTimePreKey: Boolean = true,
): DeviceBundle? {
    // 整个 bundle 获取放在单一事务中，避免多次独立事务之间设备密钥被并发更新导致数据不一致。
    // 用户行锁与上传/删设备共用，保证 bundle 来自同一版本，且只向已确认设备发放。
    return serverTransaction {
        lockUserRow(userId)
        val confirmed = SignalDevices.selectAll().where {
            (SignalDevices.userId eq userId) and
                (SignalDevices.deviceId eq deviceId) and
                (SignalDevices.status eq DEVICE_STATUS_CONFIRMED)
        }.forUpdate().firstOrNull() != null
        if (!confirmed) return@serverTransaction null

        val identityKey = identityKeyStore.getIdentityKeyInTx(userId, deviceId) ?: return@serverTransaction null
        val registrationId = readSingleKeyDataInTx(userId, deviceId, KEY_TYPE_REGISTRATION_ID)?.toIntOrNull()
            ?: return@serverTransaction null
        val actualDeviceId = identityKeyStore.getDeviceIdInTx(userId, deviceId) ?: deviceId
        val signedPreKey = signedPreKeyStore.getSignedPreKeyInTx(userId, deviceId) ?: return@serverTransaction null
        val signedPreKeySignature = signedPreKeyStore.getSignedPreKeySignatureInTx(userId, deviceId)
            ?: return@serverTransaction null
        val preKey = when {
            !includeOneTimePreKey -> null
            consumeOneTimePreKey -> preKeyStore.consumePreKeyInTx(userId, deviceId)
            else -> preKeyStore.peekPreKeyInTx(userId, deviceId)
        }
        DeviceBundle(
            userId = userId,
            registrationId = registrationId,
            deviceId = actualDeviceId,
            identityKey = identityKey,
            signedPreKeyId = signedPreKey.keyId,
            signedPreKey = signedPreKey.publicKeyBase64,
            signedPreKeySignature = signedPreKeySignature,
            preKeyId = preKey?.keyId,
            preKey = preKey?.publicKeyBase64
        )
    }
}
