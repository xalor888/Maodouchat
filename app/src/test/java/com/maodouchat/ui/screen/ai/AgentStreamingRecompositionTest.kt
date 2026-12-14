package com.maodouchat.ui.screen.ai

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ai.agent.AgentStreamingBuffer
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.ai.agent.MaodouAiInbox
import com.maodouchat.ai.agent.MaodouInboxExtract
import com.maodouchat.ai.agent.MaodouUnreadDigest
import com.maodouchat.ai.agent.StreamingFlushScheduler
import com.maodouchat.domain.messaging.AgentChatMessage
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class AgentStreamingRecompositionTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun setUp() {
        MaodouAgentService.clearStreaming()
    }

    @After
    fun tearDown() {
        MaodouAgentService.clearStreaming()
    }

    private fun sampleMessages(count: Int = 20): List<AgentChatMessage> =
        List(count) { idx ->
            AgentChatMessage(
                role = if (idx % 2 == 0) "user" else "assistant",
                content = "第 ${idx + 1} 条消息：这是一段用于测试列表滚动与流式重组基线的多行示例文本，用来把视口填满。",
            )
        }

    @Test
    fun streaming200DeltasMustNotRecomposeContentPaneOuterScope() {
        val messages = sampleMessages(20)
        val screenCounter = RecompositionCounter()
        val contentPaneCounter = RecompositionCounter()
        val trackEnter: () -> Unit = { contentPaneCounter.enter() }

        var fakeNowMs = 0L
        val pendingTasks = mutableListOf<Pair<Long, () -> Unit>>()
        val buffer = AgentStreamingBuffer(
            streamingText = MaodouAgentService.streamingText,
            hasStreaming = MaodouAgentService.hasStreaming,
            minPublishIntervalMs = 32L,
            nowMs = { fakeNowMs },
            scheduler = StreamingFlushScheduler { delayMs, action ->
                val pair = (fakeNowMs + delayMs) to action
                pendingTasks += pair
                return@StreamingFlushScheduler { pendingTasks.remove(pair) }
            },
        )

        compose.setContent {
            MaterialTheme {
                val listState = rememberLazyListState()
                val inbox = remember { MaodouAiInbox.UiState() }
                val digest = remember { MaodouUnreadDigest.State.Idle }
                val extract = remember { MaodouInboxExtract.State.Idle }
                val handled = remember { emptySet<String>() }
                val hasStreaming = MaodouAgentService.hasStreaming.value
                androidx.compose.runtime.LaunchedEffect(messages.size, hasStreaming) {
                    val total = messages.size + if (hasStreaming) 1 else 0
                    if (total > 0) listState.scrollToItem(total - 1)
                }
                screenCounter.enter()
                Column(modifier = Modifier.fillMaxSize()) {
                    AgentTopBar(running = true, onBack = {})
                    AgentContentPane(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        inbox = inbox,
                        digest = digest,
                        extract = extract,
                        handledKeys = handled,
                        messages = messages,
                        hasStreaming = hasStreaming,
                        streamingText = MaodouAgentService.streamingText,
                        running = true,
                        listState = listState,
                        onPrompt = {},
                        onOpenChat = {},
                        onOpenAiTasks = {},
                        onScopeEnter = trackEnter,
                    )
                }
            }
        }
        compose.waitForIdle()

        // 进入流式状态（首块发布让气泡挂载）
        compose.runOnIdle { buffer.append("开始") }
        compose.waitForIdle()
        compose.onNodeWithText("开始").assertIsDisplayed()
        val beforeStreamingPaneEntries = contentPaneCounter.entries
        val beforeStreamingScreenEntries = screenCounter.entries
        println("AFTER_START_STREAMING: paneEntries=$beforeStreamingPaneEntries screenEntries=$beforeStreamingScreenEntries")

        val expected = StringBuilder("开始")
        repeat(200) { i ->
            val delta = "字${i % 10}"
            expected.append(delta)
            compose.runOnIdle {
                fakeNowMs += 20L
                buffer.append(delta)
                val due = pendingTasks.filter { it.first <= fakeNowMs }.toList()
                pendingTasks.removeAll(due)
                due.forEach { it.second() }
            }
            compose.waitForIdle()
            if (i == 99) {
                compose.onNodeWithText(expected.toString()).assertIsDisplayed()
            }
        }
        compose.runOnIdle { buffer.flush() }
        compose.waitForIdle()

        val streamingPaneRecompositions = contentPaneCounter.entries - beforeStreamingPaneEntries
        val streamingScreenRecompositions = screenCounter.entries - beforeStreamingScreenEntries
        println("AFTER_STREAMING_200_DELTAS: paneRecompositions=$streamingPaneRecompositions screenRecompositions=$streamingScreenRecompositions")

        assertEquals("流式期间 ContentPane 外层重组次数必须为 0", 0, streamingPaneRecompositions)
        assertEquals("流式期间 Screen 外层重组次数必须为 0", 0, streamingScreenRecompositions)
        compose.onNodeWithText(expected.toString()).assertIsDisplayed()
    }

    @Test
    fun emptyConversationTransitionsToStreamingBubbleAndBackOnClear() {
        compose.setContent {
            MaterialTheme {
                val listState = rememberLazyListState()
                val inbox = remember { MaodouAiInbox.UiState() }
                val digest = remember { MaodouUnreadDigest.State.Idle }
                val extract = remember { MaodouInboxExtract.State.Idle }
                val handled = remember { emptySet<String>() }
                val hasStreaming = MaodouAgentService.hasStreaming.value
                Column(modifier = Modifier.fillMaxSize()) {
                    AgentTopBar(running = true, onBack = {})
                    AgentContentPane(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        inbox = inbox,
                        digest = digest,
                        extract = extract,
                        handledKeys = handled,
                        messages = emptyList(),
                        hasStreaming = hasStreaming,
                        streamingText = MaodouAgentService.streamingText,
                        running = true,
                        listState = listState,
                        onPrompt = {},
                        onOpenChat = {},
                        onOpenAiTasks = {},
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.runOnIdle { MaodouAgentService.onTextDelta("第一段") }
        compose.waitForIdle()
        compose.onNodeWithText("第一段").assertIsDisplayed()

        compose.runOnIdle { MaodouAgentService.clearStreaming() }
        compose.waitForIdle()
        compose.onNodeWithText("第一段").assertDoesNotExist()
    }

    @Test
    fun measureSingleBubbleColdComposition() {
        val singleBubbleCounter = RecompositionCounter()
        compose.setContent {
            MaterialTheme {
                singleBubbleCounter.Track()
                AgentMessageRow(
                    AgentChatMessage(
                        role = "assistant",
                        content = "单条气泡冷组合基线文本",
                    )
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("单条气泡冷组合基线文本").assertExists()
        assertEquals(1, singleBubbleCounter.entries)
        println("BASELINE_SINGLE_BUBBLE_COLD: entries=${singleBubbleCounter.entries} commits=${singleBubbleCounter.commits}")
    }

    @Test
    fun measure20MessageScrollBaseline() {
        val messages = sampleMessages(20)
        val paneCounter = RecompositionCounter()
        val trackEnter: () -> Unit = { paneCounter.enter() }
        lateinit var listStateRef: androidx.compose.foundation.lazy.LazyListState
        compose.setContent {
            MaterialTheme {
                val listState = rememberLazyListState()
                listStateRef = listState
                val inbox = remember { MaodouAiInbox.UiState() }
                val digest = remember { MaodouUnreadDigest.State.Idle }
                val extract = remember { MaodouInboxExtract.State.Idle }
                val handled = remember { emptySet<String>() }
                Column(modifier = Modifier.fillMaxSize()) {
                    AgentTopBar(running = false, onBack = {})
                    AgentContentPane(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        inbox = inbox,
                        digest = digest,
                        extract = extract,
                        handledKeys = handled,
                        messages = messages,
                        hasStreaming = false,
                        streamingText = MaodouAgentService.streamingText,
                        running = false,
                        listState = listState,
                        onPrompt = {},
                        onOpenChat = {},
                        onOpenAiTasks = {},
                        onScopeEnter = trackEnter,
                    )
                }
            }
        }
        compose.waitForIdle()
        val entriesBeforeScroll = paneCounter.entries
        val initialFirstVisible = listStateRef.firstVisibleItemIndex
        val initialVisibleCount = listStateRef.layoutInfo.visibleItemsInfo.size
        compose.runOnIdle {
            runBlocking {
                for (i in 1 until messages.size) {
                    listStateRef.scrollToItem(i)
                }
            }
        }
        compose.waitForIdle()
        val scrollPaneRecompositions = paneCounter.entries - entriesBeforeScroll
        assertTrue("应实际向下滚动过消息列表", listStateRef.firstVisibleItemIndex > initialFirstVisible)
        assertEquals("滚动期间 ContentPane 外层不应重组", 0, scrollPaneRecompositions)
        println(
            "BASELINE_SCROLL_20_MESSAGES: paneInitial=$entriesBeforeScroll paneAfter=${paneCounter.entries} " +
                "scrollPaneRecompositions=$scrollPaneRecompositions initialVisibleCount=$initialVisibleCount " +
                "firstVisibleBefore=$initialFirstVisible firstVisibleAfter=${listStateRef.firstVisibleItemIndex}"
        )
    }

    @Test
    fun measure20MessageScrollItemCompositions() {
        val messages = sampleMessages(20)
        val itemEntryCounter = RecompositionCounter()
        lateinit var listStateRef: androidx.compose.foundation.lazy.LazyListState
        compose.setContent {
            MaterialTheme {
                val listState = rememberLazyListState()
                listStateRef = listState
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(messages, key = { idx, msg -> agentMessageKey(idx, msg) }) { _, msg ->
                        itemEntryCounter.enter()
                        AgentMessageRow(msg)
                    }
                }
            }
        }
        compose.waitForIdle()
        val coldEntries = itemEntryCounter.entries
        compose.runOnIdle {
            runBlocking {
                for (i in 1 until messages.size) {
                    listStateRef.scrollToItem(i)
                }
            }
        }
        compose.waitForIdle()
        println("BASELINE_SCROLL_20_ITEMS: coldVisibleItems=$coldEntries totalItemEntriesAfterFullScroll=${itemEntryCounter.entries}")
        assertTrue(itemEntryCounter.entries >= 20)
    }

    @androidx.compose.runtime.Composable
    private fun StreamingObserver(
        textState: androidx.compose.runtime.State<String>,
        counter: RecompositionCounter,
    ) {
        @Suppress("UNUSED_VARIABLE")
        val snapshot = textState.value
        counter.enter()
    }

    @Test
    fun measureStreaming50TokensPerSecondRate() {
        val messages = sampleMessages(20)
        val paneCounter = RecompositionCounter()
        val bubbleTextCounter = RecompositionCounter()
        val trackEnter: () -> Unit = { paneCounter.enter() }

        var fakeNowMs = 0L
        val pendingTasks = mutableListOf<Pair<Long, () -> Unit>>()
        val buffer = AgentStreamingBuffer(
            streamingText = MaodouAgentService.streamingText,
            hasStreaming = MaodouAgentService.hasStreaming,
            minPublishIntervalMs = 32L,
            nowMs = { fakeNowMs },
            scheduler = StreamingFlushScheduler { delayMs, action ->
                val pair = (fakeNowMs + delayMs) to action
                pendingTasks += pair
                return@StreamingFlushScheduler { pendingTasks.remove(pair) }
            },
        )

        compose.setContent {
            MaterialTheme {
                val listState = rememberLazyListState()
                val inbox = remember { MaodouAiInbox.UiState() }
                val digest = remember { MaodouUnreadDigest.State.Idle }
                val extract = remember { MaodouInboxExtract.State.Idle }
                val handled = remember { emptySet<String>() }
                Column(modifier = Modifier.fillMaxSize()) {
                    AgentTopBar(running = true, onBack = {})
                    AgentContentPane(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        inbox = inbox,
                        digest = digest,
                        extract = extract,
                        handledKeys = handled,
                        messages = messages,
                        hasStreaming = MaodouAgentService.hasStreaming.value,
                        streamingText = MaodouAgentService.streamingText,
                        running = true,
                        listState = listState,
                        onPrompt = {},
                        onOpenChat = {},
                        onOpenAiTasks = {},
                        onScopeEnter = trackEnter,
                    )
                    StreamingObserver(MaodouAgentService.streamingText, bubbleTextCounter)
                }
            }
        }
        compose.waitForIdle()

        compose.runOnIdle { buffer.append("起") }
        compose.waitForIdle()
        val paneStart = paneCounter.entries
        val bubbleStart = bubbleTextCounter.entries

        // 模拟 1 秒内 50 个 token（每 20ms 一个）
        repeat(50) { i ->
            compose.runOnIdle {
                fakeNowMs += 20L
                buffer.append("t${i % 10}")
                val due = pendingTasks.filter { it.first <= fakeNowMs }.toList()
                pendingTasks.removeAll(due)
                due.forEach { it.second() }
            }
            compose.waitForIdle()
        }

        val panePerSec = paneCounter.entries - paneStart
        val bubblePerSec = bubbleTextCounter.entries - bubbleStart
        println("AFTER_RATE_50_TOKENS_PER_SEC: paneRecompositionsPerSec=$panePerSec bubbleTextUpdatesPerSec=$bubblePerSec")
        assertEquals(0, panePerSec)
        assertTrue("节流后每秒文本订阅更新应 ≤ 32 次，实际=$bubblePerSec", bubblePerSec <= 32)
    }
}
