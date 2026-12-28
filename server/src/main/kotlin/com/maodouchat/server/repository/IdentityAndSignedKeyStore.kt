package com.maodouchat.server.repository

import com.maodouchat.server.db.SignalKeys
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq

/**
 * 身份公钥仓库 (B03)。
 */
class IdentityKeyStore {
    suspend fun getIdentityKey(userId: String, deviceId: Int): String? = serverTransaction {
        getIdentityKeyInTx(userId, deviceId)
    }

    internal fun getIdentityKeyInTx(userId: String, deviceId: Int): String? =
        readSingleKeyDataInTx(userId, deviceId, KEY_TYPE_IDENTITY)

    suspend fun getDeviceId(userId: String, deviceId: Int): Int? = serverTransaction {
        getDeviceIdInTx(userId, deviceId)
    }

    internal fun getDeviceIdInTx(userId: String, deviceId: Int): Int? =
        readSingleKeyDataInTx(userId, deviceId, KEY_TYPE_DEVICE_ID)?.toIntOrNull()
}

/**
 * 签名预密钥仓库 (B03)。
 */
class SignedPreKeyStore {
    suspend fun getSignedPreKey(userId: String, deviceId: Int): KeyData? = serverTransaction {
        getSignedPreKeyInTx(userId, deviceId)
    }

    internal fun getSignedPreKeyInTx(userId: String, deviceId: Int): KeyData? {
        val row = SignalKeys.select(SignalKeys.keyId, SignalKeys.keyData).where {
            (SignalKeys.userId eq userId) and
                (SignalKeys.deviceId eq deviceId) and
                (SignalKeys.keyType eq KEY_TYPE_SIGNED_PRE_KEY)
        }.firstOrNull() ?: return null
        val keyId = row[SignalKeys.keyId] ?: return null
        return KeyData(keyId, row[SignalKeys.keyData])
    }

    suspend fun getSignedPreKeySignature(userId: String, deviceId: Int): String? = serverTransaction {
        getSignedPreKeySignatureInTx(userId, deviceId)
    }

    internal fun getSignedPreKeySignatureInTx(userId: String, deviceId: Int): String? =
        readSingleKeyDataInTx(userId, deviceId, KEY_TYPE_SIGNED_PRE_KEY_SIGNATURE)
}
