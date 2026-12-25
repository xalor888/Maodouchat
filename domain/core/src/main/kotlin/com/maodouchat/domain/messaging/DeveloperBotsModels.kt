package com.maodouchat.domain.messaging

data class BotUi(
    val id: String,
    val name: String,
    val username: String,
    val tokenPrefix: String,
    val webhookUrl: String,
    val enabled: Boolean,
    val tokenOnce: String = "",
    /** Mini App 入口 URL（https）；空串 = 该 bot 未配置小程序。 */
    val webAppUrl: String = ""
)
