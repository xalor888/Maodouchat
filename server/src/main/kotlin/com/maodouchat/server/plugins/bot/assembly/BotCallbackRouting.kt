package com.maodouchat.server.plugins

import com.maodouchat.server.model.*
import io.ktor.http.*
import io.ktor.server.routing.*
import kotlinx.serialization.json.*

/** Bot 回调应答、Inline Query 应答、WebApp initData 校验与更新轮询（answerCallbackQuery / answerInlineQuery / verifyWebAppInitData / getUpdates）。 */
internal fun Route.configureBotCallbackRoutes(botSendRateLimiter: BoundedRateLimiter) {
    configureBotCallbackWriteRoutes(botSendRateLimiter)
    configureBotInlineQueryAnswerRoutes(botSendRateLimiter)
    configureBotWebAppVerifyRoutes(botSendRateLimiter)
    configureBotCallbackQueryRoutes(botSendRateLimiter)
}
