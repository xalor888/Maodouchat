package com.maodouchat.server.plugins

import io.ktor.server.routing.Route

/** Bot 命令集（已收敛至 `BOT_READ_QUERY_TABLE` / `BOT_COMMANDS_WRITE_TABLE`）。 */
internal fun Route.configureBotCommandRoutes(
    botSendRateLimiter: BoundedRateLimiter,
) {
    configureBotReadQueryTableRoutes(
        specs = BOT_READ_QUERY_TABLE.filter { it.path == "/api/bot/getMyCommands" },
        botSendRateLimiter = botSendRateLimiter,
    )
    configureBotCommandsWriteTableRoutes(BOT_COMMANDS_WRITE_TABLE, botSendRateLimiter)
}
