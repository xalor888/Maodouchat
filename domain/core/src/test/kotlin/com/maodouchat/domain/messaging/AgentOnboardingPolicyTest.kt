package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentOnboardingPolicyTest {

    @Test
    fun `shows the first-use guide until endpoint switch and consent are all ready`() {
        assertTrue(AgentOnboardingPolicy.shouldShow(configured = false, enabled = true, consentAccepted = true))
        assertTrue(AgentOnboardingPolicy.shouldShow(configured = true, enabled = false, consentAccepted = true))
        assertTrue(AgentOnboardingPolicy.shouldShow(configured = true, enabled = true, consentAccepted = false))
        assertFalse(AgentOnboardingPolicy.shouldShow(configured = true, enabled = true, consentAccepted = true))
    }
}
