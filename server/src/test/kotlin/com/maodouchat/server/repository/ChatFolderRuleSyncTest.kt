package com.maodouchat.server.repository

import com.maodouchat.server.db.ChatFolders
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.model.ChatFolderDto
import com.maodouchat.server.model.ChatFolderRuleDto
import com.maodouchat.server.model.ChatFoldersSyncRequest
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatFolderRuleSyncTest {

    private val seq = AtomicInteger(0)

    private fun setupDb(): ChatFolderRepository {
        val dbUrl =
            "jdbc:h2:mem:chat-folder-rule-sync-${System.nanoTime()}-${seq.incrementAndGet()};MODE=PostgreSQL;DB_CLOSE_DELAY=-1"
        Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()
        transaction {
            listOf("u1", "u2", "u_deleted").forEach { uid ->
                Users.insert {
                    it[id] = uid
                    it[name] = uid
                    it[email] = "$uid@test.local"
                    it[passwordHash] = "x"
                    if (uid == "u_deleted") {
                        it[deletedAt] = 100L
                    }
                }
            }
            listOf(
                "c_group" to "GROUP",
                "c_direct" to "DIRECT",
                "c_secret" to "SECRET",
                "c_other" to "GROUP",
            ).forEach { (cid, type) ->
                Chats.insert {
                    it[id] = cid
                    it[isGroup] = type == "GROUP"
                    it[chatType] = type
                }
            }
            listOf(
                "c_group" to "u1",
                "c_direct" to "u1",
                "c_secret" to "u1",
                "c_other" to "u2",
            ).forEach { (cid, uid) ->
                ChatParticipants.insert {
                    it[chatId] = cid
                    it[userId] = uid
                    it[joinedAt] = 1L
                }
            }
        }
        return ChatFolderRepository()
    }

    @Test
    fun `rule round trips persists tombstone and normalizes invalid fields`(): Unit = runBlocking {
        val repo = setupDb()
        val saved = repo.replaceFolders(
            "u1",
            ChatFoldersSyncRequest(
                folders = listOf(
                    ChatFolderDto(
                        id = "f1",
                        name = "Work",
                        sortOrder = 0,
                        chatIds = listOf("c_direct"),
                        rule = ChatFolderRuleDto(
                            includeGroups = true,
                            unreadOnly = true,
                            mutedFilter = "BOGUS",
                            keyword = "   team   ${"x".repeat(40)} ",
                            excludedChatIds = listOf("c_group", "c_secret", "c_other", "c_group", "bad id"),
                        ),
                        ruleUpdatedAt = 50L,
                    ),
                ),
            ),
        )
        val folder = saved.folders.single()
        assertFalse(folder.ruleConflict)
        assertTrue(folder.ruleUpdatedAt > 0L)
        assertEquals("ANY", folder.rule?.mutedFilter)
        assertEquals(32, folder.rule?.keyword?.length)
        assertEquals(listOf("c_group"), folder.rule?.excludedChatIds)

        val restored = repo.getFolders("u1")
        assertEquals(folder.rule, restored.folders.single().rule)
        assertEquals(folder.ruleUpdatedAt, restored.folders.single().ruleUpdatedAt)

        val cleared = repo.replaceFolders(
            "u1",
            ChatFoldersSyncRequest(
                folders = listOf(
                    ChatFolderDto(
                        id = "f1",
                        name = "Work",
                        sortOrder = 0,
                        chatIds = listOf("c_direct"),
                        rule = null,
                        ruleUpdatedAt = folder.ruleUpdatedAt + 10L,
                        baseRuleUpdatedAt = folder.ruleUpdatedAt,
                    ),
                ),
            ),
        )
        val clearedFolder = cleared.folders.single()
        assertNull(clearedFolder.rule)
        assertTrue(clearedFolder.ruleUpdatedAt > folder.ruleUpdatedAt)
        assertFalse(clearedFolder.ruleConflict)
        assertEquals(clearedFolder.ruleUpdatedAt, repo.getFolders("u1").folders.single().ruleUpdatedAt)
    }

    @Test
    fun `legacy client put preserves existing rule and no op rename keeps ruleUpdatedAt`(): Unit = runBlocking {
        val repo = setupDb()
        val initial = repo.replaceFolders(
            "u1",
            ChatFoldersSyncRequest(
                folders = listOf(
                    ChatFolderDto(
                        id = "f1",
                        name = "Work",
                        rule = ChatFolderRuleDto(includeGroups = true),
                        ruleUpdatedAt = 10L,
                    ),
                ),
            ),
        ).folders.single()

        val legacyPut = repo.replaceFolders(
            "u1",
            ChatFoldersSyncRequest(
                folders = listOf(
                    ChatFolderDto(
                        id = "f1",
                        name = "Work Renamed",
                        chatIds = listOf("c_direct"),
                    ),
                ),
            ),
        ).folders.single()
        assertEquals("Work Renamed", legacyPut.name)
        assertEquals(listOf("c_direct"), legacyPut.chatIds)
        assertEquals(initial.rule, legacyPut.rule)
        assertEquals(initial.ruleUpdatedAt, legacyPut.ruleUpdatedAt)
        assertFalse(legacyPut.ruleConflict)

        val noOpRulePut = repo.replaceFolders(
            "u1",
            ChatFoldersSyncRequest(
                folders = listOf(
                    ChatFolderDto(
                        id = "f1",
                        name = "Work Final",
                        chatIds = listOf("c_direct"),
                        rule = initial.rule,
                        ruleUpdatedAt = initial.ruleUpdatedAt,
                        baseRuleUpdatedAt = initial.ruleUpdatedAt,
                    ),
                ),
            ),
        ).folders.single()
        assertEquals("Work Final", noOpRulePut.name)
        assertEquals(initial.ruleUpdatedAt, noOpRulePut.ruleUpdatedAt)
        assertFalse(noOpRulePut.ruleConflict)
    }

    @Test
    fun `stale base and stale unversioned puts report ruleConflict without clobbering server rule`(): Unit = runBlocking {
        val repo = setupDb()
        val v1 = repo.replaceFolders(
            "u1",
            ChatFoldersSyncRequest(
                folders = listOf(
                    ChatFolderDto(
                        id = "f1",
                        name = "Work",
                        rule = ChatFolderRuleDto(includeGroups = true),
                        ruleUpdatedAt = 10L,
                    ),
                ),
            ),
        ).folders.single()
        val v2 = repo.replaceFolders(
            "u1",
            ChatFoldersSyncRequest(
                folders = listOf(
                    ChatFolderDto(
                        id = "f1",
                        name = "Work",
                        rule = ChatFolderRuleDto(includeGroups = true, keyword = "ops"),
                        ruleUpdatedAt = v1.ruleUpdatedAt + 1L,
                        baseRuleUpdatedAt = v1.ruleUpdatedAt,
                    ),
                ),
            ),
        ).folders.single()

        val staleBase = repo.replaceFolders(
            "u1",
            ChatFoldersSyncRequest(
                folders = listOf(
                    ChatFolderDto(
                        id = "f1",
                        name = "Work",
                        rule = ChatFolderRuleDto(includeGroups = true, unreadOnly = true),
                        ruleUpdatedAt = v2.ruleUpdatedAt + 100L,
                        baseRuleUpdatedAt = v1.ruleUpdatedAt,
                    ),
                ),
            ),
        ).folders.single()
        assertTrue(staleBase.ruleConflict)
        assertEquals(v2.rule, staleBase.rule)
        assertEquals(v2.ruleUpdatedAt, staleBase.ruleUpdatedAt)

        val staleUnversioned = repo.replaceFolders(
            "u1",
            ChatFoldersSyncRequest(
                folders = listOf(
                    ChatFolderDto(
                        id = "f1",
                        name = "Work",
                        rule = ChatFolderRuleDto(includeDirect = true),
                        ruleUpdatedAt = v2.ruleUpdatedAt - 1L,
                    ),
                ),
            ),
        ).folders.single()
        assertTrue(staleUnversioned.ruleConflict)
        assertEquals(v2.rule, staleUnversioned.rule)
    }

    @Test
    fun `rules stay isolated per account and deleted users cannot write`(): Unit = runBlocking {
        val repo = setupDb()
        repo.replaceFolders(
            "u1",
            ChatFoldersSyncRequest(
                folders = listOf(
                    ChatFolderDto(
                        id = "shared_id",
                        name = "U1",
                        rule = ChatFolderRuleDto(includeGroups = true, excludedChatIds = listOf("c_group")),
                        ruleUpdatedAt = 10L,
                    ),
                ),
            ),
        )
        repo.replaceFolders(
            "u2",
            ChatFoldersSyncRequest(
                folders = listOf(
                    ChatFolderDto(
                        id = "shared_id",
                        name = "U2",
                        rule = ChatFolderRuleDto(includeChannels = true, excludedChatIds = listOf("c_group", "c_other")),
                        ruleUpdatedAt = 10L,
                    ),
                ),
            ),
        )
        val u1 = repo.getFolders("u1").folders.single()
        val u2 = repo.getFolders("u2").folders.single()
        assertEquals(true, u1.rule?.includeGroups)
        assertEquals(listOf("c_group"), u1.rule?.excludedChatIds)
        assertEquals(true, u2.rule?.includeChannels)
        assertEquals(listOf("c_other"), u2.rule?.excludedChatIds)

        val deletedResp = repo.replaceFolders(
            "u_deleted",
            ChatFoldersSyncRequest(
                folders = listOf(ChatFolderDto(id = "f1", name = "Nope", rule = ChatFolderRuleDto(includeDirect = true), ruleUpdatedAt = 10L)),
            ),
        )
        assertTrue(deletedResp.folders.isEmpty())
        assertEquals(0L, deletedResp.updatedAt)
    }

    @Test
    fun `getFolders filters out secret or departed excluded chat ids persisted directly`(): Unit = runBlocking {
        val repo = setupDb()
        transaction {
            ChatFolders.insert {
                it[userId] = "u1"
                it[folderId] = "f_raw"
                it[name] = "Raw"
                it[sortOrder] = 0
                it[chatIdsJson] = "[]"
                it[ruleJson] = """{"excludedChatIds":["c_secret","c_other","c_direct"]}"""
                it[ruleUpdatedAt] = 55L
                it[updatedAt] = 55L
            }
        }
        val folder = repo.getFolders("u1").folders.single()
        assertEquals(listOf("c_direct"), folder.rule?.excludedChatIds)
        assertEquals(55L, folder.ruleUpdatedAt)
    }
}
