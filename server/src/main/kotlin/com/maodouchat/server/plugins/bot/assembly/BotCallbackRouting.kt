package com.maodouchat.server.plugins

import com.maodouchat.server.model.*
import io.ktor.http.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.*

/** Bot 回调应答、Inline Query 应答、WebApp initData 校验与更新轮询（已收敛至 BOT_JSON_ACTION_TABLE / BOT_READ_QUERY_TABLE）。 */
internal fun Route.configureBotCallbackRoutes(botSendRateLimiter: BoundedRateLimiter) {
    configureBotJsonActionTableRoutes(
        specs = BOT_JSON_ACTION_TABLE.filter {
            it.path in setOf(
                "/api/bot/answerCallbackQuery",
                "/api/bot/answerInlineQuery",
                "/api/bot/verifyWebAppInitData",
            )
        },
        botSendRateLimiter = botSendRateLimiter,
    )
    configureBotReadQueryTableRoutes(
        specs = BOT_READ_QUERY_TABLE.filter { it.path == "/api/bot/getUpdates" },
        botSendRateLimiter = botSendRateLimiter,
    )
}
