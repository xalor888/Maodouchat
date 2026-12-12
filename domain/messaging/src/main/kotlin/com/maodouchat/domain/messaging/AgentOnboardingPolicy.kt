package com.maodouchat.domain.messaging

/** 首次使用引导的可见性：端点、总开关、授权三项全部就绪后才不再提示。 */
object AgentOnboardingPolicy {
    fun shouldShow(configured: Boolean, enabled: Boolean, consentAccepted: Boolean): Boolean =
        !configured || !enabled || !consentAccepted
}
