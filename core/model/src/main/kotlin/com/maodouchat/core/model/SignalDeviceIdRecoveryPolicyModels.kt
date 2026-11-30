package com.maodouchat.core.model

/** The key package was accepted, but this device cannot receive fan-out until approval. */
class DevicePendingApprovalException(val deviceId: Int) :
    Exception("signal_device_pending_approval:$deviceId")

/**
 * The local device is pending and no other CONFIRMED device exists to approve it (D10).
 *
 * Reinstalling on the only device leaves the old identity private key behind, so the
 * pending device can never be approved and the old device row can never be deleted.
 * The only exit is an explicit identity reset.
 */
class DeviceResetRequiredException(val deviceId: Int) :
    Exception("signal_device_reset_required:$deviceId")

/** The server accepted the package but its authoritative device status could not be read. */
class DeviceStatusUnavailableException(cause: Throwable? = null) :
    Exception("signal_device_status_unavailable", cause)

/** Marks a failed migration so an ambiguous follow-up error cannot re-enable crypto. */
class IdentityRecoveryFailedException(cause: Throwable?) :
    Exception("signal_identity_recovery_failed", cause)
