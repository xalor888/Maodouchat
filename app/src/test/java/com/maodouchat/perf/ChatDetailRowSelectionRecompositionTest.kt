package com.maodouchat.perf

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Message
import com.maodouchat.domain.conversation.ChatItem
import com.maodouchat.domain.messaging.ChatMessageRowState
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineCallbacks
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineItem
import com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineRowInputs
import com.maodouchat.ui.screen.chatdetail.ChatMessageRow
import com.maodouchat.ui.theme.MotionSettings
import org.junit.AfterClass
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 「行内状态（选中 / 搜索高亮）不重跑正文」——`docs/render-performance.md` §9.4 的结构门禁。
 *
 * 口径：`RecompositionCounter.scopeEnters`（GPU 无关）。
 *
 * 背景：第 8 轮实测「只切一行的选中态」一次进入 18 个 scope，因为选中底色写在
 * `MessageBubble` 的 modifier 链里（`background(color)` 的颜色由组合期读的选中态决定），
 * modifier 每次重组都是新对象，气泡子树（冷组合 17 scope）必然跟着重跑。
 *
 * 第 9 轮把装饰层（底色/缩放）从气泡 modifier 拆到行级 draw 层，并 remember 住行入场
 * 过渡，切一次选中态从 **18 → 6**（生产口径）/ **20 → 7**（本测试口径，多一个 setContent
 * lambda）。进入的 7 个 scope 是：
 *
 * | scope | 说明 |
 * |---|---|
 * | setContent lambda | 测试壳读状态 |
 * | ChatMessageRow | 行外壳（必须重跑：装饰层要换状态） |
 * | AnimatedVisibility | 见下方「拆不掉的 1 层」 |
 * | content lambda | 同上 |
 * | MessageBubble | 只重跑分发（TextBubble 及以下 16 个 scope **0 次**） |
 * | MessageActionRow | 已读行外壳 |
 *
 * 「拆不掉的 1 层」：`AnimatedVisibility` 的 content lambda 在本仓编译器下不能被记忆化
 * （实测：捕获会变的实例、体内有 early return、体内有 if/else 条件分组，三者任一都会让
 * 整棵子树每次重跑），所以气泡的**分发壳**仍会进 1 次。要再往下压只能把 content 换成
 * 单次调用的子 composable，但那会给单行冷组合预算 +1（24 → 25），而预算棘轮只许收紧，
 * 因此本轮**主动放弃**，把这 1 层记在账上。
 *
 * 门禁分两条：
 * 1. 选中/高亮某一行 → 进入的 scope 数不超过实测值 7（正文层 TextBubble 及以下为 0）；
 * 2. 对照组：同一条消息的**正文内容**变化 → 必须 ≥ 气泡冷组合量，证明这个测试看得见
 *    气泡重跑（否则「很小」可能只是计数器失灵）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatDetailRowSelectionRecompositionTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun message(content: String = DEFAULT_CONTENT) = Message(
        id = "msg-row",
        chatId = "chat-0",
        senderId = "u2",
        content = content,
        timestamp = 1_700_000_060_000L,
    )

    private fun rowState(
        message: Message,
        selected: Boolean = false,
        searchHit: Boolean = false,
    ) = ChatMessageRowState(
        message = message,
        isOwn = false,
        showAvatar = true,
        showSenderName = true,
        isGroupEdge = false,
        senderName = "用户",
        replyToPreview = null,
        isSearchHit = searchHit,
        animateEntry = false,
        isAnimatingRemoval = false,
        isSelected = selected,
        selectionMode = false,
        currentUserId = "u1",
        isVoiceTranscribing = false,
        isTranslating = false,
        fileTransferProgress = null,
        fileTransferState = null,
        fileTransferError = null,
        mediaDownloadFailed = false,
        safetyWarning = null,
        isGroupChat = true,
    )

    // 回调必须是**同一个实例**：真实列表里 `ChatDetailTimelineItem` 传的是编译器
    // memo 过的 lambda，测试里若每次重组都新建，测到的就不是「装饰层重组」而是回调抖动。
    private val noopMessage: (Message) -> Unit = {}
    private val noopString: (String) -> Unit = {}
    private val noopBounds: (androidx.compose.ui.unit.IntOffset, androidx.compose.ui.unit.IntSize) -> Unit = { _, _ -> }

    @Composable
    private fun Row(state: ChatMessageRowState) {
        ChatMessageRow(
            state = state,
            onImageClick = noopMessage,
            onVideoClick = noopMessage,
            onReply = noopMessage,
            onReplyPreviewClick = noopMessage,
            onBoundsMeasured = noopBounds,
            onFileClick = noopMessage,
            onPauseFileTransfer = noopString,
            onResumeFileTransfer = noopString,
            onCancelFileTransfer = noopString,
            onRequestMediaAttachment = noopString,
            onDismissSafety = null,
            onQuickReaction = noopMessage,
            onToggleSelection = noopMessage,
            onLongPress = noopMessage,
        )
    }

    private fun measure(mutate: (MutableState<ChatMessageRowState>) -> Unit): Int {
        // 同一个 `Message` 实例：真实列表里 `displayMessage` 是 remember 的，
        // 行内状态变化不会换消息实例（否则气泡必然重跑，测的就不是装饰层了）。
        val stableMessage = message()
        val holder = mutableStateOf(rowState(stableMessage))
        compose.setContent {
            MaterialTheme { Row(state = holder.value) }
        }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)
        counter.reset()
        mutate(holder)
        compose.waitForIdle()
        val enters = counter.scopeEnters
        counter.close()
        return enters
    }

    @Test
    fun selectingOneRowRecomposesOnlyItsDecoration() {
        val enters = measure { holder ->
            holder.value = rowState(holder.value.message, selected = true)
        }
        RenderReport.record(
            "row_select_toggle",
            enters,
            "scope_enters",
            "jvm-robolectric",
            "one row flips isSelected=false->true",
        )
        assertTrue(
            "切选中态进入 $enters 个 scope，超过装饰层预算 $DECORATION_CAP" +
                "（正文气泡冷组合就要 ${ChatDetailRowCompositionBudgetTest.BUBBLE_CAP} 个）",
            enters <= DECORATION_CAP,
        )
    }

    @Test
    fun searchHighlightToggleRecomposesOnlyItsDecoration() {
        val enters = measure { holder ->
            holder.value = rowState(holder.value.message, searchHit = true)
        }
        RenderReport.record(
            "row_search_highlight_toggle",
            enters,
            "scope_enters",
            "jvm-robolectric",
            "one row flips isSearchHit=false->true",
        )
        assertTrue(
            "切搜索高亮进入 $enters 个 scope，超过装饰层预算 $DECORATION_CAP",
            enters <= DECORATION_CAP,
        )
    }

    /**
     * 对照组：正文内容变化必须看得见气泡重跑，证明计数器对气泡有分辨力。
     *
     * 口径修正（第 11 轮）：原来这条断言拿「[ChatDetailRowCompositionBudgetTest.BUBBLE_CAP]
     * 冷组合上限」当分母，但对照组量的是**已组合子树的重跑**，冷组合里那些只付一次的
     * scope 本来就不在分母里——两者不是同一个量。第 11 轮拆掉行内 `AnimatedVisibility`
     * 后，行外壳重跑少了它那 2 个 scope（16 → 14），旧断言（≥15）随之误报。
     *
     * 现在改成**同一个组合里自校准**：先量「切装饰」（同样的壳、同样的计数器），
     * 再量「改正文」，要求正文重跑至少是装饰切换的 3 倍、且不低于 [BODY_RERUN_FLOOR]。
     * 两个量在同一壳下测量，正文层的任何真实退化都还会被抓到。
     */
    @Test
    fun contentChangeStillRerunsTheBubble() {
        val stableMessage = message()
        val holder = mutableStateOf(rowState(stableMessage))
        compose.setContent {
            MaterialTheme { Row(state = holder.value) }
        }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)
        try {
            counter.reset()
            holder.value = rowState(stableMessage, selected = true)
            compose.waitForIdle()
            val decoration = counter.scopeEnters

            counter.reset()
            holder.value = rowState(message("改写后的正文，长度与原来接近，用来触发气泡文本重建。"))
            compose.waitForIdle()
            val enters = counter.scopeEnters

            RenderReport.record(
                "row_content_change_control",
                enters,
                "scope_enters",
                "jvm-robolectric",
                "control: message content change must rerun bubble subtree",
            )
            assertTrue(
                "正文变化只进入 $enters 个 scope（同壳切装饰 $decoration）：计数器对气泡没有分辨力，门禁无效",
                enters >= BODY_RERUN_FLOOR && enters >= decoration * 3,
            )
        } finally {
            counter.close()
        }
    }

    private val timelineCallbacks = ChatDetailTimelineCallbacks(
        jumpToMessage = {},
        onBubblePlaced = { _, _ -> },
        onBubbleRemoved = {},
        onShowFullscreenImage = {},
        onShowFullscreenVideo = {},
        onCopyTranscript = {},
        onReplyWithMention = {},
        onDismissSafetyForMessage = {},
        onToggleSelection = {},
        onRetryMessage = {},
        onMessageActions = {},
        onOpenProfile = {},
        onShowReadReceipts = {},
        onRequestOpenFile = {},
        onPauseFileTransfer = {},
        onResumeFileTransfer = {},
        onCancelFileTransfer = {},
        onRequestMediaAttachment = {},
        onRequestVoiceTranscript = {},
        onSetMessageReaction = { _, _ -> },
        onVotePoll = { _, _ -> },
        onRevealSpoilerMedia = {},
        onMarkViewOnceOpened = {},
        onSendBotCallback = { _, _, _ -> },
        onLoadReadReceipts = {},
        resolveSenderName = { _, _ -> null },
    )

    private fun timelineInputs(messages: List<Message>) = ChatDetailTimelineRowInputs(
        currentUserId = "u1",
        chatId = "chat-0",
        chatIsGroup = true,
        isGroupChat = true,
        messages = messages,
        messagesById = messages.associateBy { it.id },
        motion = MotionSettings(animationsEnabled = false, durationScale = 1f),
    )

    /**
     * 真接入口径：`LazyColumn` 里 `rows` 行，命中集从 [from] 换成 [to]。
     *
     * 选择集走 `State` 句柄（生产里是 `ChatDetailDraftState.selection`），行内按 id 建
     * `derivedStateOf`——只有选中值真的翻转的行才会失效。
     */
    private fun timelineSelectionEnters(rows: Int, from: Set<String>, to: Set<String>): Int {
        val messages = List(rows) { index ->
            message("第 $index 条消息，长度用来撑开气泡，模拟真实会话内容。").copy(id = "msg-$index")
        }
        val items = messages.reversed().map { ChatItem.Msg(message = it, showAvatar = true) }
        val selection = mutableStateOf(from)
        val inputs = timelineInputs(messages)
        compose.setContent {
            MaterialTheme {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(items, key = { _, item -> item.listKey }) { index, item ->
                        ChatDetailTimelineItem(
                            index = index,
                            item = item,
                            inputs = inputs,
                            selection = selection,
                            callbacks = timelineCallbacks,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)
        counter.reset()
        selection.value = to
        compose.waitForIdle()
        val enters = counter.scopeEnters
        counter.close()
        return enters
    }

    /**
     * 换代口径：3 行里把选中从 msg-0 移到 msg-1 —— 只有新旧两行该重组。
     *
     * 改前 39（= 3 行各 7 + 列表开销）：选择集是 `ChatDetailTimelineRowInputs` 的字段，
     * 在 item lambda 里被读，选中任何一行都会让**所有可见行**的 item scope 失效。
     */
    @Test
    fun timelineSelectionMoveRecomposesOnlyOldAndNewRow() {
        val enters = timelineSelectionEnters(rows = 3, from = setOf("msg-0"), to = setOf("msg-1"))
        RenderReport.record(
            "timeline_select_toggle",
            enters,
            "scope_enters",
            "jvm-robolectric",
            "3-row LazyColumn, move selection msg-0 -> msg-1",
        )
        assertTrue(
            "时间线里把选中移到另一行进入 $enters 个 scope，超过两行装饰预算 $TIMELINE_DECORATION_CAP",
            enters <= TIMELINE_DECORATION_CAP,
        )
    }

    /** 空 → 选中一行：只有这一行该重组。 */
    @Test
    fun timelineFirstSelectionRecomposesOnlyTheSelectedRow() {
        val enters = timelineSelectionEnters(rows = 3, from = emptySet(), to = setOf("msg-1"))
        RenderReport.record(
            "timeline_first_selection",
            enters,
            "scope_enters",
            "jvm-robolectric",
            "3-row LazyColumn, select one row from empty",
        )
        assertTrue(
            "单选一行进入 $enters 个 scope，超过单行装饰预算 $TIMELINE_SINGLE_ROW_CAP",
            enters <= TIMELINE_SINGLE_ROW_CAP,
        )
    }

    /**
     * 缩放门禁：可见行数从 3 涨到 8，选中一行的成本不能跟着涨。
     * 这是「一行操作、多行买单」的直接反例——上限与 3 行版本**相同**。
     */
    @Test
    fun timelineSelectionCostDoesNotScaleWithVisibleRows() {
        val enters = timelineSelectionEnters(rows = 8, from = setOf("msg-0"), to = setOf("msg-1"))
        RenderReport.record(
            "timeline_select_row8",
            enters,
            "scope_enters",
            "jvm-robolectric",
            "8-row LazyColumn, same selection move",
        )
        assertTrue(
            "可见 8 行时选一行进入 $enters 个 scope，超过与 3 行相同的上限 $TIMELINE_DECORATION_CAP：" +
                "成本随行数增长，行没有真正按 id 订阅选择集",
            enters <= TIMELINE_DECORATION_CAP,
        )
    }

    companion object {
        private const val DEFAULT_CONTENT = "第 1 条消息，长度用来撑开气泡，模拟真实会话内容。"

        /**
         * 单行：行外壳 + 装饰层。
         *
         * 实测 4（第 8 轮改前 20；第 10 轮 7；第 11 轮拆掉 `AnimatedVisibility` 后 4——
         * 原来那层 content lambda 的分发壳不再进入，正文层仍为 0 次）。
         */
        const val DECORATION_CAP = 4

        /**
         * 3 行 LazyColumn：把选中从一行移到另一行 —— 只有新旧两行重组。
         *
         * 第 9 轮实测 39（3 × 7 + 列表开销）；第 10 轮把选择集从 `inputs` 拆出、
         * 行内按 id 建 derivedStateOf 后：3 行 11、8 行 16（都是「新旧两行 + 少量列表开销」，
         * 不随可见行数增长）；第 11 轮拆掉行内 `AnimatedVisibility` 后：3 行 7、8 行 12。
         * 上限取两者中较大的 12。详见 `docs/render-performance.md` §11/§15。
         */
        const val TIMELINE_DECORATION_CAP = 12

        /** 3 行 LazyColumn：空选择集 → 选中一行，只有这一行重组（第 11 轮实测 5，原 8）。 */
        const val TIMELINE_SINGLE_ROW_CAP = 5

        /**
         * 正文变化时「行外壳 + 气泡子树重跑」的绝对下限（第 11 轮实测 14）。
         *
         * 第 11 轮之前这条控制组的门槛是 `BUBBLE_CAP = 15`（冷组合），但对照组量的是
         * 重跑：拆掉 `AnimatedVisibility` 后行外壳少 2 个 scope，实测 14。留 2 的余量，
         * 让正文层的小幅优化不必每轮改门禁；装饰切换（实测 4）仍是 3 倍以上的差距。
         */
        const val BODY_RERUN_FLOOR = 12

        @JvmStatic
        @AfterClass
        fun flushReport() {
            RenderReport.flush()
        }
    }
}
