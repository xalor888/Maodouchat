package com.maodouchat.server.plugins

import io.ktor.server.routing.Route

/**
 * Bot Webhook 管理装配入口：将 `setWebhook` / `deleteWebhook` 两条写入路由委托给 [BOT_WEBHOOK_TABLE]。
 * 注：只读探针 `getWebhookInfo` 已于 Batch 31 收敛至 `BotReadProbeTable.kt`（由 `BotInfoRouting.kt` 注册），不在此重复注册。
 */
internal fun Route.configureBotWebhookRoutes(botSendRateLimiter: BoundedRateLimiter) {
    configureBotWebhookTableRoutes(
        specs = BOT_WEBHOOK_TABLE,
        botSendRateLimiter = botSendRateLimiter,
    )
}
