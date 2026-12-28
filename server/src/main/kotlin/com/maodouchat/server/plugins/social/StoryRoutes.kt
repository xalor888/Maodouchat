package com.maodouchat.server.plugins

import com.maodouchat.server.model.CreateStoryRequest
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.model.StoryCloseFriendsResponse
import com.maodouchat.server.model.StoryDeleteResponse
import com.maodouchat.server.model.StoryReactionAckResponse
import com.maodouchat.server.model.StoryViewAckResponse
import com.maodouchat.server.model.UpdateStoryCloseFriendsRequest
import com.maodouchat.server.model.UpdateStoryPrivacyRequest
import com.maodouchat.server.model.UpdateStoryReactionRequest
import com.maodouchat.server.model.UploadStoryImageRequest
import com.maodouchat.server.model.UploadStoryImageResponse
import com.maodouchat.server.model.UploadStoryVideoResponse
import com.maodouchat.server.model.UploadStoryVoiceRequest
import com.maodouchat.server.model.UploadStoryVoiceResponse
import com.maodouchat.server.repository.StoryCloseFriendsReplaceResult
import com.maodouchat.server.repository.StoryCreateResult
import com.maodouchat.server.repository.StoryDeleteResult
import com.maodouchat.server.repository.StoryError
import com.maodouchat.server.repository.StoryImageAccessResult
import com.maodouchat.server.repository.StoryImageUploadResult
import com.maodouchat.server.repository.StoryReactionResult
import com.maodouchat.server.repository.StoryRepository
import com.maodouchat.server.repository.StoryUpdatePrivacyResult
import com.maodouchat.server.repository.StoryVideoAccessResult
import com.maodouchat.server.repository.StoryVideoUploadResult
import com.maodouchat.server.repository.StoryViewResult
import com.maodouchat.server.repository.StoryViewersResult
import com.maodouchat.server.repository.StoryVoiceAccessResult
import com.maodouchat.server.repository.StoryVoiceUploadResult
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.service.FileStorageService
import com.maodouchat.server.service.createTempStoryVideoFile
import com.maodouchat.server.service.isOwnedStoryImageFilename
import com.maodouchat.server.service.isOwnedStoryVideoFilename
import com.maodouchat.server.service.isOwnedStoryVoiceFilename
import com.maodouchat.server.service.resolveFile
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.request.contentType
import io.ktor.server.request.header
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondOutputStream
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val STORY_CREATE_LIMIT_PER_MIN = 20
private const val STORY_MUTATE_LIMIT_PER_MIN = 30
private const val STORY_VIEW_LIMIT_PER_MIN = 120
private const val STORY_REACTION_LIMIT_PER_MIN = 60
private const val STORY_CLOSE_FRIENDS_LIMIT_PER_MIN = 30
private const val STORY_IMAGE_UPLOAD_LIMIT_PER_MIN = 10
private const val STORY_VOICE_UPLOAD_LIMIT_PER_MIN = 10
private const val STORY_VIDEO_UPLOAD_LIMIT_PER_MIN = 6
private val storyImageFilenameAllowlistRegex = Regex("^[A-Za-z0-9_.-]+$")
private val storyVoiceFilenameAllowlistRegex = Regex("^[A-Za-z0-9_.-]+$")
private val storyVideoFilenameAllowlistRegex = Regex("^[A-Za-z0-9_.-]+$")

