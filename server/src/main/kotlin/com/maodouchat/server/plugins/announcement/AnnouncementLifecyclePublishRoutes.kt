package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.AnnouncementRepository
import com.maodouchat.server.repository.cancel
import com.maodouchat.server.repository.publish
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post

/** 系统公告生命周期：发布/取消。 */
internal fun Route.configureAnnouncementLifecyclePublishRoutes(
    announcementRepo: AnnouncementRepository,
) {
post("/announcements/{id}/publish") {
    if (!call.isAdminUser()) return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("需要管理员权限"))
    val actorId = call.requireUserId()
    val id = call.requirePathParamOr400("id", "缺少公告 ID") ?: return@post
    val published = announcementRepo.publish(id, actorId)
        ?: return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("公告不存在"))
    recordAdminAudit(actorId, "ANNOUNCEMENT_PUBLISHED", "id=$id")
    call.respond(published.toDto(acked = false))
}
post("/announcements/{id}/cancel") {
    if (!call.isAdminUser()) return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("需要管理员权限"))
    val actorId = call.requireUserId()
    val id = call.requirePathParamOr400("id", "缺少公告 ID") ?: return@post
    val cancelled = announcementRepo.cancel(id, actorId)
        ?: return@post call.respond(HttpStatusCode.NotFound, ErrorResponse("公告不存在"))
    recordAdminAudit(actorId, "ANNOUNCEMENT_CANCELLED", "id=$id")
    call.respond(cancelled.toDto(acked = false))
}
}
