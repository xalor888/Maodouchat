package com.maodouchat.domain.messaging

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test
import com.maodouchat.core.model.DeviceSafetyState
import com.maodouchat.core.model.IdentityTrustState

class IdentitySafetyPolicyTest {

    private fun device(
        id: Int,
        trust: IdentityTrustState,
        code: String? = "01234 05678 90123",
        current: Boolean = false
    ) = DeviceSafetyState(
        deviceId = id,
        identityKey = "key-$id",
        identityFingerprint = "fp-$id",
        trustState = trust,
        safetyCode = code,
        isCurrent = current
    )

    @Test
    fun `empty is not established`() {
        assertEquals(
            IdentityTrustState.NOT_ESTABLISHED,
            IdentitySafetyPolicy.aggregateTrust(emptyList())
        )
        // 「还没建立会话」不该弹红条：warningKind 必须是 NONE，且不是 sticky。
        assertEquals(WarningKind.NONE, IdentitySafetyPolicy.warningKind(IdentityTrustState.NOT_ESTABLISHED))
        assertFalse(IdentitySafetyPolicy.isStickyWarning(IdentityTrustState.NOT_ESTABLISHED))
        assertNull(IdentitySafetyPolicy.primaryDevice(emptyList()))
        assertFalse(IdentitySafetyPolicy.canVerifyAny(emptyList()))
    }

    @Test
    fun `changed wins over verified`() {
        val states = listOf(
            device(1, IdentityTrustState.VERIFIED),
            device(2, IdentityTrustState.CHANGED)
        )
        assertEquals(
            IdentityTrustState.CHANGED,
            IdentitySafetyPolicy.aggregateTrust(states)
        )
        assertTrue(IdentitySafetyPolicy.isStickyWarning(IdentitySafetyPolicy.aggregateTrust(states)))
        assertEquals(WarningKind.CHANGED, IdentitySafetyPolicy.warningKind(IdentityTrustState.CHANGED))
    }

    @Test
    fun `all verified aggregates verified`() {
        val states = listOf(
            device(1, IdentityTrustState.VERIFIED),
            device(2, IdentityTrustState.VERIFIED)
        )
        assertEquals(
            IdentityTrustState.VERIFIED,
            IdentitySafetyPolicy.aggregateTrust(states)
        )
        assertFalse(IdentitySafetyPolicy.canVerifyAny(states))
        assertEquals(WarningKind.NONE, IdentitySafetyPolicy.warningKind(IdentityTrustState.VERIFIED))
    }

    @Test
    fun `mixed trusted and verified is trusted`() {
        val states = listOf(
            device(1, IdentityTrustState.VERIFIED),
            device(2, IdentityTrustState.TRUSTED)
        )
        assertEquals(
            IdentityTrustState.TRUSTED,
            IdentitySafetyPolicy.aggregateTrust(states)
        )
        assertTrue(IdentitySafetyPolicy.canVerifyAny(states))
    }

    @Test
    fun `primary prefers device one`() {
        val states = listOf(
            device(3, IdentityTrustState.TRUSTED),
            device(1, IdentityTrustState.VERIFIED, current = true)
        )
        assertEquals(1, IdentitySafetyPolicy.primaryDevice(states)?.deviceId)
    }

    @Test
    fun `missing safety code cannot verify`() {
        val states = listOf(device(1, IdentityTrustState.TRUSTED, code = null))
        assertFalse(IdentitySafetyPolicy.canVerifyAny(states))
    }

    @Test
    fun `unknown poisons trusted aggregation`() {
        val states = listOf(
            device(1, IdentityTrustState.TRUSTED),
            device(2, IdentityTrustState.UNKNOWN)
        )
        assertEquals(
            IdentityTrustState.UNKNOWN,
            IdentitySafetyPolicy.aggregateTrust(states)
        )
        assertEquals(
            WarningKind.UNKNOWN,
            IdentitySafetyPolicy.warningKind(IdentityTrustState.UNKNOWN)
        )
        assertFalse(IdentitySafetyPolicy.isStickyWarning(IdentityTrustState.UNKNOWN))
    }

    @Test
    fun `changed beats unknown in worst wins`() {
        val states = listOf(
            device(1, IdentityTrustState.UNKNOWN),
            device(2, IdentityTrustState.CHANGED)
        )
        assertEquals(
            IdentityTrustState.CHANGED,
            IdentitySafetyPolicy.aggregateTrust(states)
        )
        assertTrue(IdentitySafetyPolicy.isStickyWarning(IdentityTrustState.CHANGED))
    }

