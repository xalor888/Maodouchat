package com.maodouchat.network.api

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.domain.conversation.StoryPolicy
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.Response
import java.io.File

internal class StoryMediaClient(
    private val transport: StoryApiTransport,
    private val executeStreaming: suspend (Request) -> Response,
) {
    suspend fun uploadImage(token: String, base64Data: String): Result<UploadedStoryImage> =
        transport.run(token) {
            postJson(
                path = "/api/stories/images",
                body = UploadStoryImageBody(base64Data = base64Data),
                requestSerializer = UploadStoryImageBody.serializer(),
                responseSerializer = UploadStoryImageDto.serializer(),
            ).toUploadedImage()
        }

    suspend fun deleteImage(token: String, filename: String): Result<Unit> =
        deleteMedia(token = token, routeSegment = "images", filename = filename, label = "image")

    suspend fun uploadVoice(
        token: String,
        base64Data: String,
        durationMs: Long,
    ): Result<UploadedStoryVoice> = transport.run(token) {
        postJson(
            path = "/api/stories/voices",
            body = UploadStoryVoiceBody(base64Data = base64Data, durationMs = durationMs.coerceAtLeast(0L)),
            requestSerializer = UploadStoryVoiceBody.serializer(),
            responseSerializer = UploadStoryVoiceDto.serializer(),
        ).toUploadedVoice()
    }

    suspend fun deleteVoice(token: String, filename: String): Result<Unit> =
        deleteMedia(token = token, routeSegment = "voices", filename = filename, label = "voice")

    suspend fun downloadVoice(token: String, voiceUrl: String, target: File): Result<Unit> {
        val normalizedUrl = StoryPolicy.normalizeVoiceUrl(voiceUrl)
            ?: return Result.failure(
                ApiException(
                    kind = ApiFailureKind.INVALID_RESPONSE,
                    serverCode = "STORY_INVALID_VOICE",
                    serverMessage = "invalid story voice url",
                ),
            )
        return BoundedMediaDownloader.download(
            url = normalizedUrl,
            token = token,
            apiBaseUrl = transport.normalizedBaseUrl(),
            target = target,
            maxBytes = StoryPolicy.MAX_VOICE_BYTES.toLong(),
            useAtomicTempFile = true,
            ensureParentDir = true,
            parentDirErrorMessage = "failed to create story voice cache dir",
            serverCode = "STORY_INVALID_VOICE",
            missingBodyMessage = "story_voice_body_missing",
            tooLargeMessage = "story_voice_too_large",
            emptyMessage = "story_voice_empty",
            executeStreaming = executeStreaming,
            httpError = ::parseStoryHttpError,
        )
    }

    suspend fun uploadVideo(
        token: String,
        file: File,
        durationMs: Long,
    ): Result<UploadedStoryVideo> = transport.run(token) {
        val size = file.length()
        if (!file.isFile || size <= 0L) {
            throw ApiException(
                kind = ApiFailureKind.INVALID_RESPONSE,
                serverCode = "STORY_INVALID_VIDEO",
                serverMessage = "invalid story video file",
            )
        }
        if (size > StoryPolicy.MAX_VIDEO_BYTES.toLong()) {
            throw ApiException(
                kind = ApiFailureKind.HTTP,
                statusCode = 413,
                serverCode = "STORY_VIDEO_TOO_LARGE",
                serverMessage = "story video too large",
            )
        }
        val safeDuration = durationMs.coerceAtLeast(0L)
        val path = if (safeDuration > 0L) {
            "/api/stories/videos?durationMs=$safeDuration"
        } else {
            "/api/stories/videos"
        }
        postFile(
            path = path,
            file = file,
            contentType = VIDEO_MP4_MEDIA_TYPE,
            responseSerializer = UploadStoryVideoDto.serializer(),
        ).toUploadedVideo()
    }

    suspend fun deleteVideo(token: String, filename: String): Result<Unit> =
        deleteMedia(token = token, routeSegment = "videos", filename = filename, label = "video")

    suspend fun downloadVideo(token: String, videoUrl: String, target: File): Result<Unit> {
        val normalizedUrl = StoryPolicy.normalizeVideoUrl(videoUrl)
            ?: return Result.failure(
                ApiException(
                    kind = ApiFailureKind.INVALID_RESPONSE,
                    serverCode = "STORY_INVALID_VIDEO",
                    serverMessage = "invalid story video url",
                ),
            )
        return BoundedMediaDownloader.download(
            url = normalizedUrl,
            token = token,
            apiBaseUrl = transport.normalizedBaseUrl(),
            target = target,
            maxBytes = StoryPolicy.MAX_VIDEO_BYTES.toLong(),
            useAtomicTempFile = true,
            ensureParentDir = true,
            parentDirErrorMessage = "failed to create story video cache dir",
            serverCode = "STORY_INVALID_VIDEO",
            missingBodyMessage = "story_video_body_missing",
            tooLargeMessage = "story_video_too_large",
            emptyMessage = "story_video_empty",
            executeStreaming = executeStreaming,
            httpError = ::parseStoryHttpError,
        )
    }

    private suspend fun deleteMedia(
        token: String,
        routeSegment: String,
        filename: String,
        label: String,
    ): Result<Unit> = transport.run(token) {
        val cleanFilename = filename.trim()
        require(isSafeStoryMediaFilename(cleanFilename)) { "invalid story $label filename" }
        val encodedFilename = encodeSegment(cleanFilename, label = "$label filename")
        deleteUnit("/api/stories/$routeSegment/$encodedFilename")
    }

    private companion object {
        val VIDEO_MP4_MEDIA_TYPE = "video/mp4".toMediaType()
    }
}
