package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat
import com.maodouchat.core.session.OwnerSessionSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// ---------- oracle ----------

private fun encStr213a(s: String): String {
    val out = StringBuilder()
    for (ch in s) out.append("%04x".format(ch.code))
    return out.toString()
}

private fun bit213a(b: Boolean): String = if (b) "1" else "0"

private fun opt213a(s: String?): String = s?.let { encStr213a(it) } ?: "~"

// op kind：0 start，1 load，2 dismiss，3 dismissAll，4 archive。
// loadFault：0 成功、1 抛 RT、2 抛 CE。refreshFault：0 成功、1 抛 RT、2 抛 CE。
// persistFault：0 成功、1 抛 RT、2 抛 CE。
private data class ArcOp213a(
    val kind: Int,
    val chatId: String = "",
)

private data class ArcCase213a(
    val owner: String = "u1",
    val sessFlipAfter: Int = 999,
    val initialSuggestions: List<ArchiveSuggestion> = emptyList(),
    val chats: List<Chat> = emptyList(),
    val dismissedLoad: List<String> = emptyList(),
    val refreshList: List<ArchiveSuggestion> = emptyList(),
    val loadFault: Int = 0,
    val refreshFault: Int = 0,
    val persistFault: Int = 0,
    val ops: List<ArcOp213a> = emptyList(),
)

private fun suggEnc213a(list: List<ArchiveSuggestion>): String =
    list.joinToString("|") { encStr213a(it.chatId) + ":" + it.score + ":" + encStr213a(it.reason) }

private fun arcOracle213a(c: ArcCase213a): String {
    val effects = mutableListOf<String>()
    var suggestions = c.initialSuggestions
    val dismissed = mutableSetOf<String>()
    var sessCalls = 0
    fun stateEnc(): String = suggEnc213a(suggestions)
    fun update(transform: (List<ArchiveSuggestion>) -> List<ArchiveSuggestion>) {
        suggestions = transform(suggestions)
        effects += "ST:" + stateEnc()
    }
    fun warn(msg: String, errClass: String?, errMsg: String?) {
        effects += "WARN:" + encStr213a(msg) + ":" + opt213a(errClass) + ":" + opt213a(errMsg)
    }
    fun isCurrent(): Boolean {
        val idx = sessCalls++
        val r = idx < c.sessFlipAfter
        effects += "CALL:isCurrent:" + idx + ":" + bit213a(r)
        return r
    }
    fun persist(chatId: String) {
        val userId = c.owner
        if (userId.isBlank()) return
        effects += "CALL:persist:" + encStr213a(userId) + ":" + encStr213a(chatId)
        when (c.persistFault) {
            1 -> warn("persist archive dismissal failed for $chatId", null, null)
            2 -> effects += "THROW:CancellationException"
            else -> {}
        }
    }
    fun persistAll(ids: List<String>) {
        val userId = c.owner
        if (userId.isBlank()) return
        for (chatId in ids) {
            effects += "CALL:persist:" + encStr213a(userId) + ":" + encStr213a(chatId)
            when (c.persistFault) {
                1 -> {
                    warn("persist archive dismissals failed", null, null)
                    return
                }
                2 -> {
                    effects += "THROW:CancellationException"
                    return
                }
                else -> {}
            }
        }
    }
    fun dismiss(chatId: String) {
        if (chatId.isBlank()) return
        dismissed += chatId
        persist(chatId)
        update { cur -> cur.filter { it.chatId != chatId } }
    }
    fun start() {
        val userId = c.owner
        if (userId.isBlank()) return
        effects += "CALL:loadDismissed:" + encStr213a(userId)
        val ids: List<String> = when (c.loadFault) {
            1 -> return
            2 -> {
                effects += "THROW:CancellationException"
                return
            }
            else -> c.dismissedLoad
        }
        if (ids.isEmpty()) return
        dismissed += ids
        update { cur -> cur.filter { it.chatId !in dismissed } }
    }
    fun load() {
        val owner = c.owner
        if (owner.isBlank()) return
        effects += "CALL:ownerSession:" + encStr213a(owner)
        if (!isCurrent()) return
        effects += "CALL:refresh"
        val fresh: List<ArchiveSuggestion> = when (c.refreshFault) {
            1 -> {
                warn("loadArchiveSuggestions failed", "RuntimeException", "boom")
                emptyList()
            }
            2 -> {
                effects += "THROW:CancellationException"
                return
            }
            else -> c.refreshList
        }
        if (!isCurrent()) return
        update { fresh.filter { it.chatId !in dismissed } }
    }
    fun dismissAll() {
        val ids = suggestions.map { it.chatId }.filter { it.isNotBlank() }
        if (ids.isEmpty()) return
        dismissed += ids
        persistAll(ids)
        update { emptyList() }
    }
    fun archive(op: ArcOp213a) {
        val chat = Chat(id = op.chatId)
        val freshChat = c.chats.firstOrNull { it.id == chat.id }
        if (freshChat != null && !freshChat.archived) {
            effects += "CALL:archive:" + encStr213a(chat.id)
        }
        dismiss(chat.id)
    }
    for (op in c.ops) {
        try {
            when (op.kind) {
                0 -> start()
                1 -> load()
                2 -> dismiss(op.chatId)
                3 -> dismissAll()
                else -> archive(op)
            }
        } catch (e: Exception) {
            effects += "THROW:" + e.javaClass.simpleName
        }
        effects += "FIN:" + stateEnc()
    }
    return effects.joinToString(",")
}

