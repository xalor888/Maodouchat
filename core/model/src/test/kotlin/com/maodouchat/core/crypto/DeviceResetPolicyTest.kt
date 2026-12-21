package com.maodouchat.core.crypto

import com.maodouchat.core.model.DevicePendingApprovalException
import com.maodouchat.core.model.DeviceResetRequiredException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceResetPolicyTest {

    private fun device(deviceId: Int, status: String) = DeviceInfoResponse(
        userId = "u1",
        deviceId = deviceId,
        identityKey = "identity-$deviceId",
        status = status,
    )

    @Test
    fun `only local pending device with no confirmed peer requires reset`() {
        val devices = listOf(device(2, "PENDING"))
        assertTrue(DeviceResetPolicy.requiresReset(devices, localDeviceId = 2))
        assertTrue(
            DeviceResetPolicy.pendingDeviceFailure(devices, localDeviceId = 2)
                is DeviceResetRequiredException
        )
    }

    @Test
    fun `stale pending ghost does not block reset`() {
        val devices = listOf(
            device(1, "PENDING"),
            device(2, "PENDING"),
        )
        assertTrue(DeviceResetPolicy.requiresReset(devices, localDeviceId = 2))
    }

    @Test
    fun `a confirmed peer keeps the normal approval path`() {
        val devices = listOf(
            device(1, "CONFIRMED"),
            device(2, "PENDING"),
        )
        assertFalse(DeviceResetPolicy.requiresReset(devices, localDeviceId = 2))
        val failure = DeviceResetPolicy.pendingDeviceFailure(devices, localDeviceId = 2)
        assertTrue(failure is DevicePendingApprovalException)
        assertEquals(2, (failure as DevicePendingApprovalException).deviceId)
    }

    @Test
    fun `local confirmed device never asks for reset`() {
        val devices = listOf(device(2, "CONFIRMED"))
        assertFalse(DeviceResetPolicy.requiresReset(devices, localDeviceId = 2))
    }

    @Test
    fun `missing local row is not a reset signal`() {
        val devices = listOf(device(1, "PENDING"))
        assertFalse(DeviceResetPolicy.requiresReset(devices, localDeviceId = 9))
        assertTrue(
            DeviceResetPolicy.pendingDeviceFailure(devices, localDeviceId = 9)
                is DevicePendingApprovalException
        )
    }

    @Test
    fun `unknown status peer does not count as approver`() {
        val devices = listOf(
            device(1, "UNKNOWN"),
            device(2, "pending"),
        )
        assertTrue(DeviceResetPolicy.requiresReset(devices, localDeviceId = 2))
    }
}
