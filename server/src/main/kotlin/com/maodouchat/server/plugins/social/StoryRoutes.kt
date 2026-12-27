package com.maodouchat.server.plugins

import com.maodouchat.server.model.CreateStoryRequest
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.model.StoryCloseFriendsResponse
import com.maodouchat.server.model.StoryDeleteResponse
import com.maodouchat.server.model.StoryViewAckResponse
import com.maodouchat.server.model.UpdateStoryCloseFriendsRequest
import com.maodouchat.server.model.UpdateStoryPrivacyRequest
import com.maodouchat.server.repository.StoryCloseFriendsReplaceResult
import com.maodouchat.server.repository.StoryCreateResult
import com.maodouchat.server.repository.StoryDeleteResult
import com.maodouchat.server.repository.StoryError
import com.maodouchat.server.repository.StoryRepository
import com.maodouchat.server.repository.StoryUpdatePrivacyResult
import com.maodouchat.server.repository.StoryViewResult
import com.maodouchat.server.repository.UserRepository
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put

private const val STORY_CREATE_LIMIT_PER_MIN = 20
private const val STORY_MUTATE_LIMIT_PER_MIN = 30
private const val STORY_VIEW_LIMIT_PER_MIN = 120
private const val STORY_CLOSE_FRIENDS_LIMIT_PER_MIN = 30