    @Test
    fun `primary falls back to first listed device`() {
        val states = listOf(
            device(2, IdentityTrustState.TRUSTED),
            device(3, IdentityTrustState.VERIFIED)
        )
        assertEquals(2, IdentitySafetyPolicy.primaryDevice(states)?.deviceId)
    }

    @Test
    fun `blank safety code cannot verify`() {
        assertFalse(
            IdentitySafetyPolicy.canVerifyAny(
                listOf(device(1, IdentityTrustState.TRUSTED, code = ""))
            )
        )
        assertFalse(
            IdentitySafetyPolicy.canVerifyAny(
                listOf(device(1, IdentityTrustState.TRUSTED, code = "   "))
            )
        )
        assertTrue(
            IdentitySafetyPolicy.canVerifyAny(
                listOf(device(1, IdentityTrustState.TRUSTED))
            )
        )
    }

    @Test
    fun `verified needs no warning`() {
        assertFalse(IdentitySafetyPolicy.isStickyWarning(IdentityTrustState.VERIFIED))
        assertFalse(IdentitySafetyPolicy.isStickyWarning(IdentityTrustState.TRUSTED))
        assertEquals(
            WarningKind.TRUSTED,
            IdentitySafetyPolicy.warningKind(IdentityTrustState.TRUSTED)
        )
    }

    @Test
    fun `all trusted aggregates trusted`() {
        val states = listOf(
            device(1, IdentityTrustState.TRUSTED),
            device(2, IdentityTrustState.TRUSTED)
        )
        assertEquals(
            IdentityTrustState.TRUSTED,
            IdentitySafetyPolicy.aggregateTrust(states)
        )
        assertTrue(IdentitySafetyPolicy.canVerifyAny(states))
        assertEquals(
            WarningKind.TRUSTED,
            IdentitySafetyPolicy.warningKind(IdentitySafetyPolicy.aggregateTrust(states))
        )
    }

    @Test
    fun `single changed aggregates changed`() {
        val states = listOf(device(1, IdentityTrustState.CHANGED))
        assertEquals(
            IdentityTrustState.CHANGED,
            IdentitySafetyPolicy.aggregateTrust(states)
        )
        assertTrue(IdentitySafetyPolicy.isStickyWarning(IdentitySafetyPolicy.aggregateTrust(states)))
    }

    @Test
    fun `verified device with safety code is not verifiable`() {
        assertFalse(
            IdentitySafetyPolicy.canVerifyAny(
                listOf(device(1, IdentityTrustState.VERIFIED))
            )
        )
    }

    @Test
    fun `primary ignores isCurrent flag`() {
        val states = listOf(
            device(2, IdentityTrustState.TRUSTED, current = true),
            device(1, IdentityTrustState.TRUSTED)
        )
        assertEquals(1, IdentitySafetyPolicy.primaryDevice(states)?.deviceId)
    }

    @Test
    fun `changed still wins over trusted and unknown together`() {
        val states = listOf(
            device(1, IdentityTrustState.TRUSTED),
            device(2, IdentityTrustState.UNKNOWN),
            device(3, IdentityTrustState.CHANGED)
        )
        assertEquals(
            IdentityTrustState.CHANGED,
            IdentitySafetyPolicy.aggregateTrust(states)
        )
        assertEquals(
            WarningKind.CHANGED,
            IdentitySafetyPolicy.warningKind(IdentitySafetyPolicy.aggregateTrust(states))
        )
    }

    @Test
    fun `single unknown aggregates unknown but stays verifiable`() {
        val states = listOf(device(1, IdentityTrustState.UNKNOWN))
        assertEquals(
            IdentityTrustState.UNKNOWN,
            IdentitySafetyPolicy.aggregateTrust(states)
        )
        assertEquals(
            WarningKind.UNKNOWN,
            IdentitySafetyPolicy.warningKind(IdentitySafetyPolicy.aggregateTrust(states))
        )
        assertTrue(IdentitySafetyPolicy.canVerifyAny(states))
        assertFalse(IdentitySafetyPolicy.isStickyWarning(IdentityTrustState.UNKNOWN))
    }

    @Test
    fun `single trusted and single verified aggregate to themselves`() {
        assertEquals(
            IdentityTrustState.TRUSTED,
            IdentitySafetyPolicy.aggregateTrust(listOf(device(1, IdentityTrustState.TRUSTED)))
        )
        assertEquals(
            IdentityTrustState.VERIFIED,
            IdentitySafetyPolicy.aggregateTrust(listOf(device(1, IdentityTrustState.VERIFIED)))
        )
    }

