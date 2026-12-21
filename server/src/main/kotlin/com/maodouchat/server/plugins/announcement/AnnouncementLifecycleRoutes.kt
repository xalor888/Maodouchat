package com.maodouchat.server.plugins

import com.maodouchat.server.repository.AnnouncementRepository
import io.ktor.server.routing.Route

/** 系统公告生命周期（发布/取消/统计）。 */
internal fun Route.configureAnnouncementLifecycleRoutes(
    announcementRepo: AnnouncementRepository,
) {
    configureAnnouncementLifecyclePublishRoutes(
        announcementRepo = announcementRepo,
    )
    configureAnnouncementLifecycleStatsRoutes(
        announcementRepo = announcementRepo,
    )
}
