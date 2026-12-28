package com.maodouchat.data.repository

import com.maodouchat.core.model.ChannelPublisherSettingsDto
import com.maodouchat.domain.groups.ChannelPublisherSettings
import com.maodouchat.domain.groups.ChannelPublisherSyncEntry
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChannelPublisherSettingsRepositoryTest {

    @Test
    fun `updateLocalAndSync writes locally immediately and syncs per account`() = runTest {
        val store = mutableMapOf<String, ChannelPublisherSyncEntry>()
        val bgScope = TestScope(StandardTestDispatcher(testScheduler))
        var activeUser = "u1"
        val repo = ChannelPublisherSettingsRepository(
            readLocalEntry = { owner, ch -> store["$owner:$ch"] ?: ChannelPublisherSyncEntry() },
            writeLocalEntry = { owner, ch, entry -> store["$owner:$ch"] = entry },
            fetchRemote = { _, ch ->
                Result.success(ChannelPublisherSettingsDto(ch, signMessages = false, includeCustomTitle = true, version = 0L))
            },
            pushRemote = { _, ch, req ->
                Result.success(
                    ChannelPublisherSettingsDto(
                        channelId = ch,
                        signMessages = req.signMessages,
                        includeCustomTitle = req.includeCustomTitle,
                        version = (req.expectedVersion ?: 0L) + 1L,
                        updatedAt = 123L,
                    ),
                )
            },
            ownerUserIdProvider = { activeUser },
            sessionMayContinue = { owner -> owner == activeUser },
            backgroundScope = bgScope,
            nowMs = { 50L },
        )

        val immediate = repo.updateLocalAndSync("ch_1", ChannelPublisherSettings(signMessages = true, includeCustomTitle = false))
        assertTrue(immediate.signMessages)
        assertTrue(store["u1:ch_1"]!!.dirty)

        bgScope.advanceUntilIdle()
        assertFalse(store["u1:ch_1"]!!.dirty)
        assertEquals(1L, store["u1:ch_1"]!!.syncedVersion)

        activeUser = "u2"
        assertEquals(ChannelPublisherSettings(), repo.getLocalSettings("ch_1"))
    }

    @Test
    fun `blank owner short circuits sync and pushPending trims owner and respects session gate`() = runTest {
        val store = mutableMapOf(
            "u1:ch_1" to ChannelPublisherSyncEntry(
                settings = ChannelPublisherSettings(signMessages = true, includeCustomTitle = false),
                syncedVersion = 0L,
                dirty = true,
            ),
        )
        var fetchCalls = 0
        var pushCalls = 0
        var allowSession = false
        val repo = ChannelPublisherSettingsRepository(
            readLocalEntry = { owner, ch -> store["$owner:$ch"] ?: ChannelPublisherSyncEntry() },
            writeLocalEntry = { owner, ch, entry -> store["$owner:$ch"] = entry },
            fetchRemote = { _, ch ->
                fetchCalls++
                Result.success(ChannelPublisherSettingsDto(ch))
            },
            pushRemote = { _, ch, req ->
                pushCalls++
                Result.success(ChannelPublisherSettingsDto(ch, req.signMessages, req.includeCustomTitle, 1L))
            },
            ownerUserIdProvider = { " " },
            sessionMayContinue = { allowSession },
        )

        assertNull(repo.syncChannel("ch_1"))
        assertNull(repo.pushPending("ch_1"))
        assertEquals(0, fetchCalls)
        assertEquals(0, pushCalls)

        assertNull(repo.pushPending("ch_1", ownerUserId = " u1 "))
        assertEquals(0, pushCalls)

        allowSession = true
        val pushed = repo.pushPending("ch_1", ownerUserId = " u1 ")
        assertEquals(ChannelPublisherSettings(signMessages = true, includeCustomTitle = false), pushed)
        assertEquals(1, pushCalls)
        assertFalse(store["u1:ch_1"]!!.dirty)
    }
}
