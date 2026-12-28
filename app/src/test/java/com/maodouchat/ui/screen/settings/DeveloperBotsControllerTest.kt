package com.maodouchat.ui.screen.settings

import com.maodouchat.R
import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.ChatDto
import com.maodouchat.data.repository.BotNetworkRepository
import com.maodouchat.domain.messaging.BotUi
import com.maodouchat.domain.messaging.SessionSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeveloperBotsControllerTest {

    private fun botJson(
        id: String,
        name: String = "Bot $id",
        username: String = "bot_$id",
        tokenPrefix: String = "pfx_$id",
        webhookUrl: String = "https://example.invalid/$id",
        enabled: Boolean = true,
        tokenOnce: String = "",
        webAppUrl: String = "",
    ): String = buildString {
        append("""{"id":"$id","name":"$name","username":"$username","tokenPrefix":"$tokenPrefix","webhookUrl":"$webhookUrl","enabled":$enabled""")
        if (tokenOnce.isNotEmpty()) append(""","tokenOnce":"$tokenOnce"""")
        if (webAppUrl.isNotEmpty()) append(""","webAppUrl":"$webAppUrl"""")
        append("}")
    }

    private fun chatDto(id: String): ChatDto = ChatDto(
        id = id,
        chatType = "DIRECT",
    )

    private fun runControllerTest(
        block: suspend TestScope.(
            controllerScope: CoroutineScope,
            dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        ) -> Unit,
    ) {
        val dispatcher = StandardTestDispatcher()
        runTest(dispatcher) {
            val controllerScope = CoroutineScope(dispatcher + SupervisorJob())
            try {
                block(controllerScope, dispatcher)
            } finally {
                controllerScope.cancel()
            }
        }
    }

    private fun newController(
        scope: CoroutineScope,
        dispatcher: kotlinx.coroutines.CoroutineDispatcher,
        session: () -> SessionSnapshot = { SessionSnapshot("tok-1", "u1") },
        mayContinue: (String, String?, String?) -> Boolean = { expected, token, liveUserId ->
            !token.isNullOrBlank() && expected == liveUserId
        },
        repository: BotNetworkRepository,
    ): DeveloperBotsController = DeveloperBotsController(
        scope = scope,
        repository = repository,
        sessionSnapshot = session,
        mayContinue = mayContinue,
        ioDispatcher = dispatcher,
    )

    @Test
    fun `ensureLoaded fetches once per owner and resets on account switch`() = runControllerTest { controllerScope, dispatcher ->
        var currentSession = SessionSnapshot("tok-1", "u1")
        val seenTokens = mutableListOf<String>()
        val controller = newController(
            scope = controllerScope,
            dispatcher = dispatcher,
            session = { currentSession },
            repository = BotNetworkRepository(
                listBotsApi = { token ->
                    seenTokens += token
                    if (token == "tok-1") {
                        Result.success("[${botJson("b1", tokenOnce = "secret-1")}]")
                    } else {
                        Result.success("[${botJson("b2")}]")
                    }
                },
            ),
        )

        controller.ensureLoaded()
        advanceUntilIdle()
        controller.ensureLoaded()
        advanceUntilIdle()

        assertEquals(listOf("tok-1"), seenTokens)
        assertEquals(listOf("b1"), controller.uiState.value.bots.map { it.id })
        assertFalse(controller.uiState.value.isLoading)

        controller.updateName("Old Draft")
        controller.updateWebhookDraft("b1", "https://draft.invalid")

        currentSession = SessionSnapshot("tok-2", "u2")
        controller.ensureLoaded()
        advanceUntilIdle()

        assertEquals(listOf("tok-1", "tok-2"), seenTokens)
        assertEquals(listOf("b2"), controller.uiState.value.bots.map { it.id })
        assertEquals("", controller.uiState.value.name)
        assertTrue(controller.uiState.value.webhookDrafts.isEmpty())
    }

    @Test
    fun `missing session clears account state and reports load error`() = runControllerTest { controllerScope, dispatcher ->
        var currentSession = SessionSnapshot("tok-1", "u1")
        val controller = newController(
            scope = controllerScope,
            dispatcher = dispatcher,
            session = { currentSession },
            repository = BotNetworkRepository(
                listBotsApi = { Result.success("[${botJson("b1")}]") },
                createBotApi = { _, _, _, _ -> Result.success(botJson("b2", tokenOnce = "once-2")) },
            ),
        )

        controller.ensureLoaded()
        advanceUntilIdle()
        controller.updateName("Helper")
        controller.updateUsername("helper_bot")
        controller.createBot()
        advanceUntilIdle()
        assertEquals("once-2", controller.uiState.value.lastToken)

        currentSession = SessionSnapshot(null, null)
        controller.ensureLoaded()
        advanceUntilIdle()

        val state = controller.uiState.value
        assertTrue(state.bots.isEmpty())
        assertNull(state.lastToken)
        assertNull(state.lastTokenBotId)
        assertFalse(state.isLoading)
        assertEquals(R.string.developer_bots_load_failed, state.error?.fallbackResId)
        assertNull(state.error?.cause)
    }

    @Test
    fun `createBot applies returned bot without extra listBots request`() = runControllerTest { controllerScope, dispatcher ->
        var listCalls = 0
        var capturedName = ""
        var capturedUsername = ""
        var capturedToken = ""
        val controller = newController(
            scope = controllerScope,
            dispatcher = dispatcher,
            repository = BotNetworkRepository(
                listBotsApi = {
                    listCalls += 1
                    Result.success("[${botJson("b1")}]")
                },
                createBotApi = { token, name, username, _ ->
                    capturedToken = token
                    capturedName = name
                    capturedUsername = username
                    Result.success(botJson("b2", name = name, username = username, tokenOnce = "tok-once-2"))
                },
            ),
        )

        controller.ensureLoaded()
        advanceUntilIdle()
        controller.updateName("  Alpha Bot  ")
        controller.updateUsername("Alpha_Bot!@#")
        controller.createBot()
        advanceUntilIdle()

        assertEquals(1, listCalls)
        assertEquals("tok-1", capturedToken)
        assertEquals("Alpha Bot", capturedName)
        assertEquals("alpha_bot", capturedUsername)
        assertEquals(listOf("b2", "b1"), controller.uiState.value.bots.map { it.id })
        assertEquals("tok-once-2", controller.uiState.value.lastToken)
        assertEquals("b2", controller.uiState.value.lastTokenBotId)
        assertEquals("", controller.uiState.value.name)
        assertEquals("", controller.uiState.value.username)
        assertEquals(
            DeveloperBotsFeedback.Message(R.string.developer_bots_created),
            controller.uiState.value.feedback,
        )
    }

    @Test
    fun `createBot falls back to listBots when response omits bot and keeps unlocalized error`() = runControllerTest { controllerScope, dispatcher ->
        var listCalls = 0
        var shouldFail = false
        val controller = newController(
            scope = controllerScope,
            dispatcher = dispatcher,
            repository = BotNetworkRepository(
                listBotsApi = {
                    listCalls += 1
                    Result.success("[${botJson("b1")}]")
                },
                createBotApi = { _, _, _, _ ->
                    if (shouldFail) {
                        Result.failure(
                            ApiException(ApiFailureKind.HTTP, statusCode = 409, serverMessage = "用户名已被占用"),
                        )
                    } else {
                        Result.success("""{"tokenOnce":"tok-fallback"}""")
                    }
                },
            ),
        )

        controller.ensureLoaded()
        advanceUntilIdle()
        controller.updateName("Beta")
        controller.updateUsername("beta")
        controller.createBot()
        advanceUntilIdle()

        assertEquals(2, listCalls)
        assertEquals("tok-fallback", controller.uiState.value.lastToken)
        assertNull(controller.uiState.value.lastTokenBotId)

        shouldFail = true
        controller.updateName("Gamma")
        controller.updateUsername("gamma")
        controller.createBot()
        advanceUntilIdle()

        assertEquals(R.string.developer_bots_create_failed, controller.uiState.value.error?.fallbackResId)
        assertNull(controller.uiState.value.error?.cause)
    }

    @Test
    fun `stale in-flight load cannot overwrite newer mutation`() = runControllerTest { controllerScope, dispatcher ->
        val firstLoad = CompletableDeferred<Result<String>>()
        val controller = newController(
            scope = controllerScope,
            dispatcher = dispatcher,
            repository = BotNetworkRepository(
                listBotsApi = { firstLoad.await() },
                createBotApi = { _, name, username, _ ->
                    Result.success(botJson("b-new", name = name, username = username, tokenOnce = "new-tok"))
                },
            ),
        )

        controller.ensureLoaded()
        testScheduler.runCurrent()
        assertTrue(controller.uiState.value.isLoading)

        controller.updateName("New")
        controller.updateUsername("new_bot")
        controller.createBot()
        advanceUntilIdle()

        firstLoad.complete(Result.success("[${botJson("b-old")}]"))
        advanceUntilIdle()

        assertEquals(listOf("b-new"), controller.uiState.value.bots.map { it.id })
        assertEquals("new-tok", controller.uiState.value.lastToken)
        assertFalse(controller.uiState.value.isLoading)
        assertFalse(controller.uiState.value.isRefreshing)
    }

    @Test
    fun `saveWebhook validates url locally clears saved draft and keeps other drafts`() = runControllerTest { controllerScope, dispatcher ->
        var listCalls = 0
        val capturedUrls = mutableListOf<String?>()
        val controller = newController(
            scope = controllerScope,
            dispatcher = dispatcher,
            repository = BotNetworkRepository(
                listBotsApi = {
                    listCalls += 1
                    Result.success("[${botJson("b1", webhookUrl = "https://old.invalid")},${botJson("b2", webhookUrl = "https://two.invalid")}]")
                },
                setWebhookApi = { _, botId, url ->
                    capturedUrls += url
                    Result.success(botJson(botId, webhookUrl = url.orEmpty()))
                },
            ),
        )

        controller.ensureLoaded()
        advanceUntilIdle()

        controller.updateWebhookDraft("b1", "ftp://bad.invalid")
        controller.saveWebhook("b1")
        assertEquals(R.string.developer_bots_webhook_invalid, controller.uiState.value.error?.fallbackResId)
        assertTrue(capturedUrls.isEmpty())

        controller.updateWebhookDraft("b1", "  https://new.invalid/hook  ")
        controller.updateWebhookDraft("b2", "https://unsaved.invalid/hook")
        controller.saveWebhook("b1")
        advanceUntilIdle()

        assertEquals(1, listCalls)
        assertEquals(listOf<String?>("https://new.invalid/hook"), capturedUrls)
        assertEquals("https://new.invalid/hook", controller.uiState.value.bots.first { it.id == "b1" }.webhookUrl)
        assertNull(controller.uiState.value.webhookDrafts["b1"])
        assertEquals("https://unsaved.invalid/hook", controller.uiState.value.webhookDrafts["b2"])
        assertEquals(
            DeveloperBotsFeedback.Message(R.string.developer_bots_webhook_updated),
            controller.uiState.value.feedback,
        )
    }

    @Test
    fun `rotateToken and toggleBotEnabled update state without extra listBots`() = runControllerTest { controllerScope, dispatcher ->
        var listCalls = 0
        val apiFailure = ApiException(ApiFailureKind.HTTP, statusCode = 429, serverCode = "RATE_LIMITED")
        var failToggle = false
        val controller = newController(
            scope = controllerScope,
            dispatcher = dispatcher,
            repository = BotNetworkRepository(
                listBotsApi = {
                    listCalls += 1
                    Result.success("[${botJson("b1", enabled = true, tokenPrefix = "old_")}]")
                },
                regenerateTokenApi = { _, id ->
                    Result.success(botJson(id, tokenPrefix = "new_", tokenOnce = "rotated-secret"))
                },
                setEnabledApi = { _, id, enabled ->
                    if (failToggle) {
                        Result.failure(apiFailure)
                    } else {
                        Result.success(botJson(id, tokenPrefix = "new_", enabled = enabled))
                    }
                },
            ),
        )

        controller.ensureLoaded()
        advanceUntilIdle()

        controller.rotateToken("b1")
        advanceUntilIdle()
        assertEquals("new_", controller.uiState.value.bots.single().tokenPrefix)
        assertEquals("rotated-secret", controller.uiState.value.lastToken)
        assertEquals("b1", controller.uiState.value.lastTokenBotId)
        assertEquals(
            DeveloperBotsFeedback.Message(R.string.developer_bots_token_rotated),
            controller.uiState.value.feedback,
        )

        controller.toggleBotEnabled("b1")
        advanceUntilIdle()
        assertFalse(controller.uiState.value.bots.single().enabled)
        assertEquals(
            DeveloperBotsFeedback.Message(R.string.developer_bots_disabled_feedback),
            controller.uiState.value.feedback,
        )

        failToggle = true
        controller.toggleBotEnabled("b1")
        advanceUntilIdle()
        assertFalse(controller.uiState.value.bots.single().enabled)
        assertEquals(R.string.developer_bots_enable_failed, controller.uiState.value.error?.fallbackResId)
        assertSame(apiFailure, controller.uiState.value.error?.cause)
        assertEquals(1, listCalls)
    }

    @Test
    fun `confirmDeleteBot clears token only for deleted bot and guards busy state`() = runControllerTest { controllerScope, dispatcher ->
        val deleteGate = CompletableDeferred<Result<String>>()
        var listCalls = 0
        var deleteCalls = 0
        val controller = newController(
            scope = controllerScope,
            dispatcher = dispatcher,
            repository = BotNetworkRepository(
                listBotsApi = {
                    listCalls += 1
                    Result.success("[${botJson("b1")},${botJson("b2")}]")
                },
                regenerateTokenApi = { _, id ->
                    Result.success(botJson(id, tokenOnce = "secret-$id"))
                },
                deleteBotApi = { _, _ ->
                    deleteCalls += 1
                    deleteGate.await()
                },
            ),
        )

        controller.ensureLoaded()
        advanceUntilIdle()
        controller.rotateToken("b1")
        advanceUntilIdle()
        controller.updateWebhookDraft("b1", "https://draft-b1.invalid")

        val b1 = controller.uiState.value.bots.first { it.id == "b1" }
        val b2 = controller.uiState.value.bots.first { it.id == "b2" }
        controller.requestDelete(b1)
        controller.confirmDeleteBot()
        testScheduler.runCurrent()

        assertTrue(controller.uiState.value.isBusy)
        controller.requestDelete(b2)
        assertNull(controller.uiState.value.pendingDelete)
        controller.toggleBotEnabled("b2")
        controller.confirmDeleteBot()
        assertEquals(1, deleteCalls)

        deleteGate.complete(Result.success("""{"ok":true}"""))
        advanceUntilIdle()

        assertEquals(1, listCalls)
        assertEquals(listOf("b2"), controller.uiState.value.bots.map { it.id })
        assertNull(controller.uiState.value.webhookDrafts["b1"])
        assertNull(controller.uiState.value.lastToken)
        assertNull(controller.uiState.value.lastTokenBotId)
        assertEquals(
            DeveloperBotsFeedback.Message(R.string.developer_bots_deleted),
            controller.uiState.value.feedback,
        )
    }

    @Test
    fun `openDirectChat skips disabled bot and drops navigation if session expires mid-flight`() = runControllerTest { controllerScope, dispatcher ->
        var currentSession = SessionSnapshot("tok-1", "u1")
        val chatGate = CompletableDeferred<Result<ChatDto>>()
        var openCalls = 0
        val controller = newController(
            scope = controllerScope,
            dispatcher = dispatcher,
            session = { currentSession },
            repository = BotNetworkRepository(
                listBotsApi = {
                    Result.success("[${botJson("b-off", enabled = false)},${botJson("b-on", enabled = true)}]")
                },
                openDirectChatApi = { _, _ ->
                    openCalls += 1
                    chatGate.await()
                },
            ),
        )

        controller.ensureLoaded()
        advanceUntilIdle()

        controller.openDirectChat("b-off")
        advanceUntilIdle()
        assertEquals(0, openCalls)

        val eventDeferred = async { controller.openChatEvents.first() }
        controller.openDirectChat("b-on")
        testScheduler.runCurrent()
        chatGate.complete(Result.success(chatDto("dm-1")))
        advanceUntilIdle()

        assertEquals("dm-1", eventDeferred.await())
        assertEquals(1, openCalls)

        val expiredGate = CompletableDeferred<Result<ChatDto>>()
        val expiredController = newController(
            scope = controllerScope,
            dispatcher = dispatcher,
            session = { currentSession },
            repository = BotNetworkRepository(
                listBotsApi = { Result.success("[${botJson("b-on", enabled = true)}]") },
                openDirectChatApi = { _, _ -> expiredGate.await() },
            ),
        )
        expiredController.ensureLoaded()
        advanceUntilIdle()
        val staleEvents = mutableListOf<String>()
        val collectorJob = backgroundScope.launch(dispatcher) {
            expiredController.openChatEvents.collect { staleEvents += it }
        }
        testScheduler.runCurrent()
        expiredController.openDirectChat("b-on")
        testScheduler.runCurrent()
        currentSession = SessionSnapshot(null, null)
        expiredGate.complete(Result.success(chatDto("dm-stale")))
        advanceUntilIdle()
        assertFalse(expiredController.uiState.value.isBusy)
        assertTrue(staleEvents.isEmpty())
        collectorJob.cancel()
    }

    @Test
    fun `overlapping refresh cancels prior load and keeps latest result`() = runControllerTest { controllerScope, dispatcher ->
        val firstLoad = CompletableDeferred<Result<String>>()
        val secondLoad = CompletableDeferred<Result<String>>()
        var callCount = 0
        val controller = newController(
            scope = controllerScope,
            dispatcher = dispatcher,
            repository = BotNetworkRepository(
                listBotsApi = {
                    callCount += 1
                    if (callCount == 1) firstLoad.await() else secondLoad.await()
                },
            ),
        )

        controller.ensureLoaded()
        testScheduler.runCurrent()
        controller.refreshBots()
        testScheduler.runCurrent()

        secondLoad.complete(Result.success("[${botJson("b-fresh")}]"))
        advanceUntilIdle()
        firstLoad.complete(Result.success("[${botJson("b-stale")}]"))
        advanceUntilIdle()

        assertEquals(2, callCount)
        assertEquals(listOf("b-fresh"), controller.uiState.value.bots.map { it.id })
        assertFalse(controller.uiState.value.isLoading)
        assertFalse(controller.uiState.value.isRefreshing)
    }

    @Test
    fun `busy create blocks delete dialog confirmation and dismissal`() = runControllerTest { controllerScope, dispatcher ->
        val createGate = CompletableDeferred<Result<String>>()
        val controller = newController(
            scope = controllerScope,
            dispatcher = dispatcher,
            repository = BotNetworkRepository(
                listBotsApi = { Result.success("[${botJson("b1")}]") },
                createBotApi = { _, _, _, _ -> createGate.await() },
                deleteBotApi = { _, _ -> error("should not delete while creating") },
            ),
        )

        controller.ensureLoaded()
        advanceUntilIdle()
        val b1 = controller.uiState.value.bots.single()
        controller.requestDelete(b1)
        controller.updateName("Busy")
        controller.updateUsername("busy_bot")
        controller.createBot()
        testScheduler.runCurrent()

        controller.dismissDelete()
        assertEquals(b1, controller.uiState.value.pendingDelete)
        controller.confirmDeleteBot()
        assertEquals(b1, controller.uiState.value.pendingDelete)

        createGate.complete(Result.success(botJson("b2", tokenOnce = "tok-2")))
        advanceUntilIdle()
        controller.dismissDelete()
        assertNull(controller.uiState.value.pendingDelete)
    }

    @Test
    fun `state helpers upsert replace and prune webhook drafts accurately`() {
        val b1 = BotUi("b1", "One", "one", "p1", "https://1", true)
        val b2 = BotUi("b2", "Two", "two", "p2", "https://2", true)
        val b1Updated = b1.copy(name = "One Updated")

        assertEquals(listOf("b2", "b1"), upsertCreatedBot(listOf(b1), b2).map { it.id })
        assertEquals(listOf("b1", "b2"), upsertCreatedBot(listOf(b2, b1), b1Updated).map { it.id })
        assertEquals("One Updated", replaceBot(listOf(b1, b2), b1Updated).first().name)
        assertEquals(
            mapOf("b1" to "https://draft"),
            pruneWebhookDrafts(mapOf("b1" to "https://draft", "gone" to "https://x"), listOf(b1)),
        )
    }
}