private fun arcProd213a(c: ArcCase213a): String {
    val effects = mutableListOf<String>()
    var suggestions = c.initialSuggestions
    var sessCalls = 0
    // 生产侧 dismissed 集合是私有的、不可观测；它只通过建议过滤体现，
    // 所以状态快照只取建议列表。
    fun stateEnc(): String = suggEnc213a(suggestions)
    val handler = CoroutineExceptionHandler { _, e ->
        effects += "THROW:" + e.javaClass.simpleName
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + handler)
    fun drain() {
        runBlocking {
            repeat(100) {
                val kids = scope.coroutineContext[Job]?.children?.toList() ?: emptyList()
                if (kids.isEmpty()) return@runBlocking
                for (child in kids) runCatching { child.join() }
            }
        }
    }
    val coordinator = ChatListArchiveSuggestionCoordinator(
        scope = scope,
        getArchiveSuggestions = { suggestions },
        updateArchiveSuggestions = { transform ->
            suggestions = transform(suggestions)
            effects += "ST:" + stateEnc()
        },
        getChats = { c.chats },
        logWarning = { msg, err ->
            effects += "WARN:" + encStr213a(msg) + ":" + opt213a(err?.javaClass?.simpleName) + ":" + opt213a(err?.message)
        },
        ownerUserId = { c.owner },
        ownerSession = { uid ->
            effects += "CALL:ownerSession:" + encStr213a(uid)
            OwnerSessionSnapshot(uid, 1)
        },
        isOwnerSessionCurrent = {
            val idx = sessCalls++
            val r = idx < c.sessFlipAfter
            effects += "CALL:isCurrent:" + idx + ":" + bit213a(r)
            r
        },
        loadDismissedIds = { uid ->
            effects += "CALL:loadDismissed:" + encStr213a(uid)
            when (c.loadFault) {
                1 -> throw RuntimeException("boom")
                2 -> throw CancellationException("cancel-boom")
                else -> c.dismissedLoad
            }
        },
        addDismissal = { uid, chatId, _ ->
            effects += "CALL:persist:" + encStr213a(uid) + ":" + encStr213a(chatId)
            when (c.persistFault) {
                1 -> throw RuntimeException("boom")
                2 -> throw CancellationException("cancel-boom")
            }
        },
        refreshSuggestions = {
            effects += "CALL:refresh"
            when (c.refreshFault) {
                1 -> throw RuntimeException("boom")
                2 -> throw CancellationException("cancel-boom")
                else -> c.refreshList
            }
        },
        onArchiveChat = { chat ->
            effects += "CALL:archive:" + encStr213a(chat.id)
        },
        ioDispatcher = Dispatchers.Unconfined,
    )
    for (op in c.ops) {
        try {
            when (op.kind) {
                0 -> coordinator.start()
                1 -> coordinator.loadArchiveSuggestions()
                2 -> coordinator.dismissArchiveSuggestion(op.chatId)
                3 -> coordinator.dismissAllArchiveSuggestions()
                else -> coordinator.archiveChatFromSuggestion(Chat(id = op.chatId))
            }
        } catch (e: Exception) {
            effects += "THROW:" + e.javaClass.simpleName
        }
        drain()
        effects += "FIN:" + stateEnc()
    }
    return effects.joinToString(",")
}