internal fun Route.configureStoryRoutes(
    userRepo: UserRepository,
    storyRepo: StoryRepository,
    writeRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    viewRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    closeFriendsRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    imageUploadRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    voiceUploadRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    videoUploadRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
    reactionRateLimiter: BoundedRateLimiter = BoundedRateLimiter(),
) {
    authenticate("auth-jwt") {
        get("/api/stories") {
            val userId = call.requireUserId()
            call.respond(storyRepo.listVisibleStories(userId))
        }

        post("/api/stories/images") {
            if (call.rejectIfMaintenance()) return@post
            val userId = call.requireUserId()
            if (call.rejectIfPostRestricted(userRepo, userId)) return@post
            if (!imageUploadRateLimiter.acquire("story-image:$userId", maxPerMinute = STORY_IMAGE_UPLOAD_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("图片上传过于频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@post
            }
            val req = call.receiveJson<UploadStoryImageRequest>(MAX_UPLOAD_JSON_BODY_CHARS)
            if (req == null) {
                call.respondStoryError(StoryError.InvalidImage)
                return@post
            }
            when (val result = storyRepo.uploadStoryImage(userId, req.base64Data)) {
                is StoryImageUploadResult.Uploaded -> {
                    val image = result.image
                    call.respond(
                        HttpStatusCode.Created,
                        UploadStoryImageResponse(
                            status = "ok",
                            imageUrl = image.imageUrl,
                            filename = image.filename,
                            width = image.width,
                            height = image.height,
                            sizeBytes = image.sizeBytes,
                        ),
                    )
                }
                is StoryImageUploadResult.Failed -> call.respondStoryError(result.error)
            }
        }

        delete("/api/stories/images/{filename}") {
            if (call.rejectIfMaintenance()) return@delete
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@delete
            if (!writeRateLimiter.acquire("story-image-delete:$userId", maxPerMinute = STORY_MUTATE_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@delete
            }
            val filename = parseRawOrEmpty(call.parameters, "filename")
            if (!FileStorageService.isOwnedStoryImageFilename(filename, userId)) {
                call.respondStoryError(StoryError.InvalidImage)
                return@delete
            }
            storyRepo.deleteUnclaimedStoryImage(filename, userId)
            call.respond(HttpStatusCode.NoContent)
        }

        get("/api/files/story-image/{filename}") {
            val filename = parseRawOrEmpty(call.parameters, "filename")
            if (!filename.matches(storyImageFilenameAllowlistRegex)) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("文件名无效", code = "STORY_INVALID_IMAGE"))
                return@get
            }
            val userId = call.requireUserId()
            when (val access = storyRepo.resolveViewableImageStory(filename, userId)) {
                StoryImageAccessResult.NotFound -> {
                    call.respond(HttpStatusCode.NotFound, ErrorResponse("文件不存在", code = "STORY_NOT_FOUND"))
                }
                StoryImageAccessResult.Forbidden -> {
                    call.respond(HttpStatusCode.Forbidden, ErrorResponse("无权访问该动态图片", code = "STORY_FORBIDDEN"))
                }
                is StoryImageAccessResult.Allowed -> {
                    val file = FileStorageService.resolveFile("stories", access.filename)
                    if (file == null || !file.exists()) {
                        call.respond(HttpStatusCode.NotFound, ErrorResponse("文件不存在", code = "STORY_NOT_FOUND"))
                        return@get
                    }
                    call.response.header(HttpHeaders.CacheControl, "private, no-store")
                    call.response.header("X-Content-Type-Options", "nosniff")
                    call.respondFile(file)
                }
            }
        }

        post("/api/stories/voices") {
            if (call.rejectIfMaintenance()) return@post
            val userId = call.requireUserId()
            if (call.rejectIfPostRestricted(userRepo, userId)) return@post
            if (!voiceUploadRateLimiter.acquire("story-voice:$userId", maxPerMinute = STORY_VOICE_UPLOAD_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("语音上传过于频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@post
            }
            val req = call.receiveJson<UploadStoryVoiceRequest>(MAX_UPLOAD_JSON_BODY_CHARS)
            if (req == null) {
                call.respondStoryError(StoryError.InvalidVoice)
                return@post
            }
            when (val result = storyRepo.uploadStoryVoice(userId, req.base64Data, req.durationMs)) {
                is StoryVoiceUploadResult.Uploaded -> {
                    val voice = result.voice
                    call.respond(
                        HttpStatusCode.Created,
                        UploadStoryVoiceResponse(
                            status = "ok",
                            voiceUrl = voice.voiceUrl,
                            filename = voice.filename,
                            durationMs = voice.durationMs,
                            sizeBytes = voice.sizeBytes,
                        ),
                    )
                }
                is StoryVoiceUploadResult.Failed -> call.respondStoryError(result.error)
            }
        }

        delete("/api/stories/voices/{filename}") {
            if (call.rejectIfMaintenance()) return@delete
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@delete
            if (!writeRateLimiter.acquire("story-voice-delete:$userId", maxPerMinute = STORY_MUTATE_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@delete
            }
            val filename = parseRawOrEmpty(call.parameters, "filename")
            if (!FileStorageService.isOwnedStoryVoiceFilename(filename, userId)) {
                call.respondStoryError(StoryError.InvalidVoice)
                return@delete
            }
            storyRepo.deleteUnclaimedStoryVoice(filename, userId)
            call.respond(HttpStatusCode.NoContent)
        }

        get("/api/files/story-voice/{filename}") {
            val filename = parseRawOrEmpty(call.parameters, "filename")
            if (!filename.matches(storyVoiceFilenameAllowlistRegex)) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("文件名无效", code = "STORY_INVALID_VOICE"))
                return@get
            }
            val userId = call.requireUserId()
            when (val access = storyRepo.resolveViewableVoiceStory(filename, userId)) {
                StoryVoiceAccessResult.NotFound -> {
                    call.respond(HttpStatusCode.NotFound, ErrorResponse("文件不存在", code = "STORY_NOT_FOUND"))
                }
                StoryVoiceAccessResult.Forbidden -> {
                    call.respond(HttpStatusCode.Forbidden, ErrorResponse("无权访问该动态语音", code = "STORY_FORBIDDEN"))
                }
                is StoryVoiceAccessResult.Allowed -> {
                    val file = FileStorageService.resolveFile("stories", access.filename)
                    if (file == null || !file.exists()) {
                        call.respond(HttpStatusCode.NotFound, ErrorResponse("文件不存在", code = "STORY_NOT_FOUND"))
                        return@get
                    }
                    call.response.header(HttpHeaders.CacheControl, "private, no-store")
                    call.response.header("X-Content-Type-Options", "nosniff")
                    call.response.header(HttpHeaders.ContentDisposition, "inline")
                    call.response.header(HttpHeaders.ContentLength, file.length().toString())
                    call.respondOutputStream(
                        contentType = ContentType.Audio.MP4,
                        status = HttpStatusCode.OK,
                    ) {
                        file.inputStream().use { input -> input.copyTo(this) }
                    }
                }
            }
        }

        post("/api/stories/videos") {
            if (call.rejectIfMaintenance()) return@post
            val userId = call.requireUserId()
            if (call.rejectIfPostRestricted(userRepo, userId)) return@post
            if (!videoUploadRateLimiter.acquire("story-video:$userId", maxPerMinute = STORY_VIDEO_UPLOAD_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("视频上传过于频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@post
            }
            val requestContentType = call.request.contentType().withoutParameters()
            if (requestContentType != ContentType.Video.MP4 && requestContentType != ContentType.Application.OctetStream) {
                call.respond(
                    HttpStatusCode.UnsupportedMediaType,
                    ErrorResponse("仅支持 MP4 视频二进制上传", code = "STORY_INVALID_VIDEO"),
                )
                return@post
            }
            val declaredLength = call.request.header(HttpHeaders.ContentLength)?.toLongOrNull()
            if (declaredLength != null) {
                if (declaredLength <= 0L) {
                    call.respondStoryError(StoryError.InvalidVideo)
                    return@post
                }
                if (declaredLength > StoryRepository.MAX_VIDEO_BYTES.toLong()) {
                    call.respondStoryError(StoryError.VideoTooLarge)
                    return@post
                }
            }
            val rawDuration = call.request.queryParameters["durationMs"]
            val requestedDurationMs = if (rawDuration == null) {
                0L
            } else {
                rawDuration.toLongOrNull()?.takeIf { it >= 0L } ?: run {
                    call.respondStoryError(StoryError.InvalidVideo)
                    return@post
                }
            }
            val tempFile = withContext(Dispatchers.IO) { FileStorageService.createTempStoryVideoFile() }
            val receiveResult = call.receiveBoundedStoryVideo(
                target = tempFile,
                maxBytes = StoryRepository.MAX_VIDEO_BYTES.toLong(),
            )
            when (receiveResult) {
                StoryVideoReceiveResult.TooLarge -> {
                    call.respondStoryError(StoryError.VideoTooLarge)
                    return@post
                }
                StoryVideoReceiveResult.Invalid -> {
                    call.respondStoryError(StoryError.InvalidVideo)
                    return@post
                }
                is StoryVideoReceiveResult.Ok -> {
                    if (declaredLength != null && receiveResult.byteCount != declaredLength) {
                        withContext(Dispatchers.IO) { tempFile.takeIf { it.exists() }?.delete() }
                        call.respondStoryError(StoryError.InvalidVideo)
                        return@post
                    }
                }
            }
            when (val result = storyRepo.uploadStoryVideo(userId, tempFile, requestedDurationMs)) {
                is StoryVideoUploadResult.Uploaded -> {
                    val video = result.video
                    call.respond(
                        HttpStatusCode.Created,
                        UploadStoryVideoResponse(
                            status = "ok",
                            videoUrl = video.videoUrl,
                            filename = video.filename,
                            width = video.width,
                            height = video.height,
                            durationMs = video.durationMs,
                            sizeBytes = video.sizeBytes,
                        ),
                    )
                }
                is StoryVideoUploadResult.Failed -> call.respondStoryError(result.error)
            }
        }

        delete("/api/stories/videos/{filename}") {
            if (call.rejectIfMaintenance()) return@delete
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@delete
            if (!writeRateLimiter.acquire("story-video-delete:$userId", maxPerMinute = STORY_MUTATE_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@delete
            }
            val filename = parseRawOrEmpty(call.parameters, "filename")
            if (!FileStorageService.isOwnedStoryVideoFilename(filename, userId)) {
                call.respondStoryError(StoryError.InvalidVideo)
                return@delete
            }
            storyRepo.deleteUnclaimedStoryVideo(filename, userId)
            call.respond(HttpStatusCode.NoContent)
        }

        get("/api/files/story-video/{filename}") {
            val filename = parseRawOrEmpty(call.parameters, "filename")
            if (!filename.matches(storyVideoFilenameAllowlistRegex)) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("文件名无效", code = "STORY_INVALID_VIDEO"))
                return@get
            }
            val userId = call.requireUserId()
            when (val access = storyRepo.resolveViewableVideoStory(filename, userId)) {
                StoryVideoAccessResult.NotFound -> {
                    call.respond(HttpStatusCode.NotFound, ErrorResponse("文件不存在", code = "STORY_NOT_FOUND"))
                }
                StoryVideoAccessResult.Forbidden -> {
                    call.respond(HttpStatusCode.Forbidden, ErrorResponse("无权访问该动态视频", code = "STORY_FORBIDDEN"))
                }
                is StoryVideoAccessResult.Allowed -> {
                    val file = FileStorageService.resolveFile("stories", access.filename)
                    if (file == null || !file.exists()) {
                        call.respond(HttpStatusCode.NotFound, ErrorResponse("文件不存在", code = "STORY_NOT_FOUND"))
                        return@get
                    }
                    call.response.header(HttpHeaders.CacheControl, "private, no-store")
                    call.response.header("X-Content-Type-Options", "nosniff")
                    call.response.header(HttpHeaders.ContentDisposition, "inline")
                    call.response.header(HttpHeaders.ContentLength, file.length().toString())
                    call.respondOutputStream(
                        contentType = ContentType.Video.MP4,
                        status = HttpStatusCode.OK,
                    ) {
                        file.inputStream().use { input -> input.copyTo(this) }
                    }
                }
            }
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
                    imageUrl = req.imageUrl,
                    voiceUrl = req.voiceUrl,
                    videoUrl = req.videoUrl,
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

        get("/api/stories/{id}/viewers") {
            val userId = call.requireUserId()
            val storyId = call.requirePathParamOr400("id", "缺少动态 ID") ?: return@get
            val limit = call.request.queryParameters["limit"]?.toIntOrNull()
                ?: StoryRepository.MAX_VIEWERS_LIST_LIMIT
            when (val result = storyRepo.listStoryViewers(storyId, userId, limit = limit)) {
                is StoryViewersResult.Loaded -> call.respond(result.response)
                is StoryViewersResult.Failed -> call.respondStoryError(result.error)
            }
        }

        put("/api/stories/{id}/reaction") {
            if (call.rejectIfMaintenance()) return@put
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@put
            if (!reactionRateLimiter.acquire("story-react:$userId", maxPerMinute = STORY_REACTION_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@put
            }
            val storyId = call.requirePathParamOr400("id", "缺少动态 ID") ?: return@put
            val req = call.receiveJsonOr400<UpdateStoryReactionRequest>(message = "表情回应无效") ?: return@put
            when (val result = storyRepo.setReaction(storyId, userId, req.emoji)) {
                is StoryReactionResult.Updated -> {
                    if (result.changed) {
                        broadcastStoriesChangedToUsers(
                            authorId = result.authorId,
                            recipientUserIds = setOf(userId, result.authorId),
                            actorId = userId,
                        )
                    }
                    call.respond(
                        StoryReactionAckResponse(
                            ok = true,
                            storyId = result.storyId,
                            myReaction = result.myReaction,
                        ),
                    )
                }
                is StoryReactionResult.Failed -> call.respondStoryError(result.error)
            }
        }

        delete("/api/stories/{id}/reaction") {
            if (call.rejectIfMaintenance()) return@delete
            val userId = call.requireUserId()
            if (call.rejectIfSuspended(userRepo, userId)) return@delete
            if (!reactionRateLimiter.acquire("story-react:$userId", maxPerMinute = STORY_REACTION_LIMIT_PER_MIN)) {
                call.respond(
                    HttpStatusCode.TooManyRequests,
                    ErrorResponse("操作太频繁，请稍后再试", code = "RATE_LIMITED"),
                )
                return@delete
            }
            val storyId = call.requirePathParamOr400("id", "缺少动态 ID") ?: return@delete
            when (val result = storyRepo.removeReaction(storyId, userId)) {
                is StoryReactionResult.Updated -> {
                    if (result.changed) {
                        broadcastStoriesChangedToUsers(
                            authorId = result.authorId,
                            recipientUserIds = setOf(userId, result.authorId),
                            actorId = userId,
                        )
                    }
                    call.respond(
                        StoryReactionAckResponse(
                            ok = true,
                            storyId = result.storyId,
                            myReaction = null,
                        ),
                    )
                }
                is StoryReactionResult.Failed -> call.respondStoryError(result.error)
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
        StoryError.InvalidImage -> respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("图片数据无效或不属于当前账号", code = "STORY_INVALID_IMAGE"),
        )
        StoryError.ImageConflict -> respond(
            HttpStatusCode.Conflict,
            ErrorResponse("该图片已被其他动态使用", code = "STORY_IMAGE_CONFLICT"),
        )
        StoryError.ImageQuotaExceeded -> respond(
            HttpStatusCode.Conflict,
            ErrorResponse("未发布的动态图片数量已达上限", code = "STORY_IMAGE_QUOTA_EXCEEDED"),
        )
        StoryError.InvalidVoice -> respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("语音数据无效或不属于当前账号", code = "STORY_INVALID_VOICE"),
        )
        StoryError.VoiceConflict -> respond(
            HttpStatusCode.Conflict,
            ErrorResponse("该语音已被其他动态使用", code = "STORY_VOICE_CONFLICT"),
        )
        StoryError.VoiceQuotaExceeded -> respond(
            HttpStatusCode.Conflict,
            ErrorResponse("未发布的动态语音数量已达上限", code = "STORY_VOICE_QUOTA_EXCEEDED"),
        )
        StoryError.InvalidVideo -> respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("视频数据无效或不属于当前账号", code = "STORY_INVALID_VIDEO"),
        )
        StoryError.VideoConflict -> respond(
            HttpStatusCode.Conflict,
            ErrorResponse("该视频已被其他动态使用", code = "STORY_VIDEO_CONFLICT"),
        )
        StoryError.VideoQuotaExceeded -> respond(
            HttpStatusCode.Conflict,
            ErrorResponse("未发布的动态视频数量已达上限", code = "STORY_VIDEO_QUOTA_EXCEEDED"),
        )
        StoryError.VideoTooLarge -> respond(
            HttpStatusCode(413, "Request Entity Too Large"),
            ErrorResponse("动态视频过大", code = "STORY_VIDEO_TOO_LARGE"),
        )
        StoryError.InvalidReaction -> respond(
            HttpStatusCode.BadRequest,
            ErrorResponse("不支持的表情回应", code = "STORY_INVALID_REACTION"),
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

private sealed interface StoryVideoReceiveResult {
    data class Ok(val byteCount: Long) : StoryVideoReceiveResult
    data object TooLarge : StoryVideoReceiveResult
    data object Invalid : StoryVideoReceiveResult
}

private suspend fun ApplicationCall.receiveBoundedStoryVideo(
    target: File,
    maxBytes: Long,
): StoryVideoReceiveResult {
    val channel = receiveChannel()
    var total = 0L
    return try {
        withContext(Dispatchers.IO) {
            target.outputStream().buffered().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = channel.readAvailable(buffer, 0, buffer.size)
                    if (read < 0) break
                    if (read == 0) {
                        channel.awaitContent()
                        continue
                    }
                    total += read
                    if (total > maxBytes) {
                        return@withContext StoryVideoReceiveResult.TooLarge
                    }
                    output.write(buffer, 0, read)
                }
            }
            if (total <= 0L) StoryVideoReceiveResult.Invalid else StoryVideoReceiveResult.Ok(total)
        }
    } catch (cancelled: CancellationException) {
        withContext(Dispatchers.IO) { target.takeIf { it.exists() }?.delete() }
        throw cancelled
    } catch (_: Exception) {
        withContext(Dispatchers.IO) { target.takeIf { it.exists() }?.delete() }
        StoryVideoReceiveResult.Invalid
    }.also { result ->
        if (result !is StoryVideoReceiveResult.Ok) {
            withContext(Dispatchers.IO) { target.takeIf { it.exists() }?.delete() }
        }
    }
}
