package com.maodouchat.network

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.domain.conversation.StoryBackgroundPreset
import com.maodouchat.domain.conversation.StoryMediaType
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.network.api.HttpStoryApiClient
import com.maodouchat.network.api.mapStoryError
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class StoryApiClientTest {

    @Test
    fun `lists creates updates deletes marks viewed and manages close friends`() = runTest {
        val seenRequests = mutableListOf<Request>()
        val client = HttpStoryApiClient(
            baseUrl = { "https://api.example.com/" },
            execute = { req ->
                seenRequests += req
                when {
                    req.method == "GET" && req.url.encodedPath == "/api/stories" -> Result.success(
                        """
                        {
                          "stories": [
                            {
                              "id": "s1",
                              "authorId": "u1",
                              "authorName": "Alice",
                              "text": "Hello",
                              "caption": "Morning",
                              "backgroundPresetId": "sunset",
                              "privacy": "CLOSE_FRIENDS",
                              "createdAtMs": 100,
                              "expiresAtMs": 900,
                              "viewed": true,
                              "viewCount": 2
                            }
                          ],
                          "viewedStoryIds": ["s1"],
                          "serverTimeMs": 200
                        }
                        """.trimIndent(),
                    )
                    req.method == "POST" && req.url.encodedPath == "/api/stories" -> Result.success(
                        """
                        {
                          "id": "s2",
                          "authorId": "u1",
                          "authorName": "Alice",
                          "text": "Fresh",
                          "caption": "",
                          "backgroundPresetId": "ocean",
                          "privacy": "CONTACTS",
                          "createdAtMs": 200,
                          "expiresAtMs": 1000,
                          "viewed": false,
                          "viewCount": 0
                        }
                        """.trimIndent(),
                    )
                    req.method == "PUT" && req.url.encodedPath == "/api/stories/s2/privacy" -> Result.success(
                        """
                        {
                          "id": "s2",
                          "authorId": "u1",
                          "authorName": "Alice",
                          "text": "Fresh",
                          "backgroundPresetId": "ocean",
                          "privacy": "ONLY_ME",
                          "createdAtMs": 200,
                          "expiresAtMs": 1000,
                          "viewed": false,
                          "viewCount": 0
                        }
                        """.trimIndent(),
                    )
                    req.method == "POST" && req.url.encodedPath == "/api/stories/s2/view" -> Result.success(
                        """{"ok":true,"storyId":"s2","viewed":true}""",
                    )
                    req.method == "DELETE" && req.url.encodedPath == "/api/stories/s2" -> Result.success(
                        """{"ok":true,"storyId":"s2","deleted":true}""",
                    )
                    req.method == "GET" && req.url.encodedPath == "/api/stories/close-friends" -> Result.success(
                        """{"friendIds":["u2","u2","u3"]}""",
                    )
                    req.method == "PUT" && req.url.encodedPath == "/api/stories/close-friends" -> Result.success(
                        """{"friendIds":["u3"]}""",
                    )
                    else -> Result.failure(IllegalStateException("unexpected ${req.method} ${req.url}"))
                }
            },
        )

        val feed = client.listStories("tok").getOrThrow()
        assertEquals(200L, feed.serverTimeMs)
        assertEquals(setOf("s1"), feed.data.viewedStoryIds)
        assertEquals(2, feed.data.stories.single().viewCount)
        assertEquals(StoryPrivacy.CLOSE_FRIENDS, feed.data.stories.single().privacy)
        assertEquals(StoryBackgroundPreset.SUNSET.id, feed.data.stories.single().backgroundPresetId)

        val created = client.createStory("tok", "Fresh", "", "ocean", StoryPrivacy.CONTACTS, 24).getOrThrow()
        assertEquals("s2", created.id)
        val updated = client.updatePrivacy("tok", "s2", StoryPrivacy.ONLY_ME).getOrThrow()
        assertEquals(StoryPrivacy.ONLY_ME, updated.privacy)
        assertTrue(client.markViewed("tok", "s2").getOrThrow())
        assertTrue(client.deleteStory("tok", "s2").getOrThrow())
        assertEquals(listOf("u2", "u3"), client.getCloseFriends("tok").getOrThrow())
        assertEquals(listOf("u3"), client.replaceCloseFriends("tok", listOf("u3")).getOrThrow())
        assertTrue(seenRequests.all { it.header("Authorization") == "Bearer tok" })
    }

    @Test
    fun `maps server codes and http statuses to StoryValidationError`() {
        fun apiErr(status: Int, code: String? = null) = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = status,
            serverCode = code,
        )
        assertEquals(StoryValidationError.BLANK_TEXT, mapStoryError(apiErr(400, "STORY_BLANK_TEXT")))
        assertEquals(StoryValidationError.TEXT_TOO_LONG, mapStoryError(apiErr(400, "STORY_TEXT_TOO_LONG")))
        assertEquals(StoryValidationError.CAPTION_TOO_LONG, mapStoryError(apiErr(400, "STORY_CAPTION_TOO_LONG")))
        assertEquals(StoryValidationError.INVALID_EXPIRY, mapStoryError(apiErr(400, "STORY_INVALID_EXPIRY")))
        assertEquals(StoryValidationError.INVALID_PRIVACY, mapStoryError(apiErr(400, "STORY_INVALID_PRIVACY")))
        assertEquals(StoryValidationError.INVALID_IMAGE, mapStoryError(apiErr(400, "STORY_INVALID_IMAGE")))
        assertEquals(StoryValidationError.IMAGE_CONFLICT, mapStoryError(apiErr(409, "STORY_IMAGE_CONFLICT")))
        assertEquals(StoryValidationError.IMAGE_QUOTA_EXCEEDED, mapStoryError(apiErr(409, "STORY_IMAGE_QUOTA_EXCEEDED")))
        assertEquals(StoryValidationError.LIMIT_REACHED, mapStoryError(apiErr(409, "STORY_LIMIT_REACHED")))
        assertEquals(StoryValidationError.NOT_FOUND, mapStoryError(apiErr(404, "STORY_NOT_FOUND")))
        assertEquals(StoryValidationError.FORBIDDEN, mapStoryError(apiErr(403, "STORY_FORBIDDEN")))
        assertEquals(StoryValidationError.RATE_LIMITED, mapStoryError(apiErr(429, "RATE_LIMITED")))
        assertEquals(StoryValidationError.MAINTENANCE, mapStoryError(apiErr(503, "MAINTENANCE")))
        assertEquals(StoryValidationError.NETWORK_ERROR, mapStoryError(IllegalStateException("offline")))
    }

    @Test
    fun `uploads deletes and decodes image stories while rejecting unsafe urls`() = runTest {
        val seenRequests = mutableListOf<Request>()
        val imageUrl = "https://api.example.com/api/files/story-image/story_u1_abcd1234.jpg"
        val client = HttpStoryApiClient(
            baseUrl = { "https://api.example.com/" },
            execute = { req ->
                seenRequests += req
                when {
                    req.method == "POST" && req.url.encodedPath == "/api/stories/images" -> Result.success(
                        """
                        {
                          "status": "ok",
                          "imageUrl": "$imageUrl",
                          "filename": "story_u1_abcd1234.jpg",
                          "width": 1080,
                          "height": 1920,
                          "sizeBytes": 12345
                        }
                        """.trimIndent(),
                    )
                    req.method == "POST" && req.url.encodedPath == "/api/stories" -> Result.success(
                        """
                        {
                          "id": "img_1",
                          "authorId": "u1",
                          "authorName": "Alice",
                          "text": "",
                          "caption": "Photo",
                          "backgroundPresetId": "ocean",
                          "privacy": "CLOSE_FRIENDS",
                          "createdAtMs": 100,
                          "expiresAtMs": 900,
                          "viewed": false,
                          "viewCount": 0,
                          "mediaType": "IMAGE",
                          "imageUrl": "$imageUrl",
                          "mediaWidth": 1080,
                          "mediaHeight": 1920
                        }
                        """.trimIndent(),
                    )
                    req.method == "GET" && req.url.encodedPath == "/api/stories" -> Result.success(
                        """
                        {
                          "stories": [
                            {
                              "id": "img_1",
                              "authorId": "u1",
                              "authorName": "Alice",
                              "text": "",
                              "privacy": "CONTACTS",
                              "createdAtMs": 100,
                              "expiresAtMs": 900,
                              "mediaType": "IMAGE",
                              "imageUrl": "$imageUrl",
                              "mediaWidth": 1080,
                              "mediaHeight": 1920
                            },
                            {
                              "id": "bad_1",
                              "authorId": "u1",
                              "text": "",
                              "privacy": "CONTACTS",
                              "createdAtMs": 101,
                              "expiresAtMs": 900,
                              "mediaType": "IMAGE",
                              "imageUrl": "file:///sdcard/secret.jpg"
                            }
                          ],
                          "viewedStoryIds": [],
                          "serverTimeMs": 200
                        }
                        """.trimIndent(),
                    )
                    req.method == "DELETE" && req.url.encodedPath == "/api/stories/images/story_u1_abcd1234.jpg" -> Result.success("")
                    else -> Result.failure(IllegalStateException("unexpected ${req.method} ${req.url}"))
                }
            },
        )

        val uploaded = client.uploadStoryImage("tok", "abc").getOrThrow()
        assertEquals(imageUrl, uploaded.imageUrl)
        assertEquals("story_u1_abcd1234.jpg", uploaded.filename)
        assertEquals(1080, uploaded.width)
        assertEquals(1920, uploaded.height)
        assertEquals(12345L, uploaded.sizeBytes)

        val created = client.createStory("tok", "", "Photo", "ocean", StoryPrivacy.CLOSE_FRIENDS, 24, imageUrl = imageUrl).getOrThrow()
        assertTrue(created.hasImage)
        assertEquals(StoryMediaType.IMAGE, created.mediaType)
        assertEquals(imageUrl, created.imageUrl)

        val feed = client.listStories("tok").getOrThrow()
        assertEquals(listOf("img_1"), feed.data.stories.map { it.id })
        assertEquals(1080, feed.data.stories.single().mediaWidth)
        assertEquals(1920, feed.data.stories.single().mediaHeight)
        assertNull(feed.data.stories.single().viewCount)

        client.deleteStoryImage("tok", "story_u1_abcd1234.jpg").getOrThrow()
        assertTrue(client.deleteStoryImage("tok", "../evil.jpg").isFailure)
        assertTrue(seenRequests.all { it.header("Authorization") == "Bearer tok" })
    }

    @Test
    fun `lists viewers, sets and removes reactions, and validates reaction error codes`() = runTest {
        val seenRequests = mutableListOf<Request>()
        val client = HttpStoryApiClient(
            baseUrl = { "https://api.example.com/" },
            execute = { req ->
                seenRequests += req
                when {
                    req.method == "GET" && req.url.encodedPath == "/api/stories/s1/viewers" -> Result.success(
                        """
                        {
                          "storyId": "s1",
                          "viewCount": 2,
                          "reactionCount": 1,
                          "reactionCounts": [
                            {"emoji": "❤️", "count": 1},
                            {"emoji": "BAD", "count": 3}
                          ],
                          "viewers": [
                            {
                              "userId": "u2",
                              "name": "Bob",
                              "viewedAtMs": 500,
                              "reaction": "❤️",
                              "reactedAtMs": 600
                            },
                            {
                              "userId": "u3",
                              "name": "Carol",
                              "viewedAtMs": 400,
                              "reaction": "UNKNOWN"
                            }
                          ],
                          "hasMore": true
                        }
                        """.trimIndent(),
                    )
                    req.method == "PUT" && req.url.encodedPath == "/api/stories/s1/reaction" -> Result.success(
                        """{"ok":true,"storyId":"s1","myReaction":"🔥"}""",
                    )
                    req.method == "DELETE" && req.url.encodedPath == "/api/stories/s1/reaction" -> Result.success(
                        """{"ok":true,"storyId":"s1","myReaction":null}""",
                    )
                    req.method == "GET" && req.url.encodedPath == "/api/stories" -> Result.success(
                        """
                        {
                          "stories": [
                            {
                              "id": "s1",
                              "authorId": "u2",
                              "authorName": "Bob",
                              "text": "Hi",
                              "privacy": "CONTACTS",
                              "createdAtMs": 100,
                              "expiresAtMs": 900,
                              "myReaction": "❤️"
                            },
                            {
                              "id": "s2",
                              "authorId": "u1",
                              "authorName": "Alice",
                              "text": "Mine",
                              "privacy": "CONTACTS",
                              "createdAtMs": 101,
                              "expiresAtMs": 900,
                              "viewCount": 3,
                              "reactionCount": 2,
                              "myReaction": "INVALID"
                            }
                          ],
                          "viewedStoryIds": ["s1"],
                          "serverTimeMs": 200
                        }
                        """.trimIndent(),
                    )
                    else -> Result.failure(IllegalStateException("unexpected ${req.method} ${req.url}"))
                }
            },
        )

        val feed = client.listStories("tok").getOrThrow().data.stories
        assertEquals("❤️", feed[0].myReaction)
        assertNull(feed[0].reactionCount)
        assertEquals(2, feed[1].reactionCount)
        assertNull(feed[1].myReaction)

        val viewers = client.listStoryViewers("tok", "s1", limit = 25).getOrThrow()
        assertEquals(2, viewers.viewCount)
        assertEquals(1, viewers.reactionCount)
        assertTrue(viewers.hasMore)
        assertEquals(1, viewers.reactionCounts.size)
        assertEquals("❤️", viewers.reactionCounts.single().emoji)
        assertEquals("❤️", viewers.viewers[0].reaction)
        assertNull(viewers.viewers[1].reaction)
        assertTrue(seenRequests.any { it.url.queryParameter("limit") == "25" })

        assertEquals("🔥", client.setReaction("tok", "s1", "🔥").getOrThrow())
        assertTrue(client.setReaction("tok", "s1", "bad").isFailure)
        assertNull(client.removeReaction("tok", "s1").getOrThrow())
        assertEquals(
            StoryValidationError.INVALID_REACTION,
            mapStoryError(ApiException(ApiFailureKind.HTTP, statusCode = 400, serverCode = "STORY_INVALID_REACTION")),
        )
    }

    @Test
    fun `uploads deletes downloads and decodes voice stories with same-origin bearer guard`() = runTest {
        val seenRequests = mutableListOf<Request>()
        val seenStreamRequests = mutableListOf<Request>()
        val voiceUrl = "https://api.example.com/api/files/story-voice/story_voice_u1_abcd1234.m4a"
        val crossOriginUrl = "https://cdn.other.example/audio/clip.m4a"
        val client = HttpStoryApiClient(
            baseUrl = { "https://api.example.com/" },
            execute = { req ->
                seenRequests += req
                when {
                    req.method == "POST" && req.url.encodedPath == "/api/stories/voices" -> Result.success(
                        """
                        {
                          "status": "ok",
                          "voiceUrl": "$voiceUrl",
                          "filename": "story_voice_u1_abcd1234.m4a",
                          "durationMs": 6500,
                          "sizeBytes": 1234
                        }
                        """.trimIndent(),
                    )
                    req.method == "DELETE" && req.url.encodedPath == "/api/stories/voices/story_voice_u1_abcd1234.m4a" -> Result.success("")
                    req.method == "POST" && req.url.encodedPath == "/api/stories" -> Result.success(
                        """
                        {
                          "id": "voice_1",
                          "authorId": "u1",
                          "authorName": "Alice",
                          "text": "",
                          "caption": "Voice note",
                          "backgroundPresetId": "sunset",
                          "privacy": "CLOSE_FRIENDS",
                          "createdAtMs": 100,
                          "expiresAtMs": 900,
                          "viewed": false,
                          "viewCount": 0,
                          "mediaType": "VOICE",
                          "voiceUrl": "$voiceUrl",
                          "mediaDurationMs": 6500
                        }
                        """.trimIndent(),
                    )
                    else -> Result.failure(IllegalStateException("unexpected ${req.method} ${req.url}"))
                }
            },
            executeStreaming = { req ->
                seenStreamRequests += req
                when (req.url.toString()) {
                    voiceUrl -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("m4a-bytes".toByteArray().toResponseBody("audio/mp4".toMediaType()))
                        .build()
                    crossOriginUrl -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(403)
                        .message("Forbidden")
                        .body("""{"error":"forbidden","code":"STORY_FORBIDDEN"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("""{"error":"missing","code":"STORY_NOT_FOUND"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            },
        )

        val uploaded = client.uploadStoryVoice("tok", "AAAA", 6500L).getOrThrow()
        assertEquals(voiceUrl, uploaded.voiceUrl)
        assertEquals("story_voice_u1_abcd1234.m4a", uploaded.filename)
        assertEquals(6500L, uploaded.durationMs)

        val created = client.createStory(
            token = "tok",
            text = "",
            caption = "Voice note",
            backgroundPresetId = "sunset",
            privacy = StoryPrivacy.CLOSE_FRIENDS,
            ttlHours = 24,
            voiceUrl = uploaded.voiceUrl,
        ).getOrThrow()
        assertEquals(StoryMediaType.VOICE, created.mediaType)
        assertEquals(voiceUrl, created.voiceUrl)
        assertEquals(6500L, created.mediaDurationMs)
        assertTrue(client.deleteStoryVoice("tok", uploaded.filename).isSuccess)

        val tempDir = Files.createTempDirectory("story_voice_api_test").toFile()
        try {
            val sameOriginTarget = File(tempDir, "same.m4a")
            assertTrue(client.downloadStoryVoice("tok", voiceUrl, sameOriginTarget).isSuccess)
            assertEquals("m4a-bytes", sameOriginTarget.readText())
            assertEquals("Bearer tok", seenStreamRequests[0].header("Authorization"))

            val crossOriginTarget = File(tempDir, "cross.m4a")
            val crossFailure = client.downloadStoryVoice("tok", crossOriginUrl, crossOriginTarget)
            assertTrue(crossFailure.isFailure)
            assertEquals(null, seenStreamRequests[1].header("Authorization"))
            assertEquals(StoryValidationError.FORBIDDEN, mapStoryError(crossFailure.exceptionOrNull()))
            assertTrue(!crossOriginTarget.exists())
        } finally {
            tempDir.deleteRecursively()
        }

        assertEquals(
            StoryValidationError.INVALID_VOICE,
            mapStoryError(ApiException(ApiFailureKind.HTTP, statusCode = 400, serverCode = "STORY_INVALID_VOICE")),
        )
        assertEquals(
            StoryValidationError.VOICE_CONFLICT,
            mapStoryError(ApiException(ApiFailureKind.HTTP, statusCode = 409, serverCode = "STORY_VOICE_CONFLICT")),
        )
        assertEquals(
            StoryValidationError.VOICE_QUOTA_EXCEEDED,
            mapStoryError(ApiException(ApiFailureKind.HTTP, statusCode = 409, serverCode = "STORY_VOICE_QUOTA_EXCEEDED")),
        )
    }

    @Test
    fun `uploads deletes downloads and decodes video stories with same-origin bearer guard`() = runTest {
        val seenRequests = mutableListOf<Request>()
        val seenStreamRequests = mutableListOf<Request>()
        val videoUrl = "https://api.example.com/api/files/story-video/story_video_u1_abcd1234.mp4"
        val crossOriginUrl = "https://cdn.other.example/video/clip.mp4"
        val client = HttpStoryApiClient(
            baseUrl = { "https://api.example.com/" },
            execute = { req ->
                seenRequests += req
                when {
                    req.method == "POST" && req.url.encodedPath == "/api/stories/videos" -> Result.success(
                        """
                        {
                          "status": "ok",
                          "videoUrl": "$videoUrl",
                          "filename": "story_video_u1_abcd1234.mp4",
                          "width": 720,
                          "height": 1280,
                          "durationMs": 7500,
                          "sizeBytes": 12345
                        }
                        """.trimIndent(),
                    )
                    req.method == "DELETE" && req.url.encodedPath == "/api/stories/videos/story_video_u1_abcd1234.mp4" -> Result.success("")
                    req.method == "POST" && req.url.encodedPath == "/api/stories" -> Result.success(
                        """
                        {
                          "id": "video_1",
                          "authorId": "u1",
                          "authorName": "Alice",
                          "text": "",
                          "caption": "Trip clip",
                          "backgroundPresetId": "ocean",
                          "privacy": "CLOSE_FRIENDS",
                          "createdAtMs": 100,
                          "expiresAtMs": 900,
                          "viewed": false,
                          "viewCount": 0,
                          "mediaType": "VIDEO",
                          "videoUrl": "$videoUrl",
                          "mediaWidth": 720,
                          "mediaHeight": 1280,
                          "mediaDurationMs": 7500
                        }
                        """.trimIndent(),
                    )
                    else -> Result.failure(IllegalStateException("unexpected ${req.method} ${req.url}"))
                }
            },
            executeStreaming = { req ->
                seenStreamRequests += req
                when (req.url.toString()) {
                    videoUrl -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("mp4-bytes".toByteArray().toResponseBody("video/mp4".toMediaType()))
                        .build()
                    crossOriginUrl -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(403)
                        .message("Forbidden")
                        .body("""{"error":"forbidden","code":"STORY_FORBIDDEN"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                    else -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("""{"error":"missing","code":"STORY_NOT_FOUND"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
            },
        )

        val tempDir = Files.createTempDirectory("story_video_api_test").toFile()
        try {
            val uploadFile = File(tempDir, "upload.mp4").apply { writeBytes("mp4-upload".toByteArray()) }
            val uploaded = client.uploadStoryVideo("tok", uploadFile, 7500L).getOrThrow()
            assertEquals(videoUrl, uploaded.videoUrl)
            assertEquals("story_video_u1_abcd1234.mp4", uploaded.filename)
            assertEquals(720, uploaded.width)
            assertEquals(1280, uploaded.height)
            assertEquals(7500L, uploaded.durationMs)
            assertEquals("7500", seenRequests.first().url.queryParameter("durationMs"))
            assertEquals("video/mp4", seenRequests.first().body?.contentType()?.toString())

            val created = client.createStory(
                token = "tok",
                text = "",
                caption = "Trip clip",
                backgroundPresetId = "ocean",
                privacy = StoryPrivacy.CLOSE_FRIENDS,
                ttlHours = 24,
                videoUrl = uploaded.videoUrl,
            ).getOrThrow()
            assertEquals(StoryMediaType.VIDEO, created.mediaType)
            assertEquals(videoUrl, created.videoUrl)
            assertEquals(720, created.mediaWidth)
            assertEquals(1280, created.mediaHeight)
            assertEquals(7500L, created.mediaDurationMs)
            assertTrue(client.deleteStoryVideo("tok", uploaded.filename).isSuccess)

            val oversized = File(tempDir, "too_big.mp4").apply { writeBytes(ByteArray(StoryPolicy.MAX_VIDEO_BYTES + 1)) }
            val tooLargeFailure = client.uploadStoryVideo("tok", oversized, 7500L)
            assertTrue(tooLargeFailure.isFailure)
            assertEquals(StoryValidationError.VIDEO_TOO_LARGE, mapStoryError(tooLargeFailure.exceptionOrNull()))

            val sameOriginTarget = File(tempDir, "same.mp4")
            assertTrue(client.downloadStoryVideo("tok", videoUrl, sameOriginTarget).isSuccess)
            assertEquals("mp4-bytes", sameOriginTarget.readText())
            assertEquals("Bearer tok", seenStreamRequests[0].header("Authorization"))

            val crossOriginTarget = File(tempDir, "cross.mp4")
            val crossFailure = client.downloadStoryVideo("tok", crossOriginUrl, crossOriginTarget)
            assertTrue(crossFailure.isFailure)
            assertEquals(null, seenStreamRequests[1].header("Authorization"))
            assertEquals(StoryValidationError.FORBIDDEN, mapStoryError(crossFailure.exceptionOrNull()))
            assertTrue(!crossOriginTarget.exists())
        } finally {
            tempDir.deleteRecursively()
        }

        assertEquals(
            StoryValidationError.INVALID_VIDEO,
            mapStoryError(ApiException(ApiFailureKind.HTTP, statusCode = 400, serverCode = "STORY_INVALID_VIDEO")),
        )
        assertEquals(
            StoryValidationError.VIDEO_CONFLICT,
            mapStoryError(ApiException(ApiFailureKind.HTTP, statusCode = 409, serverCode = "STORY_VIDEO_CONFLICT")),
        )
        assertEquals(
            StoryValidationError.VIDEO_QUOTA_EXCEEDED,
            mapStoryError(ApiException(ApiFailureKind.HTTP, statusCode = 409, serverCode = "STORY_VIDEO_QUOTA_EXCEEDED")),
        )
        assertEquals(
            StoryValidationError.VIDEO_TOO_LARGE,
            mapStoryError(ApiException(ApiFailureKind.HTTP, statusCode = 413, serverCode = "STORY_VIDEO_TOO_LARGE")),
        )
        assertEquals(
            StoryValidationError.VIDEO_TOO_LARGE,
            mapStoryError(ApiException(ApiFailureKind.HTTP, statusCode = 413)),
        )
    }
}
