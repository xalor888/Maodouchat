package com.maodouchat.domain.conversation

import com.maodouchat.core.model.ChatFolderRuleDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatFolderRuleSyncPolicyTest {

    @Test
    fun `dto conversion normalizes invalid filter empty rules and whitespace`() {
        val rule = ChatFolderRule(
            includeGroups = true,
            mutedFilter = FolderMutedFilter.ONLY_MUTED,
            keyword = "  team   core  ",
            excludedChatIds = setOf("c2", " c1 ", ""),
        )
        val dto = ChatFolderRuleSyncPolicy.toDto(rule)
        assertEquals(
            ChatFolderRuleDto(
                includeGroups = true,
                mutedFilter = "ONLY_MUTED",
                keyword = "team core",
                excludedChatIds = listOf("c1", "c2"),
            ),
            dto,
        )
        assertEquals(
            ChatFolderRule(
                includeGroups = true,
                mutedFilter = FolderMutedFilter.ANY,
                keyword = "team core",
                excludedChatIds = setOf("c1", "c2"),
            ),
            ChatFolderRuleSyncPolicy.fromDto(dto?.copy(mutedFilter = "UNKNOWN")),
        )
        assertNull(ChatFolderRuleSyncPolicy.toDto(ChatFolderRule(keyword = "   ")))
        assertNull(ChatFolderRuleSyncPolicy.fromDto(ChatFolderRuleDto()))
    }

    @Test
    fun `sync meta json round trips entries preserves hasBase at zero and survives malformed input`() {
        val meta = mapOf(
            "f1" to ChatFolderRuleSyncEntry(
                updatedAt = 200L,
                dirty = true,
                baseRule = ChatFolderRule(includeDirect = true, excludedChatIds = setOf("c1")),
                baseUpdatedAt = 100L,
                hasBase = true,
            ),
            "f2" to ChatFolderRuleSyncEntry(
                updatedAt = 10L,
                dirty = true,
                baseRule = null,
                baseUpdatedAt = 0L,
                hasBase = true,
            ),
        )
        val decoded = ChatFolderRuleJsonPolicy.decodeSyncMeta(ChatFolderRuleJsonPolicy.encodeSyncMeta(meta))
        assertEquals(meta, decoded)
        assertTrue(ChatFolderRuleJsonPolicy.decodeSyncMeta("not-json").isEmpty())
    }

    @Test
    fun `legacy local rule without meta schedules initial upload when remote is empty`() {
        val localRule = ChatFolderRule(includeGroups = true)
        val result = ChatFolderRuleSyncPolicy.mergeRule(
            localRule = localRule,
            localMeta = null,
            remoteRule = null,
            remoteRuleUpdatedAt = 0L,
        )
        assertEquals(localRule, result.rule)
        assertTrue(result.needsPush)
        assertTrue(result.meta.dirty)
        assertTrue(result.meta.hasBase)
        assertEquals(0L, result.meta.baseUpdatedAt)
    }

    @Test
    fun `clean local state adopts remote rule update and remote clear tombstone`() {
        val remoteRule = ChatFolderRule(includeChannels = true, unreadOnly = true)
        val synced = ChatFolderRuleSyncPolicy.mergeRule(
            localRule = ChatFolderRule(includeDirect = true),
            localMeta = ChatFolderRuleSyncEntry(updatedAt = 10L, dirty = false, baseUpdatedAt = 10L, hasBase = true),
            remoteRule = remoteRule,
            remoteRuleUpdatedAt = 20L,
        )
        assertEquals(remoteRule, synced.rule)
        assertFalse(synced.needsPush)
        assertFalse(synced.meta.dirty)
        assertEquals(20L, synced.meta.baseUpdatedAt)

        val cleared = ChatFolderRuleSyncPolicy.mergeRule(
            localRule = remoteRule,
            localMeta = synced.meta,
            remoteRule = null,
            remoteRuleUpdatedAt = 30L,
        )
        assertNull(cleared.rule)
        assertFalse(cleared.needsPush)
        assertFalse(cleared.meta.dirty)
        assertEquals(30L, cleared.meta.baseUpdatedAt)
    }

    @Test
    fun `three way merge combines non overlapping fields and excluded chat deltas without zombie resurrection`() {
        val base = ChatFolderRule(
            includeGroups = true,
            excludedChatIds = setOf("old_remove", "keep"),
        )
        val local = base.copy(
            unreadOnly = true,
            excludedChatIds = setOf("keep", "local_add"),
        )
        val remote = base.copy(
            keyword = "ops",
            excludedChatIds = setOf("old_remove", "keep", "remote_add"),
        )
        val result = ChatFolderRuleSyncPolicy.mergeRule(
            localRule = local,
            localMeta = ChatFolderRuleSyncEntry(
                updatedAt = 120L,
                dirty = true,
                baseRule = base,
                baseUpdatedAt = 100L,
                hasBase = true,
            ),
            remoteRule = remote,
            remoteRuleUpdatedAt = 150L,
        )
        assertEquals(
            ChatFolderRule(
                includeGroups = true,
                unreadOnly = true,
                keyword = "ops",
                excludedChatIds = setOf("keep", "local_add", "remote_add"),
            ),
            result.rule,
        )
        assertTrue(result.needsPush)
        assertEquals(150L, result.meta.baseUpdatedAt)
        assertEquals(remote, result.meta.baseRule)
        assertEquals(151L, result.meta.updatedAt)
    }

    @Test
    fun `three way merge preserves concurrent additions when base rule was empty at zero`() {
        val result = ChatFolderRuleSyncPolicy.mergeRule(
            localRule = ChatFolderRule(includeGroups = true),
            localMeta = ChatFolderRuleSyncEntry(
                updatedAt = 100L,
                dirty = true,
                baseRule = null,
                baseUpdatedAt = 0L,
                hasBase = true,
            ),
            remoteRule = ChatFolderRule(includeDirect = true),
            remoteRuleUpdatedAt = 150L,
        )
        assertEquals(ChatFolderRule(includeDirect = true, includeGroups = true), result.rule)
        assertTrue(result.needsPush)
    }

    @Test
    fun `same field conflict resolves by timestamp and deterministic canonical tie break`() {
        val base = ChatFolderRule(includeGroups = true, keyword = "base")
        val localOlder = base.copy(keyword = "local")
        val remoteNewer = base.copy(keyword = "remote")
        val remoteWins = ChatFolderRuleSyncPolicy.mergeRule(
            localRule = localOlder,
            localMeta = ChatFolderRuleSyncEntry(
                updatedAt = 120L,
                dirty = true,
                baseRule = base,
                baseUpdatedAt = 100L,
                hasBase = true,
            ),
            remoteRule = remoteNewer,
            remoteRuleUpdatedAt = 150L,
        )
        assertEquals(remoteNewer, remoteWins.rule)
        assertFalse(remoteWins.needsPush)

        val tieA = ChatFolderRule(keyword = "alpha")
        val tieB = ChatFolderRule(keyword = "zeta")
        val fromA = ChatFolderRuleSyncPolicy.mergeRule(
            localRule = tieA,
            localMeta = ChatFolderRuleSyncEntry(updatedAt = 200L, dirty = true, hasBase = false),
            remoteRule = tieB,
            remoteRuleUpdatedAt = 200L,
        )
        val fromB = ChatFolderRuleSyncPolicy.mergeRule(
            localRule = tieB,
            localMeta = ChatFolderRuleSyncEntry(updatedAt = 200L, dirty = true, hasBase = false),
            remoteRule = tieA,
            remoteRuleUpdatedAt = 200L,
        )
        assertEquals(fromA.rule, fromB.rule)
    }

    @Test
    fun `conflict between clear tombstone and remote edit follows timestamp winner`() {
        val base = ChatFolderRule(includeGroups = true)
        val remoteEdited = ChatFolderRule(includeGroups = true, unreadOnly = true)
        val clearWins = ChatFolderRuleSyncPolicy.mergeRule(
            localRule = null,
            localMeta = ChatFolderRuleSyncEntry(
                updatedAt = 200L,
                dirty = true,
                baseRule = base,
                baseUpdatedAt = 100L,
                hasBase = true,
            ),
            remoteRule = remoteEdited,
            remoteRuleUpdatedAt = 150L,
        )
        assertNull(clearWins.rule)
        assertTrue(clearWins.needsPush)

        val editWins = ChatFolderRuleSyncPolicy.mergeRule(
            localRule = null,
            localMeta = ChatFolderRuleSyncEntry(
                updatedAt = 120L,
                dirty = true,
                baseRule = base,
                baseUpdatedAt = 100L,
                hasBase = true,
            ),
            remoteRule = remoteEdited,
            remoteRuleUpdatedAt = 150L,
        )
        assertEquals(remoteEdited, editWins.rule)
        assertFalse(editWins.needsPush)
    }
}