private val ARC_IDS213a = listOf("", " ", "c1", "c2", "c3", "\u00A0", "\u2000", "\u3000", "\uFEFF", "  c1  ", "c\n1", "c1\u00A0")
private val ARC_REASONS213a = listOf("", " ", "quiet", "old", "\u00A0", "muted")

private fun randomArcSuggestion213a(r: Random): ArchiveSuggestion = ArchiveSuggestion(
    chatId = ARC_IDS213a[r.nextInt(ARC_IDS213a.size)],
    score = listOf(-1, 0, 1, 5, 99)[r.nextInt(5)],
    reason = ARC_REASONS213a[r.nextInt(ARC_REASONS213a.size)],
)

private fun randomArcOp213a(r: Random): ArcOp213a = ArcOp213a(
    kind = r.nextInt(5),
    chatId = ARC_IDS213a[r.nextInt(ARC_IDS213a.size)],
)

private fun randomArcCase213a(r: Random): ArcCase213a = ArcCase213a(
    owner = listOf("u1", "", " ", "me", "\u00A0")[r.nextInt(5)],
    sessFlipAfter = listOf(0, 1, 2, 3, 999)[r.nextInt(5)],
    initialSuggestions = List(r.nextInt(0, 4)) { randomArcSuggestion213a(r) },
    chats = List(r.nextInt(0, 4)) {
        Chat(id = ARC_IDS213a[r.nextInt(ARC_IDS213a.size)], archived = r.nextBoolean())
    },
    dismissedLoad = List(r.nextInt(0, 4)) { ARC_IDS213a[r.nextInt(ARC_IDS213a.size)] },
    refreshList = List(r.nextInt(0, 4)) { randomArcSuggestion213a(r) },
    loadFault = r.nextInt(3),
    refreshFault = r.nextInt(3),
    persistFault = r.nextInt(3),
    ops = List(r.nextInt(0, 9)) { randomArcOp213a(r) },
)

private fun boundaryArcCase213a(r: Random): ArcCase213a {
    val base = ArcCase213a(
        initialSuggestions = listOf(ArchiveSuggestion("c1", 5, "quiet"), ArchiveSuggestion("c2", 1, "old")),
        chats = listOf(Chat(id = "c1"), Chat(id = "c2", archived = true)),
        dismissedLoad = listOf("c2"),
        refreshList = listOf(ArchiveSuggestion("c1", 5, "quiet"), ArchiveSuggestion("c3", 2, "old")),
    )
    return when (r.nextInt(28)) {
        0 -> base.copy(ops = listOf(ArcOp213a(0)))
        1 -> base.copy(ops = listOf(ArcOp213a(0)), owner = "")
        2 -> base.copy(ops = listOf(ArcOp213a(0)), owner = " ")
        3 -> base.copy(ops = listOf(ArcOp213a(0)), loadFault = 1)
        4 -> base.copy(ops = listOf(ArcOp213a(0)), loadFault = 2)
        5 -> base.copy(ops = listOf(ArcOp213a(0)), dismissedLoad = emptyList())
        6 -> base.copy(ops = listOf(ArcOp213a(1)))
        7 -> base.copy(ops = listOf(ArcOp213a(1)), owner = "")
        8 -> base.copy(ops = listOf(ArcOp213a(1)), sessFlipAfter = 0)
        9 -> base.copy(ops = listOf(ArcOp213a(1)), sessFlipAfter = 1)
        10 -> base.copy(ops = listOf(ArcOp213a(1)), refreshFault = 1)
        11 -> base.copy(ops = listOf(ArcOp213a(1)), refreshFault = 2)
        12 -> base.copy(ops = listOf(ArcOp213a(2, chatId = "")))
        13 -> base.copy(ops = listOf(ArcOp213a(2, chatId = " ")))
        14 -> base.copy(ops = listOf(ArcOp213a(2, chatId = "\u00A0")))
        15 -> base.copy(ops = listOf(ArcOp213a(2, chatId = "\u2000")))
        16 -> base.copy(ops = listOf(ArcOp213a(2, chatId = "\uFEFF")))
        17 -> base.copy(ops = listOf(ArcOp213a(2, chatId = "c1")))
        18 -> base.copy(ops = listOf(ArcOp213a(2, chatId = "c1")), persistFault = 1)
        19 -> base.copy(ops = listOf(ArcOp213a(2, chatId = "c1")), persistFault = 2)
        20 -> base.copy(ops = listOf(ArcOp213a(3)))
        21 -> base.copy(ops = listOf(ArcOp213a(3)), initialSuggestions = emptyList())
        22 -> base.copy(ops = listOf(ArcOp213a(3)), persistFault = 1)
        23 -> base.copy(ops = listOf(ArcOp213a(3)), persistFault = 2)
        24 -> base.copy(ops = listOf(ArcOp213a(4, chatId = "c1")))
        25 -> base.copy(ops = listOf(ArcOp213a(4, chatId = "c2")))
        26 -> base.copy(ops = listOf(ArcOp213a(4, chatId = "c9")))
        else -> base.copy(ops = listOf(ArcOp213a(4, chatId = "")))
    }
}

