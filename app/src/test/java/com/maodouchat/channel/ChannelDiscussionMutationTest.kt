package com.maodouchat.channel

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.ChatDto
import com.maodouchat.data.repository.ChannelSettingsRepository
import com.maodouchat.domain.groups.ChannelDiscussionCandidate
import com.maodouchat.network.api.ChannelDiscussionApi
import com.maodouchat.network.api.HttpChannelDiscussionApiClient
import com.maodouchat.network.api.parseBoundDiscussionResponse
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ChannelDiscussionMutationTest {

    @Test
    fun `parseBoundDiscussionResponse requires ok true and non-blank ids`() {
        val bound = assertNotNull(
            parseBoundDiscussionResponse("""{"ok":true,"channelId":"ch_1","groupId":"grp_1"}"""),
        )
        assertEquals("ch_1", bound.channelId)
        assertEquals("grp_1", bound.groupId)
        assertTrue(bound.isBound)

        assertNull(parseBoundDiscussionResponse("""{"ok":false,"channelId":"ch_1","groupId":"grp_1"}"""))
        assertNull(parseBoundDiscussionResponse("""{"ok":true,"channelId":"ch_1","groupId":""}"""))
        assertNull(parseBoundDiscussionResponse("""{"ok":true,"channelId":"ch_1","groupId":null}"""))
        assertNull(parseBoundDiscussionResponse("bad"))
    }

    @Test
    fun `bindBinding sends PUT with bearer token and groupId payload`() = runTest {
        var captured: Request? = null
        val client = HttpChannelDiscussionApiClient(
            baseUrl = { "https://chat.mdou.me/" },
            execute = { req ->
                captured = req
                Result.success("""{"ok":true,"channelId":"ch_1","groupId":"grp_2"}""")
            },
        )

        val result = client.bindBinding(token = "jwt-1", channelId = "ch_1", groupId = " grp_2 ")
        assertTrue(result.isSuccess)
        assertEquals(ChannelDiscussionApi.Binding("ch_1", "grp_2"), result.getOrNull())

        val req = assertNotNull(captured)
        assertEquals("PUT", req.method)
        assertEquals("https://chat.mdou.me/api/channels/ch_1/discussion-group", req.url.toString())
        assertEquals("Bearer jwt-1", req.header("Authorization"))
        val buffer = Buffer()
        req.body!!.writeTo(buffer)
        assertEquals("""{"groupId":"grp_2"}""", buffer.readUtf8())
    }

    @Test
    fun `bindBinding and unbindBinding preserve server ApiException and validate blank inputs`() = runTest {
        val serverError = ApiException(ApiFailureKind.HTTP, statusCode = 403, serverCode = "CHANNEL_OWNER_REQUIRED")
        var capturedMethod: String? = null
        val client = HttpChannelDiscussionApiClient(
            baseUrl = { "https://chat.mdou.me" },
            execute = { req ->
                capturedMethod = req.method
                Result.failure(serverError)
            },
        )

        val bindFailure = client.bindBinding("tok", "ch_1", "grp_1").exceptionOrNull()
        assertSame(serverError, bindFailure)
        assertEquals("PUT", capturedMethod)

        val unbindFailure = client.unbindBinding("tok", "ch_1").exceptionOrNull()
        assertSame(serverError, unbindFailure)
        assertEquals("DELETE", capturedMethod)

        assertTrue(client.bindBinding("tok", "", "grp_1").isFailure)
        assertTrue(client.bindBinding("tok", "ch_1", "   ").isFailure)
        assertTrue(client.unbindBinding("tok", "").isFailure)
    }

    @Test
    fun `unbindBinding succeeds only when ok is true`() = runTest {
        val okClient = HttpChannelDiscussionApiClient(
            baseUrl = { "https://chat.mdou.me" },
            execute = { Result.success("""{"ok":true,"unbound":true}""") },
        )
        assertTrue(okClient.unbindBinding("tok", "ch_1").isSuccess)

        val badClient = HttpChannelDiscussionApiClient(
            baseUrl = { "https://chat.mdou.me" },
            execute = { Result.success("""{"ok":false,"unbound":false}""") },
        )
        assertTrue(badClient.unbindBinding("tok", "ch_1").isFailure)
    }

    @Test
    fun `ChannelSettingsRepository delegates mutations and filters candidate groups`() = runTest {
        val repo = ChannelSettingsRepository(
            updateUsernameApi = { token, chatId, username ->
                assertEquals("t1", token)
                assertEquals("ch_1", chatId)
                assertEquals("news", username)
                Result.success("news")
            },
            getBindingApi = { _, channelId ->
                Result.success(ChannelDiscussionApi.Binding(channelId, "grp_1"))
            },
            bindBindingApi = { _, channelId, groupId ->
                Result.success(ChannelDiscussionApi.Binding(channelId, groupId))
            },
            unbindBindingApi = { _, _ -> Result.success(Unit) },
            listChatsApi = {
                Result.success(
                    listOf(
                        ChatDto(id = "ch_1", isGroup = true, chatType = "CHANNEL", groupName = "Self"),
                        ChatDto(id = "dm_1", isGroup = false, chatType = "DIRECT"),
                        ChatDto(id = "grp_1", isGroup = true, chatType = "GROUP", groupName = "Discuss"),
                    ),
                )
            },
        )

        assertEquals("news", repo.updateUsername("t1", "ch_1", "news").getOrNull())
        assertEquals("grp_1", repo.getDiscussionBinding("t1", "ch_1").getOrNull()?.groupId)
        assertEquals("grp_2", repo.bindDiscussionGroup("t1", "ch_1", "grp_2").getOrNull()?.groupId)
        assertTrue(repo.unbindDiscussionGroup("t1", "ch_1").isSuccess)
        assertEquals(
            listOf(ChannelDiscussionCandidate("grp_1", "Discuss")),
            repo.listDiscussionCandidates("t1", "ch_1").getOrNull(),
        )
    }
}
