package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AiSettingsReadinessPolicyTest {

    @Test
    fun `ai settings are ready only with user consent and a configured provider`() {
        assertTrue(
            AiSettingsReadinessPolicy.isReady(
                userEnabled = true,
                consentAccepted = true,
                providerConfigured = true,
            )
        )
    }

    @Test
    fun `missing provider keeps ai settings not ready`() {
        assertFalse(
            AiSettingsReadinessPolicy.isReady(
                userEnabled = true,
                consentAccepted = true,
                providerConfigured = false,
            )
        )
    }

    @Test
    fun `revoked consent keeps ai settings not ready even with a provider`() {
        assertFalse(
            AiSettingsReadinessPolicy.isReady(
                userEnabled = true,
                consentAccepted = false,
                providerConfigured = true,
            )
        )
    }
}
