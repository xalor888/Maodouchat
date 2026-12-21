package com.maodouchat.server.plugins

import com.maodouchat.server.repository.AnnouncementRepository
import io.ktor.server.application.Application
import io.ktor.server.auth.authenticate
import io.ktor.server.routing.route
import io.ktor.server.routing.routing

/** 系统公告管理端：按域拆为 CRUD / 生命周期两簇。 */
fun Application.configureAnnouncementAdminRoutes(
    announcementRepo: AnnouncementRepository,
) {
    routing {
        authenticate("admin-jwt") {
            route("/api/admin") {
                configureAnnouncementCrudRoutes(announcementRepo)
                configureAnnouncementLifecycleRoutes(announcementRepo)
            }
        }
    }
}
