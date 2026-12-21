package com.maodouchat.domain.messaging

import com.maodouchat.core.model.DeviceSafetyState
import com.maodouchat.core.model.IdentityTrustState

object IdentitySafetyPolicy {

    // 最坏者胜：CHANGED > UNKNOWN > TRUSTED > VERIFIED；
    // 空列表 = 还没建立安全会话（NOT_ESTABLISHED），不能当成「有设备但没核对」（UNKNOWN）。
    fun aggregateTrust(
        states: List<DeviceSafetyState>
    ): IdentityTrustState {
        if (states.isEmpty()) return IdentityTrustState.NOT_ESTABLISHED
        if (states.any { it.trustState == IdentityTrustState.CHANGED }) {
            return IdentityTrustState.CHANGED
        }
        if (states.any { it.trustState == IdentityTrustState.UNKNOWN }) {
            return IdentityTrustState.UNKNOWN
        }
        if (states.all { it.trustState == IdentityTrustState.VERIFIED }) {
            return IdentityTrustState.VERIFIED
        }
        return IdentityTrustState.TRUSTED
    }

    fun primaryDevice(
        states: List<DeviceSafetyState>
    ): DeviceSafetyState? =
        states.firstOrNull { it.deviceId == 1 } ?: states.firstOrNull()

    fun canVerifyAny(states: List<DeviceSafetyState>): Boolean =
        states.any { state ->
            !state.safetyCode.isNullOrBlank() &&
                state.trustState != IdentityTrustState.VERIFIED
        }

    fun isStickyWarning(trust: IdentityTrustState): Boolean =
        SafetyCodePolicy.isStickyIdentityWarning(trust)

    fun warningKind(trust: IdentityTrustState): WarningKind = when (trust) {
        IdentityTrustState.CHANGED -> WarningKind.CHANGED
        IdentityTrustState.UNKNOWN -> WarningKind.UNKNOWN
        IdentityTrustState.TRUSTED -> WarningKind.TRUSTED
        IdentityTrustState.VERIFIED -> WarningKind.NONE
        IdentityTrustState.NOT_ESTABLISHED -> WarningKind.NONE
    }

}