    @Test
    fun `primary device one wins regardless of trust state`() {
        val states = listOf(
            device(5, IdentityTrustState.CHANGED),
            device(1, IdentityTrustState.VERIFIED, current = true)
        )
        assertEquals(1, IdentitySafetyPolicy.primaryDevice(states)?.deviceId)
    }

    @Test
    fun `unverifiable when every device lacks a usable code`() {
        assertFalse(
            IdentitySafetyPolicy.canVerifyAny(
                listOf(device(1, IdentityTrustState.UNKNOWN, code = null))
            )
        )
        assertFalse(
            IdentitySafetyPolicy.canVerifyAny(
                listOf(device(1, IdentityTrustState.CHANGED, code = "   "))
            )
        )
    }

    @Test
    fun `verified plus unknown poisons to unknown`() {
        val states = listOf(
            device(1, IdentityTrustState.VERIFIED),
            device(2, IdentityTrustState.UNKNOWN)
        )
        assertEquals(
            IdentityTrustState.UNKNOWN,
            IdentitySafetyPolicy.aggregateTrust(states)
        )
        assertEquals(
            WarningKind.UNKNOWN,
            IdentitySafetyPolicy.warningKind(IdentitySafetyPolicy.aggregateTrust(states))
        )
        assertTrue(IdentitySafetyPolicy.canVerifyAny(states))
    }

    @Test
    fun `changed device with safety code remains verifiable`() {
        assertTrue(
            IdentitySafetyPolicy.canVerifyAny(
                listOf(device(1, IdentityTrustState.CHANGED))
            )
        )
        assertFalse(
            IdentitySafetyPolicy.canVerifyAny(
                listOf(device(1, IdentityTrustState.CHANGED, code = null))
            )
        )
    }

    @Test
    fun `primary prefers device one even when changed`() {
        val states = listOf(
            device(5, IdentityTrustState.VERIFIED),
            device(1, IdentityTrustState.CHANGED)
        )
        assertEquals(1, IdentitySafetyPolicy.primaryDevice(states)?.deviceId)
    }

    @Test
    fun `warning kinds map every trust state`() {
        assertEquals(WarningKind.NONE, IdentitySafetyPolicy.warningKind(IdentityTrustState.VERIFIED))
        assertEquals(WarningKind.TRUSTED, IdentitySafetyPolicy.warningKind(IdentityTrustState.TRUSTED))
        assertEquals(WarningKind.UNKNOWN, IdentitySafetyPolicy.warningKind(IdentityTrustState.UNKNOWN))
        assertEquals(WarningKind.CHANGED, IdentitySafetyPolicy.warningKind(IdentityTrustState.CHANGED))
        assertEquals(WarningKind.NONE, IdentitySafetyPolicy.warningKind(IdentityTrustState.NOT_ESTABLISHED))
    }

    @Test
    fun `primary picks first listed when device one appears twice`() {
        val states = listOf(
            device(1, IdentityTrustState.TRUSTED),
            device(1, IdentityTrustState.VERIFIED)
        )
        assertEquals(
            IdentityTrustState.TRUSTED,
            IdentitySafetyPolicy.primaryDevice(states)?.trustState
        )
    }

    @Test
    fun `no verifiable device when only verified carry codes`() {
        assertFalse(
            IdentitySafetyPolicy.canVerifyAny(
                listOf(
                    device(1, IdentityTrustState.VERIFIED),
                    device(2, IdentityTrustState.UNKNOWN, code = null)
                )
            )
        )
        assertTrue(
            IdentitySafetyPolicy.canVerifyAny(
                listOf(
                    device(1, IdentityTrustState.VERIFIED),
                    device(2, IdentityTrustState.UNKNOWN)
                )
            )
        )
    }

    @Test
    fun `all unknown aggregates unknown`() {
        val states = listOf(
            device(1, IdentityTrustState.UNKNOWN),
            device(2, IdentityTrustState.UNKNOWN)
        )
        assertEquals(
            IdentityTrustState.UNKNOWN,
            IdentitySafetyPolicy.aggregateTrust(states)
        )
        assertEquals(
            WarningKind.UNKNOWN,
            IdentitySafetyPolicy.warningKind(IdentitySafetyPolicy.aggregateTrust(states))
        )
        assertTrue(IdentitySafetyPolicy.canVerifyAny(states))
        assertFalse(IdentitySafetyPolicy.isStickyWarning(IdentityTrustState.UNKNOWN))
    }

