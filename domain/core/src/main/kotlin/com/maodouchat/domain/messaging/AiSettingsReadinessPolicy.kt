package com.maodouchat.domain.messaging

/**
 * 「AI 功能已就绪」的纯判定：没有本机模型配置时，即使开关全开也不能宣称可用。
 * 运行时的总闸（RuntimeFlags.AI_MASTER）仍由调用方另行叠加。
 */
object AiSettingsReadinessPolicy {

    fun isReady(
        userEnabled: Boolean,
        consentAccepted: Boolean,
        providerConfigured: Boolean,
    ): Boolean = userEnabled && consentAccepted && providerConfigured
}
