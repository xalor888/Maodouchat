package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageReceipt
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.core.model.ReadCountUi
import com.maodouchat.core.model.ReadReceiptUi
import com.maodouchat.core.model.User
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before

/**
 * Fuzz / random-oracle tests for [ChatReadReceiptCoordinator] (checklist line 931,
 * 215th block). Test-only, zero production changes.
 *
 * The oracle reimplements [ReadReceiptPolicy] (visibility, group counts, prefetch
 * selection) with explicit loops and the coordinator's state machine (gates,
 * loading flag, error surfacing, Flow observation) without sharing its code.
 * A Python mini-model differentially checks this oracle against an independent
 * reimplementation on random states (0 diffs). CancellationException from the
 * source is not fuzzed: the coordinator rethrows it inside `scope.launch`,
 * which would fail the test scope itself rather than produce an observable state.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatReadReceiptCoordinatorFuzzTest {

    private val dispatcher = StandardTestDispatcher()

    private class FakeReceiptSource : ReadReceiptSource {
        val receipts = mutableListOf<MessageReceipt>()
        var getCalls = 0
        var observeCalls = 0
        var throwOnGet: Throwable? = null
        val observed = MutableStateFlow<List<MessageReceipt>>(emptyList())

        override suspend fun getReceiptsForMessage(
            ownerUserId: String,
            messageId: String,
        ): List<MessageReceipt> {
            getCalls++
            throwOnGet?.let { throw it }
            return receipts.filter { it.messageId == messageId }
        }

        override fun observeReceiptsForConversation(
            ownerUserId: String,
            conversationId: String,
        ): Flow<List<MessageReceipt>> {
            observeCalls++
            return observed
        }
    }

    private fun user(id: String, online: Boolean = false) =
        User(id = id, name = id.uppercase(), isOnline = online)

    private fun message(id: String, senderId: String, type: MessageType, status: MessageStatus) =
        Message(id = id, chatId = "c1", senderId = senderId, content = "", type = type, timestamp = 1L, status = status)

    private fun state(
        messages: List<Message> = emptyList(),
        participants: List<User> = listOf(user("me"), user("u2"), user("u3")),
        isGroup: Boolean = true,
        role: String? = null,
        counts: Map<String, ReadCountUi> = emptyMap(),
    ) = ChatDetailUiState(
        chatIsGroup = isGroup,
        chat = Chat(id = "c1", participants = participants, isGroup = isGroup),
        messages = messages,
        myMemberRole = role,
        groupReadCounts = counts,
    )

    private fun coordinator(
        source: ReadReceiptSource,
        initial: ChatDetailUiState,
        owner: String = "me",
        receiptsEnabled: Boolean = true,
    ): Triple<ChatReadReceiptCoordinator, MutableList<ChatDetailUiState>, () -> ChatDetailUiState> {
        var live = initial
        val seen = mutableListOf<ChatDetailUiState>()
        val coordinator = ChatReadReceiptCoordinator(
            scope = CoroutineScope(dispatcher),
            dao = source,
            currentUserId = { owner },
            currentState = { live },
            updateState = { transform -> live = transform(live); seen += live },
            receiptsEnabled = { receiptsEnabled },
            errorMessage = { "读不到已读状态" },
            ioDispatcher = dispatcher,
        )
        return Triple(coordinator, seen) { live }
    }

    private suspend fun awaitQuiescence() {
        dispatcher.scheduler.advanceUntilIdle()
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ---------- policy oracle (independent reimplementation) ----------

    private fun oracleIsPrivilegedGroupRole(role: String?): Boolean {
        val normalized = role?.trim()?.uppercase().orEmpty()
        return normalized == "OWNER" || normalized == "ADMIN"
    }

    private fun oracleCanViewReceipts(
        viewerId: String,
        senderId: String,
        isGroup: Boolean,
        viewerRole: String?,
    ): Boolean {
        if (viewerId.isBlank() || senderId.isBlank()) return false
        if (viewerId == senderId) return true
        return isGroup && oracleIsPrivilegedGroupRole(viewerRole)
    }

    private fun oracleComputeGroupReadCount(
        viewerId: String,
        memberIds: List<String>,
        receiptUserIds: Collection<String>,
    ): Pair<Int, Int> {
        val viewer = viewerId.trim()
        val others = mutableListOf<String>()
        for (raw in memberIds) {
            val id = raw.trim()
            if (id.isNotEmpty() && id != viewer && id !in others) others.add(id)
        }
        val readSet = mutableSetOf<String>()
        for (raw in receiptUserIds) {
            val id = raw.trim()
            if (id.isNotEmpty()) readSet.add(id)
        }
        if (others.isEmpty()) {
            val fallback = readSet.filter { it != viewer }
            return fallback.size to fallback.size
        }
        var read = 0
        for (id in others) if (id in readSet) read++
        return read to others.size
    }

    private fun oracleOutgoingPrefetchIds(
        viewerId: String,
        messagesNewestLast: List<PrefetchMessage>,
        max: Int = 8,
    ): List<String> {
        if (viewerId.isBlank() || max <= 0) return emptyList()
        val viewer = viewerId.trim()
        val out = mutableListOf<String>()
        for (i in messagesNewestLast.indices.reversed()) {
            val m = messagesNewestLast[i]
            if (m.senderId == viewer && m.id.isNotBlank() && m.eligibleForGroupReadCount) {
                if (m.id !in out) out.add(m.id)
            }
            if (out.size >= max) break
        }
        return out
    }

    private fun oracleRowsForDetails(
        owner: String,
        members: List<User>,
        receipts: List<MessageReceipt>,
    ): List<ReadReceiptUi> {
        val readAtByUser = mutableMapOf<String, Long>()
        val playedAtByUser = mutableMapOf<String, Long>()
        for (r in receipts) {
            val readAt = r.readAt
            if (readAt != null) readAtByUser[r.recipientUserId] = readAt
            val playedAt = r.playedAt
            if (playedAt != null) playedAtByUser[r.recipientUserId] = playedAt
        }
        val rows = mutableListOf<ReadReceiptUi>()
        for (u in members) {
            if (u.id == owner) continue
            rows.add(
                ReadReceiptUi(
                    userId = u.id,
                    name = u.displayName,
                    avatar = u.avatar,
                    readAt = readAtByUser[u.id],
                    playedAt = playedAtByUser[u.id],
                    isOnline = u.isOnline,
                ),
            )
        }
        return rows
    }

    private fun oracleLoadDetails(
        initial: ChatDetailUiState,
        owner: String,
        receiptsEnabled: Boolean,
        messageId: String,
        receipts: List<MessageReceipt>,
        throwOnGet: Throwable?,
    ): ChatDetailUiState {
        if (!receiptsEnabled) return initial.copy(readReceipts = emptyList(), isLoadingReadReceipts = false)
        val target = initial.messages.firstOrNull { it.id == messageId }
        if (
            owner.isBlank() ||
            target != null && !oracleCanViewReceipts(
                viewerId = owner,
                senderId = target.senderId,
                isGroup = initial.chatIsGroup,
                viewerRole = initial.myMemberRole,
            )
        ) {
            return initial.copy(readReceipts = emptyList(), isLoadingReadReceipts = false)
        }
        if (throwOnGet != null) {
            return initial.copy(
                isLoadingReadReceipts = false,
                readReceipts = emptyList(),
                groupEncryptionWarning = "读不到已读状态",
            )
        }
        val members = initial.chat?.participants.orEmpty()
        val readAtByUser = mutableMapOf<String, Long>()
        for (r in receipts) {
            val readAt = r.readAt
            if (readAt != null) readAtByUser[r.recipientUserId] = readAt
        }
        val (read, total) = oracleComputeGroupReadCount(
            viewerId = owner,
            memberIds = members.map { it.id },
            receiptUserIds = readAtByUser.keys.toList(),
        )
        return initial.copy(
            isLoadingReadReceipts = false,
            readReceipts = oracleRowsForDetails(owner, members, receipts),
            groupReadCounts = initial.groupReadCounts + (messageId to ReadCountUi(read, total)),
        )
    }

    private fun oracleLoadCount(
        initial: ChatDetailUiState,
        owner: String,
        messageId: String,
        receipts: List<MessageReceipt>,
        force: Boolean,
    ): ChatDetailUiState {
        if (messageId.isBlank() || owner.isBlank()) return initial
        if (!force && messageId in initial.groupReadCounts) return initial
        val readReceipts = receipts.filter { it.readAt != null }
        val members = initial.chat?.participants.orEmpty()
        val (read, total) = oracleComputeGroupReadCount(
            viewerId = owner,
            memberIds = members.map { it.id },
            receiptUserIds = readReceipts.map { it.recipientUserId },
        )
        return initial.copy(
            groupReadCounts = initial.groupReadCounts + (messageId to ReadCountUi(read, total)),
        )
    }

    private fun oraclePrefetch(initial: ChatDetailUiState, owner: String, receiptsByMessage: Map<String, List<MessageReceipt>>): ChatDetailUiState {
        if (!initial.chatIsGroup || owner.isBlank()) return initial
        // receiptsEnabled is handled by the caller (oracle is only invoked when on).
        val recentIds = linkedSetOf<String>()
        for (m in initial.messages.takeLast(20)) recentIds.add(m.id)
        var current = initial.copy(
            groupReadCounts = initial.groupReadCounts.filterKeys { it in recentIds },
        )
        val prefetchMessages = initial.messages.map { m ->
            PrefetchMessage(
                id = m.id,
                senderId = m.senderId,
                eligibleForGroupReadCount = m.type != MessageType.SK_DIST &&
                    m.status != MessageStatus.SENDING &&
                    m.status != MessageStatus.FAILED,
            )
        }
        for (id in oracleOutgoingPrefetchIds(owner, prefetchMessages)) {
            current = oracleLoadCount(current, owner, id, receiptsByMessage[id].orEmpty(), force = true)
        }
        return current
    }

    private fun oracleObserveEmission(
        initial: ChatDetailUiState,
        owner: String,
        receipts: List<MessageReceipt>,
    ): ChatDetailUiState {
        if (!initial.chatIsGroup) return initial
        val recentOwnIds = linkedSetOf<String>()
        for (m in initial.messages) {
            if (m.senderId == owner && m.type != MessageType.SK_DIST) recentOwnIds.add(m.id)
        }
        val recent = recentOwnIds.toList().takeLast(20).toSet()
        val readUsersByMessage = mutableMapOf<String, MutableList<String>>()
        for (r in receipts) {
            if (r.messageId in recent && r.readAt != null) {
                readUsersByMessage.getOrPut(r.messageId) { mutableListOf() }.add(r.recipientUserId)
            }
        }
        val memberIds = initial.chat?.participants.orEmpty().map { it.id }
        val counts = mutableMapOf<String, ReadCountUi>()
        for (messageId in recent) {
            val (read, total) = oracleComputeGroupReadCount(
                viewerId = owner,
                memberIds = memberIds,
                receiptUserIds = readUsersByMessage[messageId].orEmpty(),
            )
            counts[messageId] = ReadCountUi(read, total)
        }
        return initial.copy(
            groupReadCounts = initial.groupReadCounts.filterKeys { it in recent } + counts,
        )
    }

    private fun assertFinalState(
        seen: List<ChatDetailUiState>,
        want: ChatDetailUiState,
        where: String,
    ) {
        val last = seen.lastOrNull()
        assertNotNull(last, "$where: expected at least one state update")
        assertEquals(want.isLoadingReadReceipts, last.isLoadingReadReceipts, "$where loading")
        assertEquals(want.readReceipts, last.readReceipts, "$where receipts")
        assertEquals(want.groupReadCounts, last.groupReadCounts, "$where counts")
        assertEquals(want.groupEncryptionWarning, last.groupEncryptionWarning, "$where warning")
    }

    private val memberPool = listOf("me", "u2", "u3", "u4", "u5")
    private val rolePool = listOf<String?>(null, "OWNER", "ADMIN", "owner", " admin ", "MEMBER", "", "  ")
    private val typePool = listOf(MessageType.TEXT, MessageType.IMAGE, MessageType.SK_DIST, MessageType.VIDEO)
    private val statusPool = listOf(MessageStatus.SENT, MessageStatus.SENDING, MessageStatus.FAILED, MessageStatus.DELIVERED)

    private fun randomMessages(rnd: Random, n: Int): List<Message> =
        List(n) { i ->
            message(
                id = listOf("m1", "m2", "m3", "m4", "m5").random(rnd) + "_$i",
                senderId = memberPool.random(rnd),
                type = typePool.random(rnd),
                status = statusPool.random(rnd),
            )
        }

    private fun randomReceipts(rnd: Random, messageIds: List<String>): List<MessageReceipt> {
        // No messages, no receipts to reference.
        if (messageIds.isEmpty()) return emptyList()
        return List(rnd.nextInt(0, 6)) {
            MessageReceipt(
                ownerUserId = "me",
                messageId = messageIds.random(rnd),
                conversationId = "c1",
                recipientUserId = (memberPool + listOf("ghost", "")).random(rnd),
                deliveredAt = listOf<Long?>(null, 5L).random(rnd),
                readAt = listOf<Long?>(null, 10L, 20L).random(rnd),
                playedAt = listOf<Long?>(null, 30L).random(rnd),
                updatedAt = 100L,
            )
        }
    }

    @Test
    fun loadDetailsRandomOracle() = runTest(dispatcher) {
        val rnd = Random(215201)
        repeat(200) { iter ->
            val messages = randomMessages(rnd, rnd.nextInt(0, 5))
            val participants = (listOf(user("me")) + memberPool.filter { it != "me" }.shuffled(rnd).take(rnd.nextInt(0, 4)).map { user(it, rnd.nextBoolean()) })
            val role = rolePool.random(rnd)
            val isGroup = rnd.nextInt(10) < 8
            val initial = state(messages = messages, participants = participants, isGroup = isGroup, role = role)
            val owner = listOf("me", "", "  ").random(rnd)
            val enabled = rnd.nextInt(10) < 8
            val source = FakeReceiptSource()
            source.receipts += randomReceipts(rnd, messages.map { it.id } + "missing")
            source.throwOnGet = if (rnd.nextInt(10) < 2) RuntimeException("db down") else null
            val targetId = (messages.map { it.id } + listOf("missing", "")).random(rnd)
            val (coordinator, seen, _) = coordinator(source, initial, owner = owner, receiptsEnabled = enabled)
            val where = "iter=$iter target=<$targetId> owner=<$owner> enabled=$enabled " +
                "group=$isGroup role=<$role> throw=${source.throwOnGet != null}"
            coordinator.loadDetails(targetId)
            awaitQuiescence()
            val receiptsForTarget = source.receipts.filter { it.messageId == targetId }
            val want = oracleLoadDetails(initial, owner, enabled, targetId, receiptsForTarget, source.throwOnGet)
            assertFinalState(seen, want, where)
            if (!enabled || owner.isBlank()) {
                assertEquals(0, source.getCalls, "$where: gated load must not read")
            }
        }
    }

    @Test
    fun prefetchAndLoadCountRandomOracle() = runTest(dispatcher) {
        val rnd = Random(215202)
        repeat(200) { iter ->
            val messages = randomMessages(rnd, rnd.nextInt(0, 30))
            val participants = listOf(user("me")) + memberPool.filter { it != "me" }.shuffled(rnd).take(rnd.nextInt(1, 4)).map { user(it) }
            val existingCounts = (messages.map { it.id } + listOf("stale-1", "stale-2"))
                .shuffled(rnd).take(rnd.nextInt(0, 4))
                .associateWith { ReadCountUi(rnd.nextInt(0, 3), rnd.nextInt(0, 3)) }
            val initial = state(messages = messages, participants = participants, isGroup = rnd.nextInt(10) < 8, counts = existingCounts)
            val owner = listOf("me", "", "  ").random(rnd)
            val enabled = rnd.nextInt(10) < 8
            val source = FakeReceiptSource()
            source.receipts += randomReceipts(rnd, messages.map { it.id })
            val (coordinator, seen, current) = coordinator(source, initial, owner = owner, receiptsEnabled = enabled)
            var want = initial
            val where = "iter=$iter owner=<$owner> enabled=$enabled group=${initial.chatIsGroup} n=${messages.size}"
            repeat(rnd.nextInt(1, 4)) { step ->
                if (rnd.nextBoolean()) {
                    coordinator.prefetchRecentGroupCounts()
                    // The oracle models prefetch only when its gates pass; the
                    // coordinator returns early otherwise, so the state is unchanged.
                    if (initial.chatIsGroup && enabled && owner.isNotBlank()) {
                        val byMessage = source.receipts.groupBy { it.messageId }
                        want = oraclePrefetch(want, owner, byMessage)
                    }
                } else {
                    val id = (messages.map { it.id } + listOf("missing", "", "stale-1")).random(rnd)
                    val force = rnd.nextBoolean()
                    coordinator.loadCount(id, force = force)
                    want = oracleLoadCount(want, owner, id, source.receipts.filter { it.messageId == id }, force)
                }
                awaitQuiescence()
                val last = seen.lastOrNull() ?: current()
                assertEquals(want.groupReadCounts, last.groupReadCounts, "$where step=$step counts")
            }
        }
    }

    @Test
    fun observeFlowRandomOracle() = runTest(dispatcher) {
        val rnd = Random(215203)
        repeat(150) { iter ->
            val messages = randomMessages(rnd, rnd.nextInt(0, 25))
            val participants = listOf(user("me")) + memberPool.filter { it != "me" }.shuffled(rnd).take(rnd.nextInt(1, 4)).map { user(it) }
            val isGroup = rnd.nextInt(10) < 8
            val initial = state(messages = messages, participants = participants, isGroup = isGroup)
            val owner = listOf("me", "", "  ").random(rnd)
            val enabled = rnd.nextInt(10) < 8
            val source = FakeReceiptSource()
            val (coordinator, seen, current) = coordinator(source, initial, owner = owner, receiptsEnabled = enabled)
            val convId = listOf("c1", "", "  ").random(rnd)
            val job: Job? = coordinator.observe(convId)
            awaitQuiescence()
            val where = "iter=$iter conv=<$convId> owner=<$owner> enabled=$enabled group=$isGroup"
            if (owner.isBlank() || convId.isBlank()) {
                assertNull(job, "$where: blank owner/conversation returns no job")
                assertEquals(0, source.observeCalls, "$where: no subscription")
            } else {
                assertNotNull(job, "$where: observe must return a job")
                assertTrue(job.isActive, "$where: job active")
                assertEquals(1, source.observeCalls, "$where: one subscription")
                var want = initial
                repeat(rnd.nextInt(1, 4)) { step ->
                    val emission = randomReceipts(rnd, messages.map { it.id })
                    source.observed.value = emission
                    awaitQuiescence()
                    if (isGroup && enabled) {
                        want = oracleObserveEmission(want, owner, emission)
                    }
                    val last = seen.lastOrNull() ?: current()
                    assertEquals(want.groupReadCounts, last.groupReadCounts, "$where step=$step counts")
                }
                job.cancel()
            }
        }
    }

    @Test
    fun pinnedReceiptBoundaries() = runTest(dispatcher) {
        // Disabled switch: loadDetails and prefetch never touch the database.
        run {
            val source = FakeReceiptSource()
            val (coordinator, _, _) = coordinator(source, state(), receiptsEnabled = false)
            coordinator.loadDetails("m1")
            assertEquals(0, source.getCalls, "receipts off means no reads")
            coordinator.prefetchRecentGroupCounts()
            assertEquals(0, source.getCalls, "prefetch respects the switch too")
        }
        // Non-sender in a 1:1 chat never sees receipts; a group OWNER may.
        run {
            val source = FakeReceiptSource()
            source.receipts += MessageReceipt(
                ownerUserId = "me", messageId = "m1", conversationId = "c1",
                recipientUserId = "u2", readAt = 100L, updatedAt = 100L,
            )
            val base = state(
                messages = listOf(message("m1", "u2", MessageType.TEXT, MessageStatus.SENT)),
                isGroup = false,
            )
            val (coordinator, _, _) = coordinator(source, base)
            coordinator.loadDetails("m1")
            assertEquals(0, source.getCalls, "non-sender in 1:1 must not query")
        }
        run {
            val source = FakeReceiptSource()
            source.receipts += MessageReceipt(
                ownerUserId = "me", messageId = "m1", conversationId = "c1",
                recipientUserId = "u2", readAt = 100L, updatedAt = 100L,
            )
            val base = state(
                messages = listOf(message("m1", "u2", MessageType.TEXT, MessageStatus.SENT)),
                role = " admin ",
            )
            val (coordinator, seen, _) = coordinator(source, base)
            coordinator.loadDetails("m1")
            awaitQuiescence()
            assertEquals(1, source.getCalls, "group ADMIN may inspect any message")
            assertEquals(2, seen.last().readReceipts.size, "rows cover every member but the viewer")
            assertEquals(1, seen.last().groupReadCounts["m1"]?.read)
            assertEquals(2, seen.last().groupReadCounts["m1"]?.total)
        }
        // A read failure surfaces as a diagnosable warning, never swallowed.
        run {
            val source = FakeReceiptSource().apply { throwOnGet = IllegalStateException("db exploded") }
            val base = state(messages = listOf(message("m1", "me", MessageType.TEXT, MessageStatus.SENT)))
            val (coordinator, seen, _) = coordinator(source, base)
            coordinator.loadDetails("m1")
            awaitQuiescence()
            val last = seen.lastOrNull()
            assertNotNull(last, "failure must still update the UI state")
            assertFalse(last.isLoadingReadReceipts, "loading must settle after failure")
            assertEquals("读不到已读状态", last.groupEncryptionWarning)
            assertTrue(last.readReceipts.isEmpty())
            assertTrue(last.groupReadCounts.isEmpty())
        }
        // Loading details for a message that is not in the timeline still queries
        // (the gate only applies when the target exists) and still records a count.
        run {
            val source = FakeReceiptSource()
            source.receipts += MessageReceipt(
                ownerUserId = "me", messageId = "ghost", conversationId = "c1",
                recipientUserId = "u2", readAt = 5L, updatedAt = 5L,
            )
            val (coordinator, seen, _) = coordinator(source, state())
            coordinator.loadDetails("ghost")
            awaitQuiescence()
            assertEquals(1, source.getCalls, "missing target does not gate the query")
            assertEquals(1, seen.last().groupReadCounts["ghost"]?.read)
        }
        // Prefetch window: only the last 20 messages keep counts, only the newest
        // 8 own deliverable messages are fetched.
        run {
            val source = FakeReceiptSource()
            val many = (1..25).map { i ->
                message("m$i", "me", MessageType.TEXT, MessageStatus.SENT)
            }
            val counts = (1..25).associate { "m$it" to ReadCountUi(1, 2) }
            val base = state(messages = many, counts = counts)
            val (coordinator, seen, _) = coordinator(source, base)
            coordinator.prefetchRecentGroupCounts()
            awaitQuiescence()
            val kept = seen.last().groupReadCounts.keys
            assertEquals((6..25).map { "m$it" }.toSet(), kept, "only the last 20 keep counts")
            assertEquals(8, source.getCalls, "at most 8 prefetch reads")
            val want = oraclePrefetch(base, "me", source.receipts.groupBy { it.messageId })
            assertEquals(want.groupReadCounts, seen.last().groupReadCounts)
        }
        // Group count denominator excludes the viewer; with no other members the
        // fallback is (readers, readers).
        run {
            val source = FakeReceiptSource()
            source.receipts += listOf(
                MessageReceipt("me", "m1", "c1", "ghost", readAt = 10L, updatedAt = 10L),
                MessageReceipt("me", "m1", "c1", "me", readAt = 11L, updatedAt = 11L),
            )
            val base = state(messages = listOf(message("m1", "me", MessageType.TEXT, MessageStatus.SENT)), participants = listOf(user("me")))
            val (coordinator, seen, _) = coordinator(source, base)
            coordinator.loadDetails("m1")
            awaitQuiescence()
            assertEquals(1, seen.last().groupReadCounts["m1"]?.read, "only non-viewer readers count")
            assertEquals(1, seen.last().groupReadCounts["m1"]?.total, "fallback denominator is readers")
        }
        // loadCount skips an already-known id unless forced.
        run {
            val source = FakeReceiptSource()
            source.receipts += MessageReceipt("me", "m1", "c1", "u2", readAt = 10L, updatedAt = 10L)
            val base = state(
                messages = listOf(message("m1", "me", MessageType.TEXT, MessageStatus.SENT)),
                counts = mapOf("m1" to ReadCountUi(9, 9)),
            )
            val (coordinator, seen, current) = coordinator(source, base)
            coordinator.loadCount("m1")
            awaitQuiescence()
            assertEquals(0, source.getCalls, "cached count is not re-read")
            // No state update happens on the skip, so read the live state.
            assertEquals(9, current().groupReadCounts["m1"]?.read)
            coordinator.loadCount("m1", force = true)
            awaitQuiescence()
            assertEquals(1, source.getCalls, "forced count re-reads")
            assertEquals(1, seen.last().groupReadCounts["m1"]?.read)
        }
        // clear() resets the receipt surface and nothing else.
        run {
            val source = FakeReceiptSource()
            val base = state(
                messages = listOf(message("m1", "me", MessageType.TEXT, MessageStatus.SENT)),
                counts = mapOf("m1" to ReadCountUi(1, 2)),
            )
            val (coordinator, seen, _) = coordinator(source, base)
            coordinator.clear()
            val last = seen.lastOrNull()
            assertNotNull(last)
            assertTrue(last.readReceipts.isEmpty())
            assertFalse(last.isLoadingReadReceipts)
            assertEquals(1, last.groupReadCounts["m1"]?.read, "clear leaves group counts alone")
        }
    }
}