    @Test
    fun `changed without code is not verifiable but still sticky`() {
        // CHANGED 没 code 验证不了，但告警照样是 sticky 的：两条规则互不干扰。
        val states = listOf(device(1, IdentityTrustState.CHANGED, code = null))
        assertFalse(IdentitySafetyPolicy.canVerifyAny(states))
        assertTrue(IdentitySafetyPolicy.isStickyWarning(IdentitySafetyPolicy.aggregateTrust(states)))
        assertEquals(
            WarningKind.CHANGED,
            IdentitySafetyPolicy.warningKind(IdentitySafetyPolicy.aggregateTrust(states))
        )
    }

    @Test
    fun `primary picks first listed when non-one id repeats`() {
        val states = listOf(
            device(2, IdentityTrustState.TRUSTED),
            device(2, IdentityTrustState.VERIFIED)
        )
        assertEquals(
            IdentityTrustState.TRUSTED,
            IdentitySafetyPolicy.primaryDevice(states)?.trustState
        )
    }

    @Test
    fun `verified trusted unknown poisons to unknown`() {
        val states = listOf(
            device(1, IdentityTrustState.VERIFIED),
            device(2, IdentityTrustState.TRUSTED),
            device(3, IdentityTrustState.UNKNOWN)
        )
        assertEquals(
            IdentityTrustState.UNKNOWN,
            IdentitySafetyPolicy.aggregateTrust(states)
        )
        assertTrue(IdentitySafetyPolicy.canVerifyAny(states))
    }

    @Test
    fun `primary prefers device one over first listed changed device`() {
        // primary 只认 deviceId == 1：当前设备排第一也没用。
        val states = listOf(
            device(2, IdentityTrustState.VERIFIED, current = true),
            device(1, IdentityTrustState.CHANGED)
        )
        assertEquals(1, IdentitySafetyPolicy.primaryDevice(states)?.deviceId)
        assertEquals(
            IdentityTrustState.CHANGED,
            IdentitySafetyPolicy.aggregateTrust(states)
        )
        assertTrue(IdentitySafetyPolicy.isStickyWarning(IdentitySafetyPolicy.aggregateTrust(states)))
    }

    @Test
    fun `canVerifyAny is false for empty list`() {
        assertFalse(IdentitySafetyPolicy.canVerifyAny(emptyList()))
    }

    @Test
    fun `verified with blank code does not block unknown verification`() {
        val states = listOf(
            device(1, IdentityTrustState.VERIFIED, code = ""),
            device(2, IdentityTrustState.UNKNOWN)
        )
        assertTrue(IdentitySafetyPolicy.canVerifyAny(states))
    }

    @Test
    fun `warning kind tracks aggregate for changed over verified`() {
        val states = listOf(
            device(1, IdentityTrustState.VERIFIED),
            device(2, IdentityTrustState.CHANGED)
        )
        val aggregate = IdentitySafetyPolicy.aggregateTrust(states)
        assertEquals(IdentityTrustState.CHANGED, aggregate)
        assertEquals(WarningKind.CHANGED, IdentitySafetyPolicy.warningKind(aggregate))
        assertTrue(IdentitySafetyPolicy.isStickyWarning(aggregate))
    }

    @Test
    fun `primary falls back to first listed with non positive ids`() {
        val states = listOf(
            device(0, IdentityTrustState.TRUSTED),
            device(-3, IdentityTrustState.VERIFIED)
        )
        assertEquals(0, IdentitySafetyPolicy.primaryDevice(states)?.deviceId)
        assertEquals(
            1,
            IdentitySafetyPolicy.primaryDevice(
                listOf(
                    device(0, IdentityTrustState.TRUSTED),
                    device(1, IdentityTrustState.UNKNOWN)
                )
            )?.deviceId
        )
    }

    @Test
    fun `worst wins is independent of device order`() {
        // 聚合只用 any/all：设备顺序不影响结果。
        val forward = listOf(
            device(1, IdentityTrustState.CHANGED),
            device(2, IdentityTrustState.VERIFIED)
        )
        val backward = forward.reversed()
        assertEquals(
            IdentitySafetyPolicy.aggregateTrust(forward),
            IdentitySafetyPolicy.aggregateTrust(backward)
        )
        assertEquals(
            IdentityTrustState.CHANGED,
            IdentitySafetyPolicy.aggregateTrust(backward)
        )
    }
}
