package com.maodouchat.server.plugins

import io.ktor.server.application.Application
import io.ktor.server.routing.routing

/**
 * AI 设置路由的独立安装点：不碰既有 Routing.kt，新增文件自带路由树。
 * 鉴权、序列化与状态页仍由 Application 既有插件负责。
 */
internal fun Application.installAiSettingsRoutes() {
    routing {
        configureAiSettingsRoutes()
    }
}
