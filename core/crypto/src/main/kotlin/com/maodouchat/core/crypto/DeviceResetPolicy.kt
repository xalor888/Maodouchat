package com.maodouchat.core.crypto

import com.maodouchat.core.model.DevicePendingApprovalException
import com.maodouchat.core.model.DeviceResetRequiredException

/**
 * D10：判断「本机 PENDING 且没有任何其它 CONFIRMED 设备」——此时用户无法自助批准，
 * 只能显式重置身份，否则永久死锁。
 *
 * 只看服务端设备列表，不做 IO；与 [SignalDeviceIdRecoveryPolicy] 的状态判定同源。
 */
object DeviceResetPolicy {

    /**
     * @param devices 服务端返回的设备列表（含本机 PENDING 行）。
     * @param localDeviceId 本机设备号。
     * @return true 表示死锁：本机是唯一可能可用的设备，但它自己没被确认，也没有别的
     *   已确认设备能批准它。
     */
    fun requiresReset(
        devices: List<DeviceInfoResponse>,
        localDeviceId: Int,
    ): Boolean {
        val local = devices.firstOrNull { it.deviceId == localDeviceId } ?: return false
        if (!SignalDeviceIdRecoveryPolicy.isPendingDeviceStatus(local.status)) return false
        return devices.none { device ->
            device.deviceId != localDeviceId &&
                SignalDeviceIdRecoveryPolicy.isConfirmedDeviceStatus(device.status)
        }
    }

    /**
     * 把「本机 PENDING」翻译成调用方要抛的异常：死锁时是 [DeviceResetRequiredException]，
     * 否则仍是可等待批准的 [DevicePendingApprovalException]。
     */
    fun pendingDeviceFailure(
        devices: List<DeviceInfoResponse>,
        localDeviceId: Int,
    ): Throwable = if (requiresReset(devices, localDeviceId)) {
        DeviceResetRequiredException(localDeviceId)
    } else {
        DevicePendingApprovalException(localDeviceId)
    }
}
