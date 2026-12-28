package com.maodouchat.server.repository

import com.maodouchat.server.db.SignalKeys
import com.maodouchat.server.db.Users
import java.util.UUID
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq

internal const val KEY_TYPE_IDENTITY = "identity_key"
internal const val KEY_TYPE_REGISTRATION_ID = "registration_id"
internal const val KEY_TYPE_DEVICE_ID = "device_id"
internal const val KEY_TYPE_SIGNED_PRE_KEY = "signed_pre_key"
internal const val KEY_TYPE_SIGNED_PRE_KEY_SIGNATURE = "signed_pre_key_signature"

/** Must run inside an open transaction. */
internal fun readSingleKeyDataInTx(
    userId: String,
    deviceId: Int,
    keyType: String,
    forUpdate: Boolean = false,
): String? {
    val query = SignalKeys.select(SignalKeys.keyData).where {
        (SignalKeys.userId eq userId) and
            (SignalKeys.deviceId eq deviceId) and
            (SignalKeys.keyType eq keyType)
    }
    val effectiveQuery = if (forUpdate) query.forUpdate() else query
    return effectiveQuery.firstOrNull()?.get(SignalKeys.keyData)
}

/** Must run inside an open transaction that already holds a user-scoped lock. */
internal fun upsertSingleKeyInTx(userId: String, deviceId: Int, type: String, data: String) {
    SignalKeys.deleteWhere {
        (SignalKeys.userId eq userId) and
            (SignalKeys.deviceId eq deviceId) and
            (SignalKeys.keyType eq type)
    }
    SignalKeys.insert {
        it[SignalKeys.id] = "sk_${UUID.randomUUID()}"
        it[SignalKeys.userId] = userId
        it[SignalKeys.deviceId] = deviceId
        it[keyType] = type
        it[keyData] = data
        it[createdAt] = System.currentTimeMillis()
    }
}


/** Must run inside an open transaction. */
internal fun lockUserRow(userId: String): Boolean =
    Users.selectAll()
        .where { Users.id eq userId }
        .forUpdate()
        .firstOrNull() != null