// ---------- tests ----------

class ChatListArchiveSuggestionCoordinatorFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(213101)
        repeat(300) {
            val c = randomArcCase213a(r)
            assertEquals(arcOracle213a(c), arcProd213a(c))
        }
    }

    @Test
    fun boundaryCases() {
        val r = Random(213102)
        repeat(200) {
            val c = boundaryArcCase213a(r)
            assertEquals(arcOracle213a(c), arcProd213a(c))
        }
    }

    @Test
    fun pinnedCases() {
        val base = ArcCase213a(
            initialSuggestions = listOf(ArchiveSuggestion("c1", 5, "quiet"), ArchiveSuggestion("c2", 1, "old")),
            chats = listOf(Chat(id = "c1"), Chat(id = "c2", archived = true)),
            dismissedLoad = listOf("c2"),
            refreshList = listOf(ArchiveSuggestion("c1", 5, "quiet"), ArchiveSuggestion("c3", 2, "old")),
        )
        val cases = listOf(
            base.copy(ops = listOf(ArcOp213a(0))),
            base.copy(ops = listOf(ArcOp213a(0)), owner = ""),
            base.copy(ops = listOf(ArcOp213a(0)), owner = " "),
            base.copy(ops = listOf(ArcOp213a(0)), loadFault = 1),
            base.copy(ops = listOf(ArcOp213a(0)), loadFault = 2),
            base.copy(ops = listOf(ArcOp213a(0)), dismissedLoad = emptyList()),
            base.copy(ops = listOf(ArcOp213a(1))),
            base.copy(ops = listOf(ArcOp213a(1)), sessFlipAfter = 0),
            base.copy(ops = listOf(ArcOp213a(1)), sessFlipAfter = 1),
            base.copy(ops = listOf(ArcOp213a(1)), refreshFault = 1),
            base.copy(ops = listOf(ArcOp213a(1)), refreshFault = 2),
            base.copy(ops = listOf(ArcOp213a(2, chatId = ""))),
            base.copy(ops = listOf(ArcOp213a(2, chatId = "\u00A0"))),
            base.copy(ops = listOf(ArcOp213a(2, chatId = "\u2000"))),
            base.copy(ops = listOf(ArcOp213a(2, chatId = "\uFEFF"))),
            base.copy(ops = listOf(ArcOp213a(2, chatId = "c1")), persistFault = 1),
            base.copy(ops = listOf(ArcOp213a(2, chatId = "c1")), persistFault = 2),
            base.copy(ops = listOf(ArcOp213a(3))),
            base.copy(ops = listOf(ArcOp213a(3)), persistFault = 2),
            base.copy(ops = listOf(ArcOp213a(4, chatId = "c1"))),
            base.copy(ops = listOf(ArcOp213a(4, chatId = "c2"))),
            base.copy(ops = listOf(ArcOp213a(4, chatId = "c9"))),
            base.copy(ops = listOf(ArcOp213a(0), ArcOp213a(1), ArcOp213a(2, chatId = "c1"), ArcOp213a(3), ArcOp213a(4, chatId = "c1"))),
            base.copy(ops = emptyList()),
        )
        for (c in cases) {
            assertEquals(arcOracle213a(c), arcProd213a(c))
        }
    }
}
