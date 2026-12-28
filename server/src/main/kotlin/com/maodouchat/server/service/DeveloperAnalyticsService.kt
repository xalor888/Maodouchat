package com.maodouchat.server.service

import com.maodouchat.server.model.BotAnalyticsResponse
import com.maodouchat.server.model.BotLogsResponse
import com.maodouchat.server.model.DeveloperDashboardResponse
import com.maodouchat.server.model.DeveloperHealthResponse
import com.maodouchat.server.repository.DeveloperAnalyticsRepository
import com.maodouchat.server.repository.analytics
import com.maodouchat.server.repository.commandLogs
import com.maodouchat.server.repository.dashboard
import com.maodouchat.server.repository.health

/** 开发者门户只读聚合的转发层：四个入口一一对应四个端点，只做 route→service→repository 转发（清单 871 行）。本类不 import plugins，依赖只朝 repository。 */
class DeveloperAnalyticsService(
    internal val repository: DeveloperAnalyticsRepository = DeveloperAnalyticsRepository(),
) {
    suspend fun dashboard(botId: String): DeveloperDashboardResponse =
        repository.dashboard(botId)

    suspend fun analytics(botId: String, days: Int): BotAnalyticsResponse =
        repository.analytics(botId, days)

    suspend fun health(botId: String): DeveloperHealthResponse =
        repository.health(botId)

    suspend fun commandLogs(
        botId: String,
        commandFilter: String?,
        sinceMs: Long?,
        limit: Int,
        offset: Long,
    ): BotLogsResponse = repository.commandLogs(
        botId = botId,
        commandFilter = commandFilter,
        sinceMs = sinceMs,
        limit = limit,
        offset = offset,
    )
}