internal fun Route.configureStoryRoutes(
    userRepo: UserRepository,
    storyRepo: StoryRepository,
    writeRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    viewRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    closeFriendsRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
) {
    authenticate("auth-jwt") {
        get("/api/stories") {
            val userId = call.requireUserId()
            call.respond(storyRepo.listVisibleStories(userId))
        }

        post("/api/stories") {
            if (call.rejectIfMaintenance()) return@post
            val userId = call.requireUserId()
            if (call.rejectIfPostRestricted(userRepo, userId)) return@post
            if (!writeRateLimiter.acquire("story-create:$userId", maxPerMinute = STORY_CREATE_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@post
            }
            val req = call.receiveJsonOr400<CreateStoryRequest>(message = "动态内容无效") ?: return@post
            when (
                val result = storyRepo.createStory(
                    authorId = userId,
                    text = req.text,
                    caption = req.caption,
                    backgroundPresetId = req.backgroundPresetId,
                    privacy = req.privacy,
                    ttlHours = req.ttlHours,
                )
            ) {
                is StoryCreateResult.Created -> {
                    broadcastStoriesChangedForAudiences(
                        authorId = userId,
                        audiences = listOf(result.audience),
                        actorId = userId,
                    )
                    call.respond(HttpStatusCode.Created, result.story)
                }
                is StoryCreateResult.Failed -> call.respondStoryError(result.error)
            }
        }

        put("/api/stories/{id}/privacy") {
            if (call.rejectIfMaintenance()) return@put
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@put
            if (!writeRateLimiter.acquire("story-privacy:$userId", maxPerMinute = STORY_MUTATE_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@put
            }
            val storyId = call.requirePathParamOr400("id", "缺少动态 ID") ?: return@put
            val req = call.receiveJsonOr400<UpdateStoryPrivacyRequest>() ?: return@put
            when (val result = storyRepo.updatePrivacy(storyId, userId, req.privacy)) {
                is StoryUpdatePrivacyResult.Updated -> {
                    broadcastStoriesChangedForAudiences(
                        authorId = userId,
                        audiences = listOf(result.previousAudience, result.nextAudience),
                        actorId = userId,
                    )
                    call.respond(result.story)
                }
                is StoryUpdatePrivacyResult.Failed -> call.respondStoryError(result.error)
            }
        }

        delete("/api/stories/{id}") {
            if (call.rejectIfMaintenance()) return@delete
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@delete
            if (!writeRateLimiter.acquire("story-delete:$userId", maxPerMinute = STORY_MUTATE_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@delete
            }
            val storyId = call.requirePathParamOr400("id", "缺少动态 ID") ?: return@delete
            when (val result = storyRepo.deleteStory(storyId, userId)) {
                is StoryDeleteResult.Deleted -> {
                    broadcastStoriesChangedForAudiences(
                        authorId = userId,
                        audiences = listOf(result.audience),
                        actorId = userId,
                    )
                    call.respond(StoryDeleteResponse(ok = true, storyId = result.storyId, deleted = true))
                }
                is StoryDeleteResult.Failed -> call.respondStoryError(result.error)
            }
        }

        post("/api/stories/{id}/view") {
            if (call.rejectIfMaintenance()) return@post
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@post
            if (!viewRateLimiter.acquire("story-view:$userId", maxPerMinute = STORY_VIEW_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@post
            }
            val storyId = call.requirePathParamOr400("id", "缺少动态 ID") ?: return@post
            when (val result = storyRepo.markViewed(storyId, userId)) {
                is StoryViewResult.Viewed -> {
                    if (result.newlyViewed) {
                        val recipients = buildSet {
                            add(userId)
                            add(result.authorId)
                        }
                        broadcastStoriesChangedToUsers(
                            authorId = result.authorId,
                            recipientUserIds = recipients,
                            actorId = userId,
                        )
                    }
                    call.respond(StoryViewAckResponse(ok = true, storyId = result.storyId, viewed = true))
                }
                is StoryViewResult.Failed -> call.respondStoryError(result.error)
            }
        }

        get("/api/stories/close-friends") {
            val userId = call.requireUserId()
            call.respond(StoryCloseFriendsResponse(friendIds = storyRepo.getCloseFriends(userId)))
        }

        put("/api/stories/close-friends") {
            if (call.rejectIfMaintenance()) return@put
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@put
            if (!closeFriendsRateLimiter.acquire("story-cf:$userId", maxPerMinute = STORY_CLOSE_FRIENDS_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@put
            }
            val req = call.receiveJsonOr400<UpdateStoryCloseFriendsRequest>() ?: return@put
            when (val result = storyRepo.replaceCloseFriends(userId, req.friendIds)) {
                is StoryCloseFriendsReplaceResult.Updated -> {
                    broadcastStoriesChangedToUsers(
                        authorId = userId,
                        recipientUserIds = result.affectedUserIds,
                        actorId = userId,
                    )
                    call.respond(StoryCloseFriendsResponse(friendIds = result.friendIds))
                }
                is StoryCloseFriendsReplaceResult.Failed -> call.respondStoryError(result.error)
            }
        }
    }
}

private suspend fun ApplicationCall.respondStoryError(error: StoryError) {
    when (error) {
        StoryError.BlankText -> respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("请输入动态内容", code = "STORY_BLANK_TEXT"),
        )
        StoryError.TextTooLong -> respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("动态内容超过长度限制", code = "STORY_TEXT_TOO_LONG"),
        )
        StoryError.CaptionTooLong -> respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("补充说明超过长度限制", code = "STORY_CAPTION_TOO_LONG"),
        )
        StoryError.InvalidExpiry -> respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("请选择有效的过期时长", code = "STORY_INVALID_EXPIRY"),
        )
        StoryError.InvalidPrivacy -> respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("可见范围无效", code = "STORY_INVALID_PRIVACY"),
        )
        StoryError.LimitReached -> respond(
            HttpStatusCode.Conflict,
            ErrorResponse("同时保留的有效动态已达上限", code = "STORY_LIMIT_REACHED"),
        )
        StoryError.NotFound -> respond(
            HttpStatusCode.NotFound,
            ErrorResponse("未找到该动态", code = "STORY_NOT_FOUND"),
        )
        StoryError.Forbidden -> respond(
            HttpStatusCode.Forbidden,
            ErrorResponse("无法操作此动态", code = "STORY_FORBIDDEN"),
        )
        StoryError.CloseFriendsTooMany -> respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("密友名单人数超出上限", code = "STORY_CLOSE_FRIENDS_TOO_MANY"),
        )
    }
}
