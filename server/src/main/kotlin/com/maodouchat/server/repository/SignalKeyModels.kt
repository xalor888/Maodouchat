package com.maodouchat.server.repository

// 自 SignalKeyRepository 抽出的领域模型（B03：拆 DeviceRegistry/Store 前的模型分离）。

/** 设备状态常量（自 SignalKeyRepository companion 抽出）。 */
internal const val DEVICE_STATUS_CONFIRMED = "CONFIRMED"
internal const val DEVICE_STATUS_PENDING = "PENDING"

enum class DeleteDeviceResult { DELETED, NOT_FOUND, LAST_CONFIRMED }

data class DeleteDeviceOutcome(
    val result: DeleteDeviceResult,
    val revokedSessionIds: Set<String> = emptySet()
)

data class PreKeyUpload(val keyId: Int, val publicKeyBase64: String)
data class KeyData(val keyId: Int, val publicKeyBase64: String)

data class DeviceInfo(
    val userId: String,
    val deviceId: Int,
    val deviceName: String,
    val identityKey: String,
    val lastSeenAt: Long? = null,
    val isCurrent: Boolean = false,
    val status: String = DEVICE_STATUS_CONFIRMED,
    val confirmedAt: Long? = null,
    val confirmedByDeviceId: Int? = null
)

data class DeviceBundle(
    val userId: String,
    val registrationId: Int,
    val deviceId: Int,
    val identityKey: String,
    val signedPreKeyId: Int,
    val signedPreKey: String,
    val signedPreKeySignature: String,
    val preKeyId: Int?,
    val preKey: String?
)

enum class ConfirmDeviceResult {
    CONFIRMED,
    ALREADY_CONFIRMED,
    NOT_FOUND,
    APPROVER_NOT_TRUSTED,
    INVALID_PROOF,
    INVALID
}

/**
 * Full key package in one transaction so SPK + signature never diverge mid-upload.
 *
 * Session outcomes are deliberately distinct:
 * - [SESSION_REVOKED]: the auth session is missing or revoked; the client must re-authenticate.
 * - [SessionSlotMismatch]: the session is bound to another slot. The result carries that slot
 *   so the client can reconcile its persisted device id instead of allocating a random slot.
 * - [DEVICE_IDENTITY_MISMATCH]: the bound slot already belongs to another identity. The
 *   existing audit/revocation threshold decides whether the session survives.
 */
sealed interface UploadKeyPackageResult {
    data object UPLOADED : UploadKeyPackageResult
    data object SESSION_REVOKED : UploadKeyPackageResult
    data class SessionSlotMismatch(val boundDeviceId: Int) : UploadKeyPackageResult
    data object DEVICE_ID_CONFLICT : UploadKeyPackageResult
    data object DEVICE_IDENTITY_MISMATCH : UploadKeyPackageResult
    data object INVALID_SIGNATURE : UploadKeyPackageResult
    data object INVALID_PRE_KEY : UploadKeyPackageResult
}
