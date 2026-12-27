package com.maodouchat.network

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.domain.conversation.StoryBackgroundPreset
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.network.api.HttpStoryApiClient
import com.maodouchat.network.api.mapStoryError
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
        assertEquals(StoryValidationError.LIMIT_REACHED, mapStoryError(apiErr(409, "STORY_LIMIT_REACHED")))
        assertEquals(StoryValidationError.NOT_FOUND, mapStoryError(apiErr(404, "STORY_NOT_FOUND")))
        assertEquals(StoryValidationError.FORBIDDEN, mapStoryError(apiErr(403, "STORY_FORBIDDEN")))
        assertEquals(StoryValidationError.RATE_LIMITED, mapStoryError(apiErr(429, "RATE_LIMITED")))
        assertEquals(StoryValidationError.MAINTENANCE, mapStoryError(apiErr(503, "MAINTENANCE")))
        assertEquals(StoryValidationError.NETWORK_ERROR, mapStoryError(IllegalStateException("offline")))
    }
}
