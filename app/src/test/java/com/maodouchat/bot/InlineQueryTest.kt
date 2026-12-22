package com.maodouchat.bot

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.BotCommandItem
import com.maodouchat.network.api.InlineQueryApi
import com.maodouchat.network.api.InlineQueryApiClient
import com.maodouchat.network.api.InlineQueryError
import com.maodouchat.network.api.InlineQueryOutcome
import com.maodouchat.network.api.InlineQueryPollOutcome
import com.maodouchat.network.api.InlineQueryResultItem
import com.maodouchat.ui.screen.chatdetail.InlineBotOption
import com.maodouchat.ui.screen.chatdetail.InlineQueryController
import com.maodouchat.ui.screen.chatdetail.InlineQueryPhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class InlineQueryTest {

    private class FakeInlineQueryApi(
        var onStart: suspend (token: String, chatId: String, botId: String, query: String) -> InlineQueryOutcome<String> = { _, _, _, _ ->
            InlineQueryOutcome.Success("iq_test_1")
        },
        var onPoll: suspend (token: String, chatId: String, inlineQueryId: String) -> InlineQueryOutcome<InlineQueryPollOutcome> = { _, _, _ ->
            InlineQueryOutcome.Success(InlineQueryPollOutcome.Pending)
        },
    ) : InlineQueryApi {
        val startCalls = mutableListOf<Triple<String, String, String>>()
        val pollCalls = mutableListOf<Pair<String, String>>()

        override suspend fun startInlineQuery(
            token: String,
            chatId: String,
            botId: String,
            query: String,
        ): InlineQueryOutcome<String> {
            startCalls += Triple(chatId, botId, query)
            return onStart(token, chatId, botId, query)
        }

        override suspend fun pollInlineQuery(
            token: String,
            chatId: String,
            inlineQueryId: String,
        ): InlineQueryOutcome<InlineQueryPollOutcome> {
            pollCalls += chatId to inlineQueryId
            return onPoll(token, chatId, inlineQueryId)
        }
    }

    @Test
    fun `debounce sends only one request with latest query`() = runTest {
        val items = listOf(
            InlineQueryResultItem(id = "r1", title = "Result", inputMessageText = "hello world"),
        )
        val api = FakeInlineQueryApi(
            onPoll = { _, _, _ -> InlineQueryOutcome.Success(InlineQueryPollOutcome.Ready(items)) },
        )
        val controller = InlineQueryController(
            chatId = "chat_1",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
            debounceMs = 300L,
            pollIntervalMs = 300L,
            maxPollAttempts = 10,
        )

        controller.onBotInputChange("bot_1")
        advanceTimeBy(100L)
        controller.onQueryChange("h")
        advanceTimeBy(100L)
        controller.onQueryChange("he")
        advanceTimeBy(100L)
        controller.onQueryChange("hello")
        runCurrent()

        // Debounce window not finished yet
        assertEquals(0, api.startCalls.size)

        advanceTimeBy(300L)
        runCurrent()

        assertEquals(listOf(Triple("chat_1", "bot_1", "hello")), api.startCalls)
        assertEquals(1, api.pollCalls.size)
        val phase = controller.state.value.phase
        assertTrue(phase is InlineQueryPhase.Ready)
        assertEquals(items, (phase as InlineQueryPhase.Ready).results)
    }

    @Test
    fun `poll transitions from pending to ready with immutable snapshot`() = runTest {
        var pollIndex = 0
        val mutableResults = mutableListOf(
            InlineQueryResultItem(id = "r1", title = "Item 1", description = "Desc 1", inputMessageText = "msg 1"),
        )
        val api = FakeInlineQueryApi(
            onPoll = { _, _, _ ->
                pollIndex++
                if (pollIndex < 3) {
                    InlineQueryOutcome.Success(InlineQueryPollOutcome.Pending)
                } else {
                    InlineQueryOutcome.Success(InlineQueryPollOutcome.Ready(mutableResults))
                }
            },
        )
        val controller = InlineQueryController(
            chatId = "chat_1",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
            debounceMs = 300L,
            pollIntervalMs = 300L,
            maxPollAttempts = 10,
        )

        controller.onBotInputChange("bot_1")
        advanceTimeBy(300L)
        runCurrent()
        assertEquals(InlineQueryPhase.Loading, controller.state.value.phase)
        assertEquals(1, api.pollCalls.size)

        advanceTimeBy(300L)
        runCurrent()
        assertEquals(InlineQueryPhase.Loading, controller.state.value.phase)
        assertEquals(2, api.pollCalls.size)

        advanceTimeBy(300L)
        runCurrent()
        assertEquals(3, api.pollCalls.size)
        val ready = controller.state.value.phase as InlineQueryPhase.Ready
        assertEquals(1, ready.results.size)
        // Mutating the source list must not affect the exposed snapshot.
        mutableResults.add(InlineQueryResultItem(id = "r2", title = "Item 2", inputMessageText = "msg 2"))
        assertEquals(1, ready.results.size)
    }

    @Test
    fun `poll timeout enters timeout state after max attempts`() = runTest {
        val api = FakeInlineQueryApi(
            onPoll = { _, _, _ -> InlineQueryOutcome.Success(InlineQueryPollOutcome.Pending) },
        )
        val controller = InlineQueryController(
            chatId = "chat_1",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
            debounceMs = 300L,
            pollIntervalMs = 300L,
            maxPollAttempts = 10,
        )

        controller.onBotInputChange("bot_1")
        advanceTimeBy(300L)
        runCurrent()
        repeat(9) {
            advanceTimeBy(300L)
            runCurrent()
        }

        assertEquals(10, api.pollCalls.size)
        assertEquals(InlineQueryPhase.Timeout, controller.state.value.phase)
    }

    @Test
    fun `new query cancels old poll and ignores stale response`() = runTest {
        val firstPoll = CompletableDeferred<InlineQueryOutcome<InlineQueryPollOutcome>>()
        val api = FakeInlineQueryApi(
            onStart = { _, _, _, query -> InlineQueryOutcome.Success("iq_$query") },
            onPoll = { _, _, id ->
                if (id == "iq_old") {
                    firstPoll.await()
                } else {
                    InlineQueryOutcome.Success(
                        InlineQueryPollOutcome.Ready(
                            listOf(InlineQueryResultItem(id = "new_1", title = "New", inputMessageText = "new text"))
                        )
                    )
                }
            },
        )
        val controller = InlineQueryController(
            chatId = "chat_1",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
            debounceMs = 300L,
            pollIntervalMs = 300L,
            maxPollAttempts = 10,
        )

        controller.onBotInputChange("bot_1")
        controller.onQueryChange("old")
        advanceTimeBy(300L)
        runCurrent()
        assertEquals(listOf("chat_1" to "iq_old"), api.pollCalls)

        // Trigger a superseding query while the old poll is still suspended
        controller.onQueryChange("new")
        advanceTimeBy(300L)
        runCurrent()

        // Complete the old poll late — must not overwrite the newer Ready state
        firstPoll.complete(
            InlineQueryOutcome.Success(
                InlineQueryPollOutcome.Ready(
                    listOf(InlineQueryResultItem(id = "old_1", title = "Old", inputMessageText = "old text"))
                )
            )
        )
        runCurrent()

        val ready = controller.state.value.phase as InlineQueryPhase.Ready
        assertEquals("new text", ready.results.single().inputMessageText)
    }

    @Test
    fun `http 403 and 404 and network errors map to expected error states`() = runTest {
        val capturedRequests = mutableListOf<Request>()
        var nextResult: Result<String> = Result.success("""{"ok":true,"inlineQueryId":"iq_1"}""")
        val client = InlineQueryApiClient(
            baseUrl = { "https://example.test" },
            execute = { req ->
                capturedRequests += req
                nextResult
            },
        )

        // POST 403 non-member -> Forbidden
        nextResult = Result.failure(ApiException(ApiFailureKind.HTTP, statusCode = 403, serverMessage = "无权访问该聊天"))
        val startForbidden = client.startInlineQuery("tok", "chat/1", "bot_1", "hi")
        assertTrue(startForbidden is InlineQueryOutcome.Failure)
        assertTrue((startForbidden as InlineQueryOutcome.Failure).error is InlineQueryError.Forbidden)
        assertTrue(capturedRequests.last().url.encodedPath == "/api/chats/chat%2F1/inline-query")
        assertEquals("Bearer tok", capturedRequests.last().header("Authorization"))

        // POST 403 bot disabled -> BotDisabled
        nextResult = Result.failure(ApiException(ApiFailureKind.HTTP, statusCode = 403, serverMessage = "bot disabled"))
        val startDisabled = client.startInlineQuery("tok", "chat_1", "bot_1", "hi")
        assertTrue((startDisabled as InlineQueryOutcome.Failure).error is InlineQueryError.BotDisabled)

        // POST 404 bot not found -> BotNotFound
        nextResult = Result.failure(ApiException(ApiFailureKind.HTTP, statusCode = 404, serverMessage = "bot not found"))
        val startNotFound = client.startInlineQuery("tok", "chat_1", "bot_missing", "hi")
        assertTrue((startNotFound as InlineQueryOutcome.Failure).error is InlineQueryError.BotNotFound)

        // POST 429 -> RateLimited
        nextResult = Result.failure(
            ApiException(ApiFailureKind.HTTP, statusCode = 429, serverMessage = "too many", retryAfterSeconds = 12L)
        )
        val startRateLimited = client.startInlineQuery("tok", "chat_1", "bot_1", "hi")
        val rl = (startRateLimited as InlineQueryOutcome.Failure).error as InlineQueryError.RateLimited
        assertEquals(12L, rl.retryAfterSeconds)

        // POST 400 -> BadRequest
        nextResult = Result.failure(ApiException(ApiFailureKind.HTTP, statusCode = 400, serverMessage = "query too long"))
        val startBadReq = client.startInlineQuery("tok", "chat_1", "bot_1", "x")
        assertTrue((startBadReq as InlineQueryOutcome.Failure).error is InlineQueryError.BadRequest)

        // GET 404 -> QueryExpired
        nextResult = Result.failure(ApiException(ApiFailureKind.HTTP, statusCode = 404, serverMessage = "inline query not found"))
        val pollExpired = client.pollInlineQuery("tok", "chat_1", "iq_expired")
        assertTrue((pollExpired as InlineQueryOutcome.Failure).error is InlineQueryError.QueryExpired)

        // GET 403 -> Forbidden
        nextResult = Result.failure(ApiException(ApiFailureKind.HTTP, statusCode = 403, serverMessage = "forbidden"))
        val pollForbidden = client.pollInlineQuery("tok", "chat_1", "iq_other")
        assertTrue((pollForbidden as InlineQueryOutcome.Failure).error is InlineQueryError.Forbidden)

        // IOException -> Network (preserving cause)
        val io = IOException("boom")
        nextResult = Result.failure(io)
        val netErr = (client.pollInlineQuery("tok", "chat_1", "iq_1") as InlineQueryOutcome.Failure).error
        assertTrue(netErr is InlineQueryError.Network)
        assertEquals(io, (netErr as InlineQueryError.Network).cause)

        // Controller surfaces client error into InlineQueryPhase.Error
        val controller = InlineQueryController(
            chatId = "chat_1",
            api = client,
            tokenProvider = { "tok" },
            scope = this,
        )
        nextResult = Result.failure(ApiException(ApiFailureKind.HTTP, statusCode = 404, serverMessage = "bot not found"))
        controller.onBotInputChange("bot_missing")
        advanceTimeBy(300L)
        runCurrent()
        val phase = controller.state.value.phase
        assertTrue(phase is InlineQueryPhase.Error)
        assertTrue((phase as InlineQueryPhase.Error).error is InlineQueryError.BotNotFound)
    }

    @Test
    fun `clicking result invokes send callback with inputMessageText`() = runTest {
        val sent = mutableListOf<String>()
        val api = FakeInlineQueryApi()
        val controller = InlineQueryController(
            chatId = "chat_1",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
        )

        val valid = InlineQueryResultItem(
            id = "r1",
            title = "Weather",
            description = "Beijing sunny",
            inputMessageText = "Weather: Beijing 22C",
        )
        val blank = InlineQueryResultItem(id = "r2", title = "Empty", inputMessageText = "   ")

        controller.selectResult(blank) { sent += it }
        assertTrue(sent.isEmpty())

        controller.selectResult(valid) { sent += it }
        assertEquals(listOf("Weather: Beijing 22C"), sent)
    }

    @Test
    fun `resolves bot username and retries immediately after error`() = runTest {
        var shouldFail = true
        val api = FakeInlineQueryApi(
            onStart = { _, _, _, _ ->
                if (shouldFail) {
                    InlineQueryOutcome.Failure(InlineQueryError.RateLimited())
                } else {
                    InlineQueryOutcome.Success("iq_retry")
                }
            },
            onPoll = { _, _, _ -> InlineQueryOutcome.Success(InlineQueryPollOutcome.Ready(emptyList())) },
        )
        val known = InlineQueryController.botsFromCommands(
            listOf(
                BotCommandItem("bot_42", "helper_bot", "Helper", "help", "Help cmd"),
                BotCommandItem("bot_42", "helper_bot", "Helper", "ping", "Ping cmd"),
            )
        )
        assertEquals(listOf(InlineBotOption("bot_42", "helper_bot", "Helper")), known)
        assertEquals("bot_42", InlineQueryController.resolveBotId("@Helper_Bot", known))
        assertEquals("bot_custom", InlineQueryController.resolveBotId("bot_custom", known))
        assertNull(InlineQueryController.resolveBotId("   ", known))

        val controller = InlineQueryController(
            chatId = "chat_1",
            api = api,
            tokenProvider = { "tok_1" },
            scope = this,
            knownBots = known,
        )
        controller.onBotInputChange("@helper_bot")
        advanceTimeBy(300L)
        runCurrent()
        assertEquals(Triple("chat_1", "bot_42", ""), api.startCalls.single())
        assertTrue(controller.state.value.phase is InlineQueryPhase.Error)

        // Retry fires immediately without waiting for debounce
        shouldFail = false
        controller.retry()
        runCurrent()
        assertEquals(2, api.startCalls.size)
        assertEquals(InlineQueryPhase.Empty, controller.state.value.phase)
    }

    @Test(expected = CancellationException::class)
    fun `api client rethrows cancellation exception`() = runTest {
        val client = InlineQueryApiClient(
            baseUrl = { "https://example.test" },
            execute = { throw CancellationException("cancelled") },
        )
        client.startInlineQuery("tok", "chat_1", "bot_1", "hi")
    }
}
