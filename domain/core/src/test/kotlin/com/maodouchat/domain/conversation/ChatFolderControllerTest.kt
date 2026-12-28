package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.ChatFolderDto
import com.maodouchat.core.model.ChatFolderRuleDto
import com.maodouchat.core.model.ChatFoldersSyncResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class ChatFolderControllerTest {

    private val dispatcher = StandardTestDispatcher()

    /** 替代 app 侧 ChatListUiState 与偏好设置/会话/网络的最小状态。 */
    private class State {
        var folders: List<ChatFolder> = emptyList()
        var folderRules: Map<String, ChatFolderRule> = emptyMap()
        var selectedFolderId: String? = null
        var secretChatIds: Set<String> = emptySet()
        var chats: List<Chat> = emptyList()
        var unreadPriorityEnabled: Boolean = true
        var localFolders: List<ChatFolder> = emptyList()
        var localFolderRules: Map<String, ChatFolderRule> = emptyMap()
        var localRuleSyncMeta: Map<String, ChatFolderRuleSyncEntry> = emptyMap()
        var localUnreadPriority: Boolean = false
        var ownerId: String = "owner-1"
        var hasSession: Boolean = true
        var sessionMayContinue: Boolean = true
        var foldersEnabled: Boolean = true
        var now: Long = 1_000L
        var remoteResult: Result<ChatFoldersSyncResponse> =
            Result.success(ChatFoldersSyncResponse())
        var fetchCalls: Int = 0
        var pushed: List<ChatFolderDto>? = null
        val pushPayloads: MutableList<List<ChatFolderDto>> = mutableListOf()
        var pushHandler: (suspend (List<ChatFolderDto>) -> Result<ChatFoldersSyncResponse>)? = null
        var pushCalls: Int = 0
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
            state.pushPayloads += folders
            state.pushHandler?.invoke(folders) ?: Result.success(ChatFoldersSyncResponse())
        },
        getFolderRules = { state.folderRules },
        updateFolderRules = { state.folderRules = it },
        getLocalFolderRules = { state.localFolderRules },
        setLocalFolderRules = { state.localFolderRules = it },
        getLocalFolderRuleSyncMeta = { state.localRuleSyncMeta },
        setLocalFolderRuleSyncMeta = { state.localRuleSyncMeta = it },
        nowMs = { state.now },
    )

    private fun folder(id: String, name: String = id, order: Int = 0, chats: List<String> = emptyList()) =
        ChatFolder(id = id, name = name, chatIds = chats, sortOrder = order)

    private fun remote(vararg dtos: ChatFolderDto) =
        Result.success(ChatFoldersSyncResponse(folders = dtos.toList()))

    @Test
    fun `loadFolders applies local folders then adopts remote folders sorted`() = runTest(dispatcher) {
        val state = State().apply {
            localFolders = listOf(folder("f2", order = 2), folder("f1", order = 1))
            remoteResult = remote(
                ChatFolderDto(id = "r2", name = "R2", sortOrder = 2, chatIds = listOf("c2")),
                ChatFolderDto(id = "r1", name = "R1", sortOrder = 1, chatIds = listOf("c1")),
            )
        }
        val c = buildController(state)
        c.loadFolders()
        advanceUntilIdle()
        assertEquals(listOf("r1", "r2"), state.folders.map { it.id })
        assertEquals(listOf("r1", "r2"), state.localFolders.map { it.id })
        assertEquals(1, state.fetchCalls)
        assertNull(state.pushed)
    }

    @Test
    fun `loadFolders pushes local folders when remote is empty`() = runTest(dispatcher) {
        val state = State().apply {
            localFolders = listOf(folder("f1"))
            remoteResult = remote()
        }
        val c = buildController(state)
        c.loadFolders()
        advanceUntilIdle()
        assertEquals(listOf("f1"), state.folders.map { it.id })
        assertEquals(listOf("f1"), state.pushed?.map { it.id })
        assertEquals(1, state.pushCalls)
    }

    @Test
    fun `loadFolders does nothing when both sides are empty`() = runTest(dispatcher) {
        val state = State()
        val c = buildController(state)
        c.loadFolders()
        advanceUntilIdle()
        assertTrue(state.folders.isEmpty())
        assertNull(state.pushed)
        assertEquals(1, state.fetchCalls)
    }

    @Test
    fun `loadFolders skips sync without session`() = runTest(dispatcher) {
        val state = State().apply {
            localFolders = listOf(folder("f1"))
            hasSession = false
        }
        val c = buildController(state)
        c.loadFolders()
        advanceUntilIdle()
        assertEquals(listOf("f1"), state.folders.map { it.id })
        assertEquals(0, state.fetchCalls)
    }

    @Test
    fun `loadFolders skips sync when session gate blocks`() = runTest(dispatcher) {
        val state = State().apply {
            localFolders = listOf(folder("f1"))
            sessionMayContinue = false
        }
        val c = buildController(state)
        c.loadFolders()
        advanceUntilIdle()
        assertEquals(listOf("f1"), state.folders.map { it.id })
        assertEquals(0, state.fetchCalls)
    }

    @Test
    fun `loadFolders keeps local folders when fetch fails`() = runTest(dispatcher) {
        val state = State().apply {
            localFolders = listOf(folder("f1"))
            remoteResult = Result.failure(RuntimeException("offline"))
        }
        val c = buildController(state)
        c.loadFolders()
        advanceUntilIdle()
        assertEquals(listOf("f1"), state.folders.map { it.id })
        assertNull(state.pushed)
    }

    @Test
    fun `loadFolders clears selected folder that no longer exists`() = runTest(dispatcher) {
        val state = State().apply {
            selectedFolderId = "gone"
            remoteResult = remote(ChatFolderDto(id = "f1", name = "F1", sortOrder = 0))
        }
        val c = buildController(state)
        c.loadFolders()
        advanceUntilIdle()
        assertNull(state.selectedFolderId)
    }

    @Test
    fun `loadFolders keeps selected folder that still exists`() = runTest(dispatcher) {
        val state = State().apply {
            selectedFolderId = "f1"
            remoteResult = remote(ChatFolderDto(id = "f1", name = "F1", sortOrder = 0))
        }
        val c = buildController(state)
        c.loadFolders()
        advanceUntilIdle()
        assertEquals("f1", state.selectedFolderId)
    }

    @Test
    fun `createFolder returns false when flag is off`() = runTest(dispatcher) {
        val state = State().apply { foldersEnabled = false }
        val c = buildController(state)
        assertFalse(c.createFolder("Work"))
        assertTrue(state.folders.isEmpty())
        assertEquals(0, state.pushCalls)
    }

    @Test
    fun `createFolder persists locally and pushes to cloud`() = runTest(dispatcher) {
        val state = State()
        val c = buildController(state)
        assertTrue(c.createFolder("Work"))
        advanceUntilIdle()
        assertEquals(listOf("Work"), state.folders.map { it.name })
        assertEquals(listOf("Work"), state.localFolders.map { it.name })
        assertEquals(listOf("Work"), state.pushed?.map { it.name })
    }

    @Test
    fun `persist strips secret chat ids from folders`() = runTest(dispatcher) {
        val state = State().apply {
            folders = listOf(folder("f1", chats = listOf("s1", "c1")))
            secretChatIds = setOf("s1")
        }
        val c = buildController(state)
        assertTrue(c.createFolder("Work"))
        advanceUntilIdle()
        assertEquals(listOf("c1"), state.folders.first { it.id == "f1" }.chatIds)
    }

    @Test
    fun `renameFolder rejects blank name and renames valid name`() = runTest(dispatcher) {
        val state = State().apply { folders = listOf(folder("f1", "Old")) }
        val c = buildController(state)
        assertFalse(c.renameFolder("f1", "   "))
        assertEquals("Old", state.folders.single().name)
        assertTrue(c.renameFolder("f1", "New"))
        advanceUntilIdle()
        assertEquals("New", state.folders.single().name)
    }

    @Test
    fun `deleteFolder removes and pushes`() = runTest(dispatcher) {
        val state = State().apply { folders = listOf(folder("f1"), folder("f2")) }
        val c = buildController(state)
        c.deleteFolder("f1")
        advanceUntilIdle()
        assertEquals(listOf("f2"), state.folders.map { it.id })
        assertEquals(1, state.pushCalls)
    }

    @Test
    fun `moveFolder swaps sort order with neighbour`() = runTest(dispatcher) {
        val state = State().apply {
            folders = listOf(folder("f1", order = 0), folder("f2", order = 1))
        }
        val c = buildController(state)
        assertTrue(c.moveFolder("f1", 1))
        assertEquals(listOf("f2", "f1"), state.folders.map { it.id })
        assertFalse(c.moveFolder("f1", 1))
        advanceUntilIdle()
    }

    @Test
    fun `reorderFolder moves folder to target index`() = runTest(dispatcher) {
        val state = State().apply {
            folders = listOf(folder("f1", order = 0), folder("f2", order = 1), folder("f3", order = 2))
        }
        val c = buildController(state)
        assertTrue(c.reorderFolder("f1", 2))
        assertEquals(listOf("f2", "f3", "f1"), state.folders.map { it.id })
        advanceUntilIdle()
    }

    @Test
    fun `moveChatToFolder adds chat and skips secret chats`() = runTest(dispatcher) {
        val state = State().apply {
            folders = listOf(folder("f1"), folder("f2", chats = listOf("c1")))
            chats = listOf(Chat(id = "c1"), Chat(id = "c2", chatType = "SECRET"))
        }
        val c = buildController(state)
        c.moveChatToFolder("c1", "f1")
        assertEquals(listOf("c1"), state.folders.first { it.id == "f1" }.chatIds)
        assertTrue(state.folders.first { it.id == "f2" }.chatIds.isEmpty())
        c.moveChatToFolder("c2", "f1")
        assertEquals(listOf("c1"), state.folders.first { it.id == "f1" }.chatIds)
        c.moveChatToFolder("  ", "f1")
        assertEquals(listOf("c1"), state.folders.first { it.id == "f1" }.chatIds)
        advanceUntilIdle()
    }

    @Test
    fun `selectFolder blanks to null and keeps valid id`() = runTest(dispatcher) {
        val state = State()
        val c = buildController(state)
        c.selectFolder("f1")
        assertEquals("f1", state.selectedFolderId)
        c.selectFolder("   ")
        assertNull(state.selectedFolderId)
    }

    @Test
    fun `unread priority loads refreshes and sets`() = runTest(dispatcher) {
        val state = State().apply { localUnreadPriority = true }
        val c = buildController(state)
        c.loadUnreadPriority()
        assertTrue(state.unreadPriorityEnabled)
        state.localUnreadPriority = false
        c.refreshUnreadPriorityPreference()
        assertFalse(state.unreadPriorityEnabled)
        c.setUnreadPriorityEnabled(true)
        assertTrue(state.unreadPriorityEnabled)
        assertTrue(state.localUnreadPriority)
    }

    @Test
    fun `loadFolders and remote sync prune orphaned folder rules`() = runTest(dispatcher) {
        val state = State().apply {
            localFolders = listOf(folder("f1"), folder("f2"))
            localFolderRules = mapOf(
                "f1" to ChatFolderRule(includeGroups = true),
                "f2" to ChatFolderRule(includeDirect = true),
                "gone" to ChatFolderRule(unreadOnly = true),
            )
            remoteResult = remote(ChatFolderDto(id = "f1", name = "F1", sortOrder = 0))
        }
        val controller = buildController(state)
        controller.loadFolders()
        assertEquals(setOf("f1", "f2"), state.folderRules.keys)

        advanceUntilIdle()
        assertEquals(setOf("f1"), state.folderRules.keys)
        assertEquals(setOf("f1"), state.localFolderRules.keys)
    }

    @Test
    fun `saveFolderRule deleteFolder toggleChatInFolder and removeChatFromAllFolders stay in sync`() = runTest(dispatcher) {
        val state = State().apply {
            folders = listOf(folder("f1", "Work"), folder("f2", "Groups"), folder("f3", "Temp"))
            chats = listOf(
                Chat(id = "g1", isGroup = true, chatType = "GROUP", groupName = "Core"),
                Chat(id = "s1", chatType = "SECRET"),
            )
        }
        val controller = buildController(state)
        assertFalse(controller.saveFolderRule("missing", ChatFolderRule(includeGroups = true)))
        assertTrue(controller.saveFolderRule("f2", ChatFolderRule(includeGroups = true)))
        assertTrue(controller.saveFolderRule("f3", ChatFolderRule(unreadOnly = true)))

        controller.toggleChatInFolder("g1", "f1")
        assertEquals(listOf("g1"), state.folders.first { it.id == "f1" }.chatIds)
        controller.toggleChatInFolder("g1", "f2")
        assertEquals(setOf("g1"), state.folderRules["f2"]?.excludedChatIds)

        controller.toggleChatInFolder("s1", "f1")
        assertEquals(listOf("g1"), state.folders.first { it.id == "f1" }.chatIds)

        controller.toggleChatInFolder("g1", "f2")
        assertTrue(state.folderRules["f2"]?.excludedChatIds.isNullOrEmpty())

        controller.removeChatFromAllFolders("g1")
        assertTrue(state.folders.first { it.id == "f1" }.chatIds.isEmpty())
        assertEquals(setOf("g1"), state.folderRules["f2"]?.excludedChatIds)

        controller.deleteFolder("f3")
        assertFalse("f3" in state.folderRules)
        assertFalse("f3" in state.localRuleSyncMeta)
        advanceUntilIdle()
    }

    @Test
    fun `saveFolderRule pushes rule to cloud and clears dirty flag with server timestamp`() = runTest(dispatcher) {
        val rule = ChatFolderRule(includeGroups = true, unreadOnly = true, keyword = "core")
        val state = State().apply {
            folders = listOf(folder("f1", "Core"))
            now = 500L
            pushHandler = { payload ->
                val dto = payload.single()
                Result.success(
                    ChatFoldersSyncResponse(
                        folders = listOf(dto.copy(updatedAt = 900L, ruleUpdatedAt = 900L)),
                        updatedAt = 900L,
                    ),
                )
            }
        }
        val controller = buildController(state)
        assertTrue(controller.saveFolderRule("f1", rule))
        advanceUntilIdle()

        assertEquals(1, state.pushCalls)
        val sent = state.pushed!!.single()
        assertEquals(ChatFolderRuleSyncPolicy.toDto(rule), sent.rule)
        assertEquals(500L, sent.ruleUpdatedAt)
        val meta = state.localRuleSyncMeta["f1"]!!
        assertFalse(meta.dirty)
        assertEquals(900L, meta.baseUpdatedAt)
        assertEquals(rule, meta.baseRule)
        assertTrue(meta.hasBase)
    }

    @Test
    fun `offline saveFolderRule keeps dirty flag and syncs with remote on next loadFolders`() = runTest(dispatcher) {
        val localRule = ChatFolderRule(includeGroups = true)
        val remoteRule = ChatFolderRule(keyword = "alpha")
        val state = State().apply {
            localFolders = listOf(folder("f1", "Work"))
            folders = listOf(folder("f1", "Work"))
            localRuleSyncMeta = mapOf(
                "f1" to ChatFolderRuleSyncEntry(
                    updatedAt = 100L,
                    dirty = false,
                    baseRule = null,
                    baseUpdatedAt = 100L,
                    hasBase = true,
                ),
            )
            now = 120L
            pushHandler = { Result.failure(RuntimeException("offline")) }
        }
        val controller = buildController(state)
        assertTrue(controller.saveFolderRule("f1", localRule))
        advanceUntilIdle()
        assertEquals(localRule, state.localFolderRules["f1"])
        assertTrue(state.localRuleSyncMeta["f1"]!!.dirty)

        state.remoteResult = remote(
            ChatFolderDto(
                id = "f1",
                name = "Work",
                sortOrder = 0,
                rule = ChatFolderRuleSyncPolicy.toDto(remoteRule),
                ruleUpdatedAt = 150L,
            ),
        )
        state.pushHandler = { payload ->
            val dto = payload.single()
            Result.success(
                ChatFoldersSyncResponse(
                    folders = listOf(dto.copy(updatedAt = 200L, ruleUpdatedAt = 200L)),
                    updatedAt = 200L,
                ),
            )
        }
        controller.loadFolders()
        advanceUntilIdle()

        val expectedMerged = ChatFolderRule(includeGroups = true, keyword = "alpha")
        assertEquals(expectedMerged, state.folderRules["f1"])
        assertEquals(expectedMerged, state.localFolderRules["f1"])
        assertEquals(ChatFolderRuleSyncPolicy.toDto(expectedMerged), state.pushed!!.single().rule)
        assertEquals(150L, state.pushed!!.single().baseRuleUpdatedAt)
        assertFalse(state.localRuleSyncMeta["f1"]!!.dirty)
        assertEquals(200L, state.localRuleSyncMeta["f1"]!!.baseUpdatedAt)
    }

    @Test
    fun `loadFolders restores remote rule and applies remote clear tombstone`() = runTest(dispatcher) {
        val remoteRule = ChatFolderRule(includeChannels = true, mutedFilter = FolderMutedFilter.EXCLUDE_MUTED)
        val state = State().apply {
            remoteResult = remote(
                ChatFolderDto(
                    id = "f1",
                    name = "News",
                    rule = ChatFolderRuleSyncPolicy.toDto(remoteRule),
                    ruleUpdatedAt = 100L,
                ),
            )
        }
        val controller = buildController(state)
        controller.loadFolders()
        advanceUntilIdle()
        assertEquals(remoteRule, state.folderRules["f1"])
        assertEquals(remoteRule, state.localFolderRules["f1"])
        assertEquals(100L, state.localRuleSyncMeta["f1"]?.baseUpdatedAt)

        state.remoteResult = remote(
            ChatFolderDto(id = "f1", name = "News", rule = null, ruleUpdatedAt = 200L),
        )
        controller.loadFolders()
        advanceUntilIdle()
        assertNull(state.folderRules["f1"])
        assertNull(state.localFolderRules["f1"])
        assertEquals(200L, state.localRuleSyncMeta["f1"]?.baseUpdatedAt)
        assertFalse(state.localRuleSyncMeta["f1"]!!.dirty)
    }

    @Test
    fun `put conflict triggers single three way merge retry`() = runTest(dispatcher) {
        val state = State().apply {
            folders = listOf(folder("f1", "Work"))
            folderRules = mapOf("f1" to ChatFolderRule(includeGroups = true))
            localFolderRules = stateRules("f1" to ChatFolderRule(includeGroups = true))
            localRuleSyncMeta = mapOf(
                "f1" to ChatFolderRuleSyncEntry(
                    updatedAt = 100L,
                    dirty = false,
                    baseRule = ChatFolderRule(includeGroups = true),
                    baseUpdatedAt = 100L,
                    hasBase = true,
                ),
            )
            now = 120L
            pushHandler = { payload ->
                val dto = payload.single()
                if (dto.baseRuleUpdatedAt == 100L) {
                    Result.success(
                        ChatFoldersSyncResponse(
                            folders = listOf(
                                dto.copy(
                                    rule = ChatFolderRuleDto(includeGroups = true, keyword = "ops"),
                                    ruleUpdatedAt = 150L,
                                    baseRuleUpdatedAt = null,
                                    ruleConflict = true,
                                ),
                            ),
                            updatedAt = 150L,
                        ),
                    )
                } else {
                    Result.success(
                        ChatFoldersSyncResponse(
                            folders = listOf(
                                dto.copy(
                                    updatedAt = 200L,
                                    ruleUpdatedAt = 200L,
                                    baseRuleUpdatedAt = null,
                                    ruleConflict = false,
                                ),
                            ),
                            updatedAt = 200L,
                        ),
                    )
                }
            }
        }
        val controller = buildController(state)
        assertTrue(controller.saveFolderRule("f1", ChatFolderRule(includeGroups = true, unreadOnly = true)))
        advanceUntilIdle()

        assertEquals(2, state.pushCalls)
        val merged = ChatFolderRule(includeGroups = true, unreadOnly = true, keyword = "ops")
        assertEquals(merged, state.folderRules["f1"])
        assertEquals(150L, state.pushPayloads[1].single().baseRuleUpdatedAt)
        assertEquals(ChatFolderRuleSyncPolicy.toDto(merged), state.pushPayloads[1].single().rule)
        assertFalse(state.localRuleSyncMeta["f1"]!!.dirty)
        assertEquals(200L, state.localRuleSyncMeta["f1"]!!.baseUpdatedAt)
    }

    @Test
    fun `accepted server normalization strips non member excluded chat ids without retry`() = runTest(dispatcher) {
        val state = State().apply {
            folders = listOf(folder("f1", "Work"))
            now = 100L
            pushHandler = { payload ->
                val dto = payload.single()
                Result.success(
                    ChatFoldersSyncResponse(
                        folders = listOf(
                            dto.copy(
                                rule = ChatFolderRuleDto(includeGroups = true, excludedChatIds = listOf("c1")),
                                ruleUpdatedAt = 120L,
                                ruleConflict = false,
                            ),
                        ),
                        updatedAt = 120L,
                    ),
                )
            }
        }
        val controller = buildController(state)
        assertTrue(
            controller.saveFolderRule(
                "f1",
                ChatFolderRule(includeGroups = true, excludedChatIds = setOf("c1", "left_chat")),
            ),
        )
        advanceUntilIdle()

        assertEquals(1, state.pushCalls)
        assertEquals(setOf("c1"), state.folderRules["f1"]?.excludedChatIds)
        assertFalse(state.localRuleSyncMeta["f1"]!!.dirty)
    }

    @Test
    fun `legacy server response without rule fields preserves local rule without retry`() = runTest(dispatcher) {
        val rule = ChatFolderRule(includeDirect = true)
        val state = State().apply {
            folders = listOf(folder("f1", "Friends"))
            pushHandler = { payload ->
                val dto = payload.single()
                Result.success(
                    ChatFoldersSyncResponse(
                        folders = listOf(ChatFolderDto(id = dto.id, name = dto.name, sortOrder = dto.sortOrder)),
                        updatedAt = 500L,
                    ),
                )
            }
        }
        val controller = buildController(state)
        assertTrue(controller.saveFolderRule("f1", rule))
        advanceUntilIdle()

        assertEquals(1, state.pushCalls)
        assertEquals(rule, state.folderRules["f1"])
        assertTrue(state.localRuleSyncMeta["f1"]!!.dirty)
    }

    @Test
    fun `toggleChatInFolder strips secret chats and sends single combined push`() = runTest(dispatcher) {
        val state = State().apply {
            folders = listOf(folder("f1", "Groups", chats = listOf("g1")))
            folderRules = mapOf("f1" to ChatFolderRule(includeGroups = true, excludedChatIds = setOf("s1")))
            localFolderRules = folderRules
            secretChatIds = setOf("s1")
            chats = listOf(Chat(id = "g1", isGroup = true, chatType = "GROUP"))
        }
        val controller = buildController(state)
        controller.toggleChatInFolder("g1", "f1")
        advanceUntilIdle()

        assertEquals(1, state.pushCalls)
        val sent = state.pushed!!.single()
        assertTrue(sent.chatIds.isEmpty())
        assertEquals(listOf("g1"), sent.rule?.excludedChatIds)
    }

    @Test
    fun `in flight local rule edit is not overwritten by earlier put response`() = runTest(dispatcher) {
        val firstPutGate = CompletableDeferred<Unit>()
        val state = State().apply {
            folders = listOf(folder("f1", "Work"))
            now = 100L
            pushHandler = { payload ->
                val dto = payload.single()
                if (pushCalls == 1) {
                    firstPutGate.await()
                }
                Result.success(
                    ChatFoldersSyncResponse(
                        folders = listOf(dto.copy(updatedAt = 200L + pushCalls, ruleUpdatedAt = 200L + pushCalls)),
                        updatedAt = 200L + pushCalls,
                    ),
                )
            }
        }
        val controller = buildController(state)
        controller.saveFolderRule("f1", ChatFolderRule(includeGroups = true))
        dispatcher.scheduler.runCurrent()
        assertEquals(1, state.pushCalls)

        state.now = 110L
        controller.saveFolderRule("f1", ChatFolderRule(includeGroups = true, unreadOnly = true))
        firstPutGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(2, state.pushCalls)
        val latest = ChatFolderRule(includeGroups = true, unreadOnly = true)
        assertEquals(latest, state.folderRules["f1"])
        assertEquals(ChatFolderRuleSyncPolicy.toDto(latest), state.pushPayloads[1].single().rule)
        assertEquals(201L, state.pushPayloads[1].single().baseRuleUpdatedAt)
        assertFalse(state.localRuleSyncMeta["f1"]!!.dirty)
    }

    private fun stateRules(vararg pairs: Pair<String, ChatFolderRule>): Map<String, ChatFolderRule> =
        mapOf(*pairs)
}
