package com.maodouchat.server.repository

import com.maodouchat.server.db.SignalDevices
import com.maodouchat.server.db.SignalKeys
import com.maodouchat.server.db.serverTransaction
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and

/**
 * 设备注册与生命周期管理服务 (B03)。
 * 负责设备状态（PENDING / CONFIRMED / REVOKED）、新设备审批、名称更新与会话绑定销毁。
 * 注册 / 审批 / 查询 / 生命周期实现已按域拆到同目录簇文件（零行为改动）。
 */
class DeviceRegistry(
    internal val identityKeyProvider: (userId: String, deviceId: Int) -> String? = ::readIdentityKeyInTx
) : EncryptableDeviceDirectory {

    override suspend fun isDeviceConfirmed(userId: String, deviceId: Int): Boolean = serverTransaction {
        isDeviceConfirmedInTx(userId, deviceId)
    }

    override fun isDeviceConfirmedInTx(userId: String, deviceId: Int): Boolean =
        SignalDevices.selectAll().where {
            (SignalDevices.userId eq userId) and
                (SignalDevices.deviceId eq deviceId) and
                (SignalDevices.status eq DEVICE_STATUS_CONFIRMED)
        }.firstOrNull() != null

    override suspend fun getDeviceIds(userId: String, confirmedOnly: Boolean): List<Int> = serverTransaction {
        getDeviceIdsInTx(userId, confirmedOnly)
    }

    internal fun getDeviceIdsInTx(userId: String, confirmedOnly: Boolean = true): List<Int> {
        val keyDeviceIds = SignalKeys.select(SignalKeys.deviceId)
            .where { SignalKeys.userId eq userId }
            .withDistinct()
            .map { it[SignalKeys.deviceId] }
            .distinct()
            .sorted()
        if (!confirmedOnly) return keyDeviceIds
        val confirmed = SignalDevices.selectAll().where {
            (SignalDevices.userId eq userId) and (SignalDevices.status eq DEVICE_STATUS_CONFIRMED)
        }.map { it[SignalDevices.deviceId] }.toSet()
        return keyDeviceIds.filter { it in confirmed }
    }

    override suspend fun getConfirmedDeviceTargets(userIds: Collection<String>): Set<Pair<String, Int>> {
        val normalizedIds = userIds.filter(String::isNotBlank).distinct()
        if (normalizedIds.isEmpty()) return emptySet()
        return serverTransaction {
            getConfirmedDeviceTargetsForNormalizedIdsInTx(normalizedIds)
        }
    }

    override fun getConfirmedDeviceTargetsInTx(userIds: Collection<String>): Set<Pair<String, Int>> {
        val normalizedIds = userIds.filter(String::isNotBlank).distinct()
        if (normalizedIds.isEmpty()) return emptySet()
        return getConfirmedDeviceTargetsForNormalizedIdsInTx(normalizedIds)
    }

    private fun getConfirmedDeviceTargetsForNormalizedIdsInTx(normalizedIds: List<String>): Set<Pair<String, Int>> {
        val confirmed = SignalDevices.select(SignalDevices.userId, SignalDevices.deviceId)
            .where {
                (SignalDevices.userId inList normalizedIds) and
                    (SignalDevices.status eq DEVICE_STATUS_CONFIRMED)
            }
            .map { it[SignalDevices.userId] to it[SignalDevices.deviceId] }
            .toSet()
        val devicesWithKeys = SignalKeys.select(SignalKeys.userId, SignalKeys.deviceId, SignalKeys.keyType)
            .where { SignalKeys.userId inList normalizedIds }
            .groupBy { it[SignalKeys.userId] to it[SignalKeys.deviceId] }
            .filterValues { rows ->
                val types = rows.map { it[SignalKeys.keyType] }.toSet()
                REQUIRED_BUNDLE_KEY_TYPES.all(types::contains)
            }
            .keys
            .toSet()
        return confirmed intersect devicesWithKeys
    }
}

internal fun readIdentityKeyInTx(userId: String, deviceId: Int): String? =
    SignalKeys.select(SignalKeys.keyData).where {
        (SignalKeys.userId eq userId) and
            (SignalKeys.deviceId eq deviceId) and
            (SignalKeys.keyType eq "identity_key")
    }.firstOrNull()?.get(SignalKeys.keyData)

// 确认设备可被加密投递的前提：四个密钥槽位齐全。
internal val REQUIRED_BUNDLE_KEY_TYPES = setOf(
    "identity_key",
    "registration_id",
    "signed_pre_key",
    "signed_pre_key_signature"
)
