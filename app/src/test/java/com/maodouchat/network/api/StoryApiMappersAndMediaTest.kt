package com.maodouchat.network.api

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.domain.conversation.StoryMediaType
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryValidationError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StoryApiMappersAndMediaTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `maps unknown server codes to http status fallback and handles blank codes`() {
        fun apiErr(status: Int, code: String? = null) =
            ApiException(kind = ApiFailureKind.HTTP, statusCode = status, serverCode = code)

        assertEquals(StoryValidationError.FORBIDDEN, mapStoryError(apiErr(403, "UNKNOWN")))
        assertEquals(StoryValidationError.NOT_FOUND, mapStoryError(apiErr(404, null)))
        assertEquals(StoryValidationError.LIMIT_REACHED, mapStoryError(apiErr(409, "OTHER")))
        assertEquals(StoryValidationError.RATE_LIMITED, mapStoryError(apiErr(429, null)))
        assertEquals(StoryValidationError.MAINTENANCE, mapStoryError(apiErr(503, null)))
        assertEquals(StoryValidationError.NETWORK_ERROR, mapStoryError(apiErr(500, "BOOM")))
        assertEquals(StoryValidationError.NETWORK_ERROR, mapStoryError(null))
    }

    @Test
    fun `maps report errors accurately without falling back to generic story codes`() {
        fun apiErr(status: Int, message: String? = null, code: String? = null) =
            ApiException(kind = ApiFailureKind.HTTP, statusCode = status, serverMessage = message, serverCode = code)

        assertEquals(StoryValidationError.REPORT_DISABLED, mapStoryReportError(apiErr(403, "block_report_disabled")))
        assertEquals(StoryValidationError.FORBIDDEN, mapStoryReportError(apiErr(403, "other")))
        assertEquals(StoryValidationError.RATE_LIMITED, mapStoryReportError(apiErr(429, "举报过于频繁")))
        assertEquals(StoryValidationError.RATE_LIMITED, mapStoryReportError(apiErr(400, null, "RATE_LIMITED")))
        assertEquals(StoryValidationError.MAINTENANCE, mapStoryReportError(apiErr(503, null)))
        assertEquals(StoryValidationError.NOT_FOUND, mapStoryReportError(apiErr(400, "限时动态不存在或已过期")))
        assertEquals(StoryValidationError.NOT_FOUND, mapStoryReportError(apiErr(404, null)))
        assertEquals(StoryValidationError.FORBIDDEN, mapStoryReportError(apiErr(400, "无权举报该限时动态")))
        assertEquals(StoryValidationError.FORBIDDEN, mapStoryReportError(apiErr(400, "不能举报自己的限时动态")))
        assertEquals(StoryValidationError.REPORT_FAILED, mapStoryReportError(apiErr(400, "请选择举报原因")))
        assertEquals(StoryValidationError.NETWORK_ERROR, mapStoryReportError(apiErr(500, "BOOM")))
        assertEquals(StoryValidationError.NETWORK_ERROR, mapStoryReportError(IllegalStateException("offline")))
    }

    @Test
    fun `parseStoryHttpError handles standard json code-only json retry-after and suppresses raw body`() {
        val req = Request.Builder().url("https://api.example.com/api/files/story-voice/a.m4a").build()
        fun resp(code: Int, retryAfter: String? = null) = Response.Builder()
            .request(req)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("Err")
            .apply { if (retryAfter != null) header("Retry-After", retryAfter) }
            .build()

        val standard = parseStoryHttpError(
            resp(429, retryAfter = "15"),
            """{"error":"slow down","code":"RATE_LIMITED"}""",
        )
        assertEquals(429, standard.statusCode)
        assertEquals("slow down", standard.serverMessage)
        assertEquals("RATE_LIMITED", standard.serverCode)
        assertEquals(15L, standard.retryAfterSeconds)

        val codeOnly = parseStoryHttpError(resp(403), """{"code":"STORY_FORBIDDEN"}""")
        assertNull(codeOnly.serverMessage)
        assertEquals("STORY_FORBIDDEN", codeOnly.serverCode)

        val blankFields = parseStoryHttpError(resp(400), """{"error":"   ","code":""}""")
        assertNull(blankFields.serverMessage)
        assertNull(blankFields.serverCode)

        val rawHtml = parseStoryHttpError(resp(502), "<html>secret internal stack</html>")
        assertNull(rawHtml.serverMessage)
        assertNull(rawHtml.serverCode)
    }

    @Test
    fun `validates safe story media filenames strictly`() {
        assertTrue(isSafeStoryMediaFilename("story_u1_abcd1234.jpg"))
        assertTrue(isSafeStoryMediaFilename("story_voice_u1_abcd1234.m4a"))
        listOf("", "../evil.jpg", "a/b.jpg", "a\\b.jpg", "bad\n.jpg", "bad\u0000.m4a").forEach { unsafe ->
            assertFalse("expected unsafe: $unsafe", isSafeStoryMediaFilename(unsafe))
        }
    }

    @Test
    fun `rejects invalid upload responses including backslash filenames`() {
        val imageDto = UploadStoryImageDto(
            imageUrl = "https://api.example.com/api/files/story-image/a.jpg",
            filename = "sub\\a.jpg",
            width = -1,
            height = 10,
            sizeBytes = -5,
        )
        assertThrowsSerialization { imageDto.toUploadedImage() }

        val validImage = imageDto.copy(filename = "a.jpg").toUploadedImage()
        assertEquals(0, validImage.width)
        assertEquals(0L, validImage.sizeBytes)

        val voiceDto = UploadStoryVoiceDto(
            voiceUrl = "https://api.example.com/api/files/story-voice/a.m4a",
            filename = "sub\\a.m4a",
            durationMs = 2_000L,
            sizeBytes = -1L,
        )
        assertThrowsSerialization { voiceDto.toUploadedVoice() }
        assertThrowsSerialization { voiceDto.copy(filename = "a.m4a", durationMs = 100L).toUploadedVoice() }
        assertEquals(0L, voiceDto.copy(filename = "a.m4a").toUploadedVoice().sizeBytes)
    }

    @Test
    fun `decodes story media precedence bounds viewers and friend ids`() {
        val imgUrl = "https://api.example.com/api/files/story-image/a.jpg"
        val voiceUrl = "https://api.example.com/api/files/story-voice/a.m4a"
        val voicePreferred = StoryItemDto(
            id = "s1",
            authorId = "u1",
            authorName = " ",
            privacy = "UNKNOWN_PRIVACY",
            mediaType = "VOICE",
            imageUrl = imgUrl,
            voiceUrl = voiceUrl,
            mediaDurationMs = StoryPolicy.MAX_VOICE_DURATION_MS + 1L,
            viewCount = -2,
            reactionCount = -1,
            myReaction = "invalid",
        ).toDomainOrNull()!!
        assertEquals(StoryMediaType.VOICE, voicePreferred.mediaType)
        assertNull(voicePreferred.imageUrl)
        assertEquals(voiceUrl, voicePreferred.voiceUrl)
        assertNull(voicePreferred.mediaDurationMs)
        assertEquals("u1", voicePreferred.authorName)
        assertEquals(StoryPrivacy.CONTACTS, voicePreferred.privacy)
        assertNull(voicePreferred.viewCount)
        assertNull(voicePreferred.reactionCount)
        assertNull(voicePreferred.myReaction)

        val badDimensions = StoryItemDto(
            id = "s2",
            authorId = "u1",
            imageUrl = imgUrl,
            mediaWidth = 0,
            mediaHeight = 500,
        ).toDomainOrNull()!!
        assertNull(badDimensions.mediaWidth)
        assertNull(badDimensions.mediaHeight)

        assertNull(StoryItemDto(id = "s3", authorId = "u1", text = "   ").toDomainOrNull())

        val feed = StoriesFeedDto(
            stories = listOf(StoryItemDto(id = "s1", authorId = "u1", text = "hi", viewed = true)),
            viewedStoryIds = listOf(" ", "s0", "s0"),
            serverTimeMs = 999L,
        ).toDomain()
        assertEquals(setOf("s0", "s1"), feed.data.viewedStoryIds)
        assertEquals(999L, feed.serverTimeMs)

        val viewers = StoryViewersDto(
            storyId = " ",
            viewCount = -1,
            reactionCount = -5,
            reactionCounts = listOf(
                StoryReactionSummaryDto(emoji = "🔥", count = 0),
                StoryReactionSummaryDto(emoji = "❤️", count = 2),
            ),
            viewers = listOf(
                StoryViewerDto(userId = " ", name = "Ghost"),
                StoryViewerDto(userId = "u2", name = " ", viewedAtMs = -10L, reactedAtMs = 0L),
            ),
        ).toDomain(fallbackStoryId = "fallback")
        assertEquals("fallback", viewers.storyId)
        assertEquals(0, viewers.viewCount)
        assertEquals(0, viewers.reactionCount)
        assertEquals(listOf("❤️"), viewers.reactionCounts.map { it.emoji })
        assertEquals(1, viewers.viewers.size)
        assertEquals("u2", viewers.viewers[0].name)
        assertEquals(0L, viewers.viewers[0].viewedAtMs)
        assertNull(viewers.viewers[0].reactedAtMs)

        assertEquals(listOf("u1", "u2"), normalizeStoryFriendIds(listOf(" u1 ", "", "u1", "u2")))
    }

    @Test
    fun `transport enforces blank baseUrl encoding limits ack checks and cancellation`() = runTest {
        val blankClient = HttpStoryApiClient(
            baseUrl = { "   " },
            execute = { error("must not run") },
        )
        val blankResult = blankClient.listStories("tok")
        assertEquals("blank baseUrl", blankResult.exceptionOrNull()?.message)

        val seen = mutableListOf<Request>()
        val client = HttpStoryApiClient(
            baseUrl = { "https://api.example.com/" },
            execute = { req ->
                seen += req
                when {
                    req.url.encodedPath == "/api/stories/a+b/view" -> Result.success("""{"ok":true,"viewed":false}""")
                    req.url.encodedPath == "/api/stories/a+b" && req.method == "DELETE" ->
                        Result.success("""{"ok":true,"deleted":false}""")
                    req.url.encodedPath == "/api/stories/s1/viewers" ->
                        Result.success("""{"storyId":"s1"}""")
                    req.url.encodedPath == "/api/stories/s1/reaction" ->
                        Result.success("""{"ok":false}""")
                    req.url.encodedPath == "/api/stories/voices" -> {
                        val buffer = Buffer()
                        req.body!!.writeTo(buffer)
                        val payload = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
                        val sentDuration = payload["durationMs"]?.jsonPrimitive?.longOrNull ?: 0L
                        assertEquals(0L, sentDuration)
                        Result.success(
                            """{"status":"ok","voiceUrl":"https://api.example.com/api/files/story-voice/a.m4a","filename":"a.m4a","durationMs":1000,"sizeBytes":10}""",
                        )
                    }
                    else -> Result.failure(IllegalStateException("unexpected ${req.method} ${req.url}"))
                }
            },
        )

        assertTrue(client.deleteStory("tok", "   ").isFailure)
        assertTrue(client.deleteStoryImage("tok", "dir\\evil.jpg").isFailure)
        assertTrue(client.deleteStoryVoice("tok", "dir/evil.m4a").isFailure)
        assertFalse(client.markViewed("tok", "a b").getOrThrow())
        assertFalse(client.deleteStory("tok", "a b").getOrThrow())
        assertEquals("s1", client.listStoryViewers("tok", "s1", limit = 0).getOrThrow().storyId)
        assertEquals("1", seen.last().url.queryParameter("limit"))
        assertEquals("s1", client.listStoryViewers("tok", "s1", limit = 999).getOrThrow().storyId)
        assertEquals(StoryPolicy.MAX_VIEWERS_LIST_LIMIT.toString(), seen.last().url.queryParameter("limit"))
        assertTrue(client.setReaction("tok", "s1", "❤️").isFailure)
        assertTrue(client.removeReaction("tok", "s1").isFailure)
        assertEquals(1000L, client.uploadStoryVoice("tok", "AAAA", -500L).getOrThrow().durationMs)

        val cancelClient = HttpStoryApiClient(
            baseUrl = { "https://api.example.com" },
            execute = { throw CancellationException("stop") },
        )
        var cancelled = false
        try {
            cancelClient.listStories("tok")
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    @Test
    fun `downloadStoryVoice rejects unsafe urls preserves target on error and suppresses raw body`() = runTest {
        var streamingCalls = 0
        val target = File(tempFolder.root, "voice.m4a").apply { writeText("existing") }
        val client = HttpStoryApiClient(
            baseUrl = { "https://api.example.com" },
            executeStreaming = { req ->
                streamingCalls += 1
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(502)
                    .message("Bad Gateway")
                    .body("<html>raw proxy leak</html>".toResponseBody("text/html".toMediaType()))
                    .build()
            },
        )

        val badUrlResult = client.downloadStoryVoice("tok", "file:///etc/passwd", target)
        assertEquals(0, streamingCalls)
        assertEquals(StoryValidationError.INVALID_VOICE, mapStoryError(badUrlResult.exceptionOrNull()))

        val httpErrResult = client.downloadStoryVoice(
            "tok",
            "https://api.example.com/api/files/story-voice/a.m4a",
            target,
        )
        assertEquals(1, streamingCalls)
        val apiError = httpErrResult.exceptionOrNull() as ApiException
        assertEquals(502, apiError.statusCode)
        assertNull(apiError.serverMessage)
        assertEquals("existing", target.readText())
    }

    private fun assertThrowsSerialization(block: () -> Unit) {
        try {
            block()
            throw AssertionError("expected SerializationException")
        } catch (_: SerializationException) {
            // expected
        }
    }
}
