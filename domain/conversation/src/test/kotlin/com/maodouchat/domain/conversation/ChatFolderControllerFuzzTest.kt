package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.ChatFolderDto
import com.maodouchat.core.model.ChatFoldersSyncResponse
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

/**
 * Fuzz / random-oracle tests for [ChatFolderController] (checklist line 931,
 * 215th block). Test-only, zero production changes.
 *
 * The oracle reimplements the controller's behaviour from scratch: the
 * [ChatFolderPolicy] operations (explicit loops, a swap map for moveFolder),
 * secret-chat stripping, selected-folder survival, the cloud-sync decision
 * tree and the push payloads. A Python mini-model differentially checks this
 * oracle against an independent reimplementation on random op sequences
 * (0 diffs). Created folders get a UUID in production, so comparisons mask
 * any id that did not exist before the op to "NEW".
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatFolderControllerFuzzTest {

    private val dispatcher = StandardTestDispatcher()

    private class State {
        var folders: List<ChatFolder> = emptyList()
        var selectedFolderId: String? = null
        var secretChatIds: Set<String> = emptySet()
        var chats: List<Chat> = emptyList()
        var unreadPriorityEnabled: Boolean = true
        var localFolders: List<ChatFolder> = emptyList()
        var localUnreadPriority: Boolean = false
        var ownerId: String = "owner-1"
        var hasSession: Boolean = true
        var sessionMayContinue: Boolean = true
        var foldersEnabled: Boolean = true
        var remoteResult: Result<ChatFoldersSyncResponse> =
            Result.success(ChatFoldersSyncResponse())
        var fetchCalls: Int = 0
        var pushed: List<ChatFolderDto>? = null
        var pushCalls: Int = 0
        var pushResult: Result<ChatFoldersSyncResponse> =
            Result.success(ChatFoldersSyncResponse())
    }

    private fun CoroutineScope.buildController(state: State) = ChatFolderController(
        scope = this,
        getFolders = { state.folders },
        updateFolders = { state.folders = it },
        getSelectedFolderId = { state.selectedFolderId },
        updateSelectedFolderId = { state.selectedFolderId = it },
        getSecretChatIds = { state.secretChatIds },
        getChats = { state.chats },
        updateUnreadPriorityEnabled = { state.unreadPriorityEnabled = it },
        getLocalFolders = { state.localFolders },
        setLocalFolders = { state.localFolders = it },
        isUnreadPriorityEnabled = { state.localUnreadPriority },
        persistUnreadPriorityEnabled = { state.localUnreadPriority = it },
        foldersEnabled = { state.foldersEnabled },
        ownerUserId = { state.ownerId },
        hasSession = { state.hasSession },
        sessionMayContinue = { state.sessionMayContinue },
        fetchRemoteFolders = { state.fetchCalls++; state.remoteResult },
        pushRemoteFolders = { folders ->
            state.pushCalls++
            state.pushed = folders
            state.pushResult
        },
    )

    // ---------- policy oracle (independent reimplementation) ----------

    private val blankUnits = setOf(
        0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x1C, 0x1D, 0x1E, 0x1F, 0x20,
        0xA0, 0x1680,
        0x2000, 0x2001, 0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007,
        0x2008, 0x2009, 0x200A,
        0x2028, 0x2029, 0x202F, 0x205F, 0x3000
    )

    private fun isKotlinWhitespace(ch: Char): Boolean = ch.code in blankUnits

    private fun isAsciiWhitespace(ch: Char): Boolean =
        ch == ' ' || ch == '\t' || ch == '\n' || ch == '\u000B' || ch == '\u000C' || ch == '\r'

    // normalizeName by hand: Kotlin trim, collapse each run of ASCII whitespace
    // to one space (Java \s is ASCII-only), take the first 48 chars.
    private fun oracleNormalizeName(raw: String?): String {
        val s = raw ?: ""
        var start = 0
        var end = s.length
        while (start < end && isKotlinWhitespace(s[start])) start++
        while (end > start && isKotlinWhitespace(s[end - 1])) end--
        val out = StringBuilder()
        var i = start
        while (i < end) {
            if (isAsciiWhitespace(s[i])) {
                out.append(' ')
                while (i < end && isAsciiWhitespace(s[i])) i++
            } else {
                out.append(s[i])
                i++
            }
        }
        return out.toString().take(ChatFolderPolicy.MAX_NAME_LEN)
    }

    private fun compareCodePointIgnoreCase(c1: Int, c2: Int): Boolean {
        if (c1 == c2) return true
        val u1 = Character.toUpperCase(c1)
        val u2 = Character.toUpperCase(c2)
        if (u1 == u2) return true
        return Character.toLowerCase(u1) == Character.toLowerCase(u2)
    }

    // Case-insensitive equality, exact here because generated names are BMP-only.
    private fun equalsIgnoreCase(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var ai = 0
        var bi = 0
        while (ai < a.length) {
            val ac = a.codePointAt(ai)
            val bc = b.codePointAt(bi)
            if (!compareCodePointIgnoreCase(ac, bc)) return false
            ai += Character.charCount(ac)
            bi += Character.charCount(bc)
        }
        return true
    }

    private fun oracleIsSystemFilter(folderId: String?): Boolean =
        folderId == ChatFolderPolicy.SYSTEM_GROUPS_ID ||
            folderId == ChatFolderPolicy.SYSTEM_DIRECT_ID ||
            folderId == ChatFolderPolicy.SYSTEM_UNREAD_ID ||
            folderId == ChatFolderPolicy.SYSTEM_SECRET_ID ||
            folderId == ChatFolderPolicy.SYSTEM_LOCKED_ID

    private fun oracleCreateFolder(existing: List<ChatFolder>, name: String): List<ChatFolder>? {
        if (existing.size >= ChatFolderPolicy.MAX_FOLDERS) return null
        val cleaned = oracleNormalizeName(name)
        if (cleaned.isEmpty()) return null
        if (existing.any { equalsIgnoreCase(it.name, cleaned) }) return null
        var maxOrder: Int? = null
        for (f in existing) {
            if (maxOrder == null || f.sortOrder > maxOrder) maxOrder = f.sortOrder
        }
        val nextOrder = (maxOrder ?: -1) + 1
        return (existing + ChatFolder(id = "NEW", name = cleaned, sortOrder = nextOrder))
            .sortedBy { it.sortOrder }
    }

    private fun oracleRenameFolder(existing: List<ChatFolder>, folderId: String, name: String): List<ChatFolder>? {
        val cleaned = oracleNormalizeName(name)
        if (cleaned.isEmpty()) return null
        var found = false
        for (f in existing) {
            if (f.id == folderId) {
                found = true
            } else if (equalsIgnoreCase(f.name, cleaned)) {
                return null
            }
        }
        if (!found) return null
        return existing.map { if (it.id == folderId) it.copy(name = cleaned) else it }
    }

    private fun oracleDeleteFolder(existing: List<ChatFolder>, folderId: String): List<ChatFolder> {
        val out = mutableListOf<ChatFolder>()
        for (f in existing) if (f.id != folderId) out.add(f)
        return out
    }

    private fun oracleMoveFolder(existing: List<ChatFolder>, folderId: String, delta: Int): List<ChatFolder>? {
        val sorted = existing.sortedBy { it.sortOrder }
        val index = sorted.indexOfFirst { it.id == folderId }
        if (index < 0) return null
        val target = index + delta
        if (target < 0 || target >= sorted.size) return null
        val a = sorted[index]
        val b = sorted[target]
        val swapped = mutableMapOf<String, Int>()
        swapped[a.id] = b.sortOrder
        if (b.id !in swapped) swapped[b.id] = a.sortOrder
        return sorted.map { it.copy(sortOrder = swapped[it.id] ?: it.sortOrder) }
            .sortedBy { it.sortOrder }
    }

    private fun oracleReorderFolder(existing: List<ChatFolder>, folderId: String, targetIndex: Int): List<ChatFolder>? {
        val sorted = existing.sortedBy { it.sortOrder }
        val from = sorted.indexOfFirst { it.id == folderId }
        if (from < 0) return null
        val to = targetIndex.coerceIn(0, sorted.size - 1)
        if (from == to) return sorted
        val moved = sorted[from]
        val rest = sorted.filterIndexed { i, _ -> i != from }
        val rebuilt = mutableListOf<ChatFolder>()
        for (i in rest.indices) {
            if (i == to) rebuilt.add(moved)
            rebuilt.add(rest[i])
        }
        if (to == rest.size) rebuilt.add(moved)
        return rebuilt.mapIndexed { i, folder -> folder.copy(sortOrder = i) }
    }

    private fun oracleMoveChatToFolder(
        existing: List<ChatFolder>,
        chatId: String,
        targetFolderId: String?,
    ): List<ChatFolder> {
        if (isBlankOracle(chatId)) return existing
        return existing.map { folder ->
            val without = mutableListOf<String>()
            for (c in folder.chatIds) if (c != chatId) without.add(c)
            if (targetFolderId != null && folder.id == targetFolderId) without.add(chatId)
            folder.copy(chatIds = without)
        }
    }

    private fun isBlankOracle(s: String): Boolean {
        for (c in s) if (!isKotlinWhitespace(c)) return false
        return true
    }

    // ---------- controller oracle ----------

    private class FolderOracle {
        var folders: List<ChatFolder> = emptyList()
        var selectedId: String? = null
        var localFolders: List<ChatFolder> = emptyList()
        var pushed: List<ChatFolderDto>? = null
        var pushCalls: Int = 0
        var fetchCalls: Int = 0
        var unreadPriorityEnabled: Boolean = true
        var localUnreadPriority: Boolean = false
    }

    private fun secretIdsOf(state: State): Set<String> {
        val ids = state.secretChatIds.toMutableSet()
        for (chat in state.chats) if (chat.isSecret) ids.add(chat.id)
        return ids
    }

    private fun sanitize(folders: List<ChatFolder>, state: State): List<ChatFolder> {
        val secret = secretIdsOf(state)
        val out = mutableListOf<ChatFolder>()
        for (folder in folders) {
            val kept = mutableListOf<String>()
            for (c in folder.chatIds) if (c !in secret) kept.add(c)
            out.add(folder.copy(chatIds = kept))
        }
        return out
    }

    private fun selectedSurvives(selectedId: String?, list: List<ChatFolder>): Boolean {
        if (selectedId == null) return true
        if (oracleIsSystemFilter(selectedId)) return true
        for (f in list) if (f.id == selectedId) return true
        return false
    }

    private fun oraclePersist(oracle: FolderOracle, state: State, folders: List<ChatFolder>) {
        val sanitized = sanitize(folders, state)
        oracle.folders = sanitized
        oracle.localFolders = sanitized
        if (!selectedSurvives(oracle.selectedId, sanitized)) oracle.selectedId = null
        // pushFoldersToCloud: sync hasSession gate, then the launched session gate.
        if (state.hasSession && state.sessionMayContinue) {
            oracle.pushCalls++
            oracle.pushed = sanitized.map { folder ->
                ChatFolderDto(
                    id = folder.id,
                    name = folder.name,
                    sortOrder = folder.sortOrder,
                    chatIds = folder.chatIds,
                )
            }
        }
    }

    private fun oracleCreateFolderOp(oracle: FolderOracle, state: State, name: String): Boolean {
        if (!state.foldersEnabled) return false
        val next = oracleCreateFolder(oracle.folders, name) ?: return false
        oraclePersist(oracle, state, next)
        return true
    }

    private fun oracleRenameFolderOp(oracle: FolderOracle, state: State, folderId: String, name: String): Boolean {
        val next = oracleRenameFolder(oracle.folders, folderId, name) ?: return false
        oraclePersist(oracle, state, next)
        return true
    }

    private fun oracleDeleteFolderOp(oracle: FolderOracle, state: State, folderId: String) {
        oraclePersist(oracle, state, oracleDeleteFolder(oracle.folders, folderId))
    }

    private fun oracleMoveFolderOp(oracle: FolderOracle, state: State, folderId: String, delta: Int): Boolean {
        val next = oracleMoveFolder(oracle.folders, folderId, delta) ?: return false
        oraclePersist(oracle, state, next)
        return true
    }

    private fun oracleReorderFolderOp(oracle: FolderOracle, state: State, folderId: String, targetIndex: Int): Boolean {
        val next = oracleReorderFolder(oracle.folders, folderId, targetIndex) ?: return false
        oraclePersist(oracle, state, next)
        return true
    }

    private fun oracleMoveChatOp(oracle: FolderOracle, state: State, chatId: String, folderId: String?) {
        if (isBlankOracle(chatId)) return
        val moving = state.chats.firstOrNull { it.id == chatId }
        if (moving?.isSecret == true || chatId in state.secretChatIds) return
        oraclePersist(oracle, state, oracleMoveChatToFolder(oracle.folders, chatId, folderId))
    }

    private fun oracleSelectFolderOp(oracle: FolderOracle, folderId: String?) {
        val id = folderId?.takeIf { raw -> !isBlankOracle(raw) }
        oracle.selectedId = id
    }

    private fun oracleLoadFolders(oracle: FolderOracle, state: State) {
        oracle.folders = oracle.localFolders
        // syncFoldersFromCloud, modelled as settled (tests advanceUntilIdle).
        if (!state.hasSession) return
        if (!state.sessionMayContinue) return
        oracle.fetchCalls++
        val remoteResult = state.remoteResult
        val remote = remoteResult.getOrNull() ?: return
        val local = oracle.localFolders
        if (remote.folders.isEmpty() && local.isNotEmpty()) {
            if (state.hasSession && state.sessionMayContinue) {
                oracle.pushCalls++
                oracle.pushed = local.map { folder ->
                    ChatFolderDto(
                        id = folder.id,
                        name = folder.name,
                        sortOrder = folder.sortOrder,
                        chatIds = folder.chatIds,
                    )
                }
            }
            return
        }
        if (remote.folders.isEmpty()) return
        val mapped = remote.folders.map { dto ->
            ChatFolder(id = dto.id, name = dto.name, chatIds = dto.chatIds, sortOrder = dto.sortOrder)
        }.sortedBy { it.sortOrder }
        oracle.localFolders = mapped
        oracle.folders = mapped
        if (!selectedSurvives(oracle.selectedId, mapped)) oracle.selectedId = null
    }

    // Mask ids that did not exist before the op (production mints a UUID for a
    // created folder; the oracle uses the "NEW" placeholder instead).
    private fun maskNewIds(folders: List<ChatFolder>, knownIds: Set<String>): List<ChatFolder> =
        folders.map { if (it.id in knownIds) it else it.copy(id = "NEW") }

    private fun maskNewDtoIds(dtos: List<ChatFolderDto>?, knownIds: Set<String>): List<ChatFolderDto>? =
        dtos?.map { if (it.id in knownIds) it else it.copy(id = "NEW") }

    private fun assertStateMatches(
        state: State,
        oracle: FolderOracle,
        knownIds: Set<String>,
        where: String,
    ) {
        assertEquals(maskNewIds(oracle.folders, knownIds), maskNewIds(state.folders, knownIds), "$where folders")
        assertEquals(maskNewIds(oracle.localFolders, knownIds), maskNewIds(state.localFolders, knownIds), "$where localFolders")
        assertEquals(oracle.selectedId, state.selectedFolderId, "$where selected")
        assertEquals(maskNewDtoIds(oracle.pushed, knownIds), maskNewDtoIds(state.pushed, knownIds), "$where pushed")
        assertEquals(oracle.pushCalls, state.pushCalls, "$where pushCalls")
        assertEquals(oracle.fetchCalls, state.fetchCalls, "$where fetchCalls")
        assertEquals(oracle.unreadPriorityEnabled, state.unreadPriorityEnabled, "$where unreadPriority")
        assertEquals(oracle.localUnreadPriority, state.localUnreadPriority, "$where localUnreadPriority")
    }

    private val folderIds = listOf("f0", "f1", "f2", "a", "b", "folder_x", "system:groups", "")
    private val names = listOf(
        "Work", "work", "WORK", "Family", "family", "a b", "  New  Folder ",
        "", "   ", "x".repeat(60), "a   b\tc", "Ab", "aB", "x".repeat(48),
        "x".repeat(49), "c1", "  ", "New", "new",
    )
    private val chatIds = listOf("c1", "c2", "c3", "s1", "")

    private fun randomFolder(rnd: Random): ChatFolder =
        ChatFolder(
            id = folderIds.random(rnd),
            name = names.random(rnd),
            chatIds = List(rnd.nextInt(0, 4)) { chatIds.random(rnd) },
            sortOrder = listOf(-2, -1, 0, 1, 2, 3, 5).random(rnd),
        )

    private fun randomFolders(rnd: Random): List<ChatFolder> =
        List(rnd.nextInt(0, 5)) { randomFolder(rnd) }

    private fun randomState(rnd: Random): State {
        val folders = randomFolders(rnd)
        return State().apply {
            this.folders = folders
            localFolders = folders
            selectedFolderId = (listOf<String?>(null, "f0", "f1", "missing", "system:groups", "system:unread", "")).random(rnd)
            secretChatIds = setOf("s1").let { if (rnd.nextBoolean()) it else emptySet() }
            chats = listOf(
                Chat(id = "c1"),
                Chat(id = "c2", chatType = "SECRET"),
                Chat(id = "c3"),
                Chat(id = "s1", chatType = "SECRET"),
            )
            hasSession = rnd.nextInt(10) < 9
            sessionMayContinue = rnd.nextInt(10) < 9
            foldersEnabled = rnd.nextInt(10) < 9
            localUnreadPriority = rnd.nextBoolean()
            unreadPriorityEnabled = rnd.nextBoolean()
        }
    }

    private fun seedOracle(state: State): FolderOracle =
        FolderOracle().apply {
            folders = state.folders
            selectedId = state.selectedFolderId
            localFolders = state.localFolders
            unreadPriorityEnabled = state.unreadPriorityEnabled
            localUnreadPriority = state.localUnreadPriority
        }

    @Test
    fun folderCrudRandomOracle() = runTest(dispatcher) {
        val rnd = Random(215101)
        repeat(200) { iter ->
            val state = randomState(rnd)
            val oracle = seedOracle(state)
            val controller = buildController(state)
            // Freeze the known ids for the whole iteration: ids minted by later
            // creates (a UUID in production, "NEW" in the oracle) must stay
            // masked, not become "known" once they land in state.folders.
            val knownIds = state.folders.map { it.id }.toSet()
            repeat(rnd.nextInt(1, 7)) { step ->
                val where = "iter=$iter step=$step folders=${state.folders.map { it.id }}"
                when (rnd.nextInt(7)) {
                    0 -> {
                        val name = names.random(rnd)
                        val got = controller.createFolder(name)
                        val want = oracleCreateFolderOp(oracle, state, name)
                        assertEquals(want, got, "$where create name=<$name>")
                    }
                    1 -> {
                        val fid = (folderIds + "missing").random(rnd)
                        val name = names.random(rnd)
                        val got = controller.renameFolder(fid, name)
                        val want = oracleRenameFolderOp(oracle, state, fid, name)
                        assertEquals(want, got, "$where rename fid=<$fid> name=<$name>")
                    }
                    2 -> {
                        val fid = (folderIds + "missing").random(rnd)
                        controller.deleteFolder(fid)
                        oracleDeleteFolderOp(oracle, state, fid)
                    }
                    3 -> {
                        val fid = (folderIds + "missing").random(rnd)
                        val delta = listOf(-2, -1, 0, 1, 2).random(rnd)
                        val got = controller.moveFolder(fid, delta)
                        val want = oracleMoveFolderOp(oracle, state, fid, delta)
                        assertEquals(want, got, "$where move fid=<$fid> delta=$delta")
                    }
                    4 -> {
                        val fid = (folderIds + "missing").random(rnd)
                        val target = listOf(-5, -1, 0, 1, 2, 3, 99).random(rnd)
                        val got = controller.reorderFolder(fid, target)
                        val want = oracleReorderFolderOp(oracle, state, fid, target)
                        assertEquals(want, got, "$where reorder fid=<$fid> target=$target")
                    }
                    5 -> {
                        val chat = (chatIds + listOf("c9", " ", "  ")).random(rnd)
                        val target = (folderIds + listOf<String?>(null, "missing")).random(rnd)
                        controller.moveChatToFolder(chat, target)
                        oracleMoveChatOp(oracle, state, chat, target)
                    }
                    else -> {
                        val fid = (folderIds + listOf<String?>(null, "missing", "system:groups", "  ")).random(rnd)
                        controller.selectFolder(fid)
                        oracleSelectFolderOp(oracle, fid)
                    }
                }
                advanceUntilIdle()
                assertStateMatches(state, oracle, knownIds, where)
            }
        }
    }

    @Test
    fun cloudSyncRandomOracle() = runTest(dispatcher) {
        val rnd = Random(215102)
        repeat(150) { iter ->
            val state = randomState(rnd)
            val oracle = seedOracle(state)
            val controller = buildController(state)
            // Random remote side: empty, sorted, unsorted, failing.
            val remoteDtos = when (rnd.nextInt(4)) {
                0 -> emptyList()
                1 -> listOf(
                    ChatFolderDto(id = "r1", name = "R1", sortOrder = 1, chatIds = listOf("c1")),
                    ChatFolderDto(id = "r2", name = "R2", sortOrder = 2, chatIds = listOf("c2")),
                )
                2 -> listOf(
                    ChatFolderDto(id = "r2", name = "R2", sortOrder = 2, chatIds = listOf("c2", "c1")),
                    ChatFolderDto(id = "r1", name = "R1", sortOrder = 1, chatIds = emptyList()),
                    ChatFolderDto(id = "r1", name = "R1-dup", sortOrder = 0, chatIds = listOf("c3")),
                )
                else -> listOf(
                    ChatFolderDto(id = "r9", name = "R9", sortOrder = 0, chatIds = listOf("c9")),
                )
            }
            state.remoteResult = if (rnd.nextInt(10) < 2) {
                Result.failure(RuntimeException("offline"))
            } else {
                Result.success(ChatFoldersSyncResponse(folders = remoteDtos))
            }
            val knownIds = (state.folders.map { it.id } + remoteDtos.map { it.id }).toSet()
            val where = "iter=$iter session=${state.hasSession}/${state.sessionMayContinue} " +
                "local=${state.localFolders.map { it.id }} remote=${remoteDtos.map { it.id }} " +
                "fetchFailure=${state.remoteResult.isFailure}"
            controller.loadFolders()
            advanceUntilIdle()
            oracleLoadFolders(oracle, state)
            assertStateMatches(state, oracle, knownIds, where)
        }
    }

    @Test
    fun pinnedFolderControllerBoundaries() = runTest(dispatcher) {
        // Secret chats are stripped on persist, from both the secret-id set and
        // chats flagged SECRET; the selected folder survives only if it is null,
        // a system filter, or still present after sanitizing.
        run {
            val state = State().apply {
                folders = listOf(
                    ChatFolder(id = "f1", name = "F1", chatIds = listOf("s1", "c1"), sortOrder = 0),
                    ChatFolder(id = "f2", name = "F2", chatIds = listOf("c2", "c3"), sortOrder = 1),
                )
                localFolders = folders
                secretChatIds = setOf("s1")
                chats = listOf(Chat(id = "c1"), Chat(id = "c2", chatType = "SECRET"), Chat(id = "c3"))
                selectedFolderId = "f1"
            }
            val oracle = seedOracle(state)
            val controller = buildController(state)
            assertTrue(controller.createFolder("Work"))
            advanceUntilIdle()
            oracleCreateFolderOp(oracle, state, "Work")
            assertEquals(listOf("c1"), state.folders.first { it.id == "f1" }.chatIds)
            assertEquals(listOf("c3"), state.folders.first { it.id == "f2" }.chatIds)
            assertEquals("f1", state.selectedFolderId, "f1 survives sanitizing")
            assertStateMatches(state, oracle, setOf("f1", "f2"), "secret strip")
        }
        // Selected folder that disappears is cleared; system filters survive.
        run {
            val state = State().apply {
                folders = listOf(ChatFolder(id = "f1", name = "F1", sortOrder = 0))
                localFolders = folders
                selectedFolderId = "gone"
            }
            val oracle = seedOracle(state)
            val controller = buildController(state)
            controller.deleteFolder("f1")
            advanceUntilIdle()
            oracleDeleteFolderOp(oracle, state, "f1")
            assertNull(state.selectedFolderId, "deleted selection clears")
            assertStateMatches(state, oracle, setOf("f1"), "selection cleared")
        }
        run {
            val state = State().apply {
                folders = listOf(ChatFolder(id = "f1", name = "F1", sortOrder = 0))
                localFolders = folders
                selectedFolderId = "system:groups"
            }
            val oracle = seedOracle(state)
            val controller = buildController(state)
            controller.deleteFolder("f1")
            advanceUntilIdle()
            oracleDeleteFolderOp(oracle, state, "f1")
            assertEquals("system:groups", state.selectedFolderId, "system filter survives")
            assertStateMatches(state, oracle, setOf("f1"), "system selection")
        }
        // createFolder is refused when the flag is off; nothing is pushed.
        run {
            val state = State().apply { foldersEnabled = false }
            val oracle = seedOracle(state)
            val controller = buildController(state)
            assertFalse(controller.createFolder("Work"))
            advanceUntilIdle()
            assertFalse(oracleCreateFolderOp(oracle, state, "Work"))
            assertTrue(state.folders.isEmpty())
            assertEquals(0, state.pushCalls)
            assertStateMatches(state, oracle, emptySet(), "flag off")
        }
        // Rename guards: blank, duplicate (case-insensitive), missing target.
        run {
            val state = State().apply {
                folders = listOf(
                    ChatFolder(id = "f1", name = "Work", sortOrder = 0),
                    ChatFolder(id = "f2", name = "Family", sortOrder = 1),
                )
                localFolders = folders
            }
            val oracle = seedOracle(state)
            val controller = buildController(state)
            assertFalse(controller.renameFolder("f1", "   "))
            assertFalse(controller.renameFolder("f2", "work"))
            assertFalse(controller.renameFolder("missing", "New"))
            assertTrue(controller.renameFolder("f2", "family"))
            advanceUntilIdle()
            assertFalse(oracleRenameFolderOp(oracle, state, "f1", "   "))
            assertFalse(oracleRenameFolderOp(oracle, state, "f2", "work"))
            assertFalse(oracleRenameFolderOp(oracle, state, "missing", "New"))
            assertTrue(oracleRenameFolderOp(oracle, state, "f2", "family"))
            assertEquals("family", state.folders.first { it.id == "f2" }.name)
            assertStateMatches(state, oracle, setOf("f1", "f2"), "rename guards")
        }
        // Move/reorder guards: unknown ids and out-of-range moves fail quietly.
        run {
            val state = State().apply {
                folders = listOf(
                    ChatFolder(id = "a", name = "A", sortOrder = 0),
                    ChatFolder(id = "b", name = "B", sortOrder = 1),
                    ChatFolder(id = "c", name = "C", sortOrder = 2),
                )
                localFolders = folders
            }
            val oracle = seedOracle(state)
            val controller = buildController(state)
            assertFalse(controller.moveFolder("a", -1))
            assertFalse(controller.moveFolder("c", 1))
            assertFalse(controller.moveFolder("nope", 1))
            assertTrue(controller.moveFolder("b", -1))
            assertEquals(listOf("b", "a", "c"), state.folders.map { it.id })
            assertFalse(controller.reorderFolder("nope", 1))
            assertTrue(controller.reorderFolder("a", 99))
            assertEquals(listOf("b", "c", "a"), state.folders.map { it.id })
            advanceUntilIdle()
            val o2 = seedOracle(State().apply {
                folders = listOf(
                    ChatFolder(id = "a", name = "A", sortOrder = 0),
                    ChatFolder(id = "b", name = "B", sortOrder = 1),
                    ChatFolder(id = "c", name = "C", sortOrder = 2),
                )
                localFolders = folders
            })
            assertFalse(oracleMoveFolderOp(o2, state, "a", -1))
            assertFalse(oracleMoveFolderOp(o2, state, "c", 1))
            assertFalse(oracleMoveFolderOp(o2, state, "nope", 1))
            assertTrue(oracleMoveFolderOp(o2, state, "b", -1))
            assertFalse(oracleReorderFolderOp(o2, state, "nope", 1))
            assertTrue(oracleReorderFolderOp(o2, state, "a", 99))
            assertEquals(o2.folders.map { it.id }, state.folders.map { it.id })
            assertStateMatches(state, o2, setOf("a", "b", "c"), "move/reorder guards")
        }
        // moveChatToFolder: blank, secret (by flag and by chatType) chats never
        // persist; an unknown id is not guarded and lands in the target folder;
        // null target removes the chat from every folder.
        run {
            val state = State().apply {
                folders = listOf(
                    ChatFolder(id = "f1", name = "F1", chatIds = listOf("c1"), sortOrder = 0),
                    ChatFolder(id = "f2", name = "F2", chatIds = listOf("c1", "c2"), sortOrder = 1),
                )
                localFolders = folders
                secretChatIds = setOf("s1")
                chats = listOf(
                    Chat(id = "c1"), Chat(id = "c2", chatType = "SECRET"), Chat(id = "s1", chatType = "SECRET"),
                )
            }
            val oracle = seedOracle(state)
            val controller = buildController(state)
            val pushBefore = state.pushCalls
            controller.moveChatToFolder("  ", "f1")
            controller.moveChatToFolder("c2", "f1")
            controller.moveChatToFolder("s1", "f1")
            advanceUntilIdle()
            assertEquals(pushBefore, state.pushCalls, "guarded moves never persist")
            oracleMoveChatOp(oracle, state, "  ", "f1")
            oracleMoveChatOp(oracle, state, "c2", "f1")
            oracleMoveChatOp(oracle, state, "s1", "f1")
            assertEquals(listOf("c1"), state.folders.first { it.id == "f1" }.chatIds)
            // An unknown id is NOT guarded: it persists and lands in the target.
            controller.moveChatToFolder("missing", "f1")
            oracleMoveChatOp(oracle, state, "missing", "f1")
            advanceUntilIdle()
            assertEquals(pushBefore + 1, state.pushCalls, "unknown id still persists")
            assertEquals(listOf("c1", "missing"), state.folders.first { it.id == "f1" }.chatIds)
            controller.moveChatToFolder("c1", null)
            oracleMoveChatOp(oracle, state, "c1", null)
            advanceUntilIdle()
            assertTrue(state.folders.none { "c1" in it.chatIds })
            assertStateMatches(state, oracle, setOf("f1", "f2"), "moveChat guards")
        }
        // Unread priority: load, refresh and set all go through the ports.
        run {
            val state = State().apply { localUnreadPriority = true }
            val oracle = seedOracle(state)
            val controller = buildController(state)
            controller.loadUnreadPriority()
            oracle.unreadPriorityEnabled = true
            assertTrue(state.unreadPriorityEnabled)
            state.localUnreadPriority = false
            controller.refreshUnreadPriorityPreference()
            oracle.unreadPriorityEnabled = false
            assertFalse(state.unreadPriorityEnabled)
            controller.setUnreadPriorityEnabled(true)
            oracle.unreadPriorityEnabled = true
            oracle.localUnreadPriority = true
            assertTrue(state.unreadPriorityEnabled)
            assertTrue(state.localUnreadPriority)
            assertStateMatches(state, oracle, emptySet(), "unread priority")
        }
        // Sync: no session -> local only, no fetch; gate blocks -> no fetch;
        // fetch failure -> local kept; remote empty + local -> push; remote
        // non-empty unsorted -> adopted sorted; a failed push is ignored.
        run {
            val state = State().apply {
                localFolders = listOf(ChatFolder(id = "f1", name = "F1", sortOrder = 0))
                hasSession = false
            }
            val oracle = seedOracle(state)
            val controller = buildController(state)
            controller.loadFolders()
            advanceUntilIdle()
            oracleLoadFolders(oracle, state)
            assertEquals(listOf("f1"), state.folders.map { it.id })
            assertEquals(0, state.fetchCalls)
            assertStateMatches(state, oracle, setOf("f1"), "sync no session")
        }
        run {
            val state = State().apply {
                localFolders = listOf(ChatFolder(id = "f1", name = "F1", sortOrder = 0))
                sessionMayContinue = false
            }
            val oracle = seedOracle(state)
            val controller = buildController(state)
            controller.loadFolders()
            advanceUntilIdle()
            oracleLoadFolders(oracle, state)
            assertEquals(0, state.fetchCalls)
            assertStateMatches(state, oracle, setOf("f1"), "sync gate blocks")
        }
        run {
            val state = State().apply {
                localFolders = listOf(ChatFolder(id = "f1", name = "F1", sortOrder = 0))
                remoteResult = Result.failure(RuntimeException("offline"))
            }
            val oracle = seedOracle(state)
            val controller = buildController(state)
            controller.loadFolders()
            advanceUntilIdle()
            oracleLoadFolders(oracle, state)
            assertEquals(listOf("f1"), state.folders.map { it.id })
            assertEquals(1, state.fetchCalls)
            assertNull(state.pushed)
            assertStateMatches(state, oracle, setOf("f1"), "sync fetch failure")
        }
        run {
            val state = State().apply {
                localFolders = listOf(ChatFolder(id = "f1", name = "F1", sortOrder = 0))
                remoteResult = Result.success(ChatFoldersSyncResponse(folders = emptyList()))
                pushResult = Result.failure(RuntimeException("push down"))
            }
            val oracle = seedOracle(state)
            val controller = buildController(state)
            controller.loadFolders()
            advanceUntilIdle()
            oracleLoadFolders(oracle, state)
            assertEquals(listOf("f1"), state.pushed?.map { it.id }, "push is attempted even when it fails")
            assertEquals(1, state.pushCalls)
            assertEquals(listOf("f1"), state.folders.map { it.id }, "failed push keeps local folders")
            assertStateMatches(state, oracle, setOf("f1"), "sync push failure")
        }
        run {
            val state = State().apply {
                localFolders = listOf(ChatFolder(id = "f1", name = "F1", sortOrder = 0))
                remoteResult = Result.success(
                    ChatFoldersSyncResponse(
                        folders = listOf(
                            ChatFolderDto(id = "r2", name = "R2", sortOrder = 2, chatIds = listOf("c2")),
                            ChatFolderDto(id = "r1", name = "R1", sortOrder = 1, chatIds = listOf("c1")),
                        ),
                    ),
                )
                selectedFolderId = "gone"
            }
            val oracle = seedOracle(state)
            val controller = buildController(state)
            controller.loadFolders()
            advanceUntilIdle()
            oracleLoadFolders(oracle, state)
            assertEquals(listOf("r1", "r2"), state.folders.map { it.id }, "remote adopted sorted")
            assertEquals(listOf("r1", "r2"), state.localFolders.map { it.id })
            assertNull(state.selectedFolderId, "vanished selection clears on adopt")
            assertStateMatches(state, oracle, setOf("f1", "r1", "r2"), "sync adopt")
        }
    }
}
