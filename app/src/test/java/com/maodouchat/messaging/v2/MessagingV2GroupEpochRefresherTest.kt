package com.maodouchat.messaging.v2

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class MessagingV2GroupEpochRefresherTest {

    @Test
    fun `advances revision and invalidates cache and sender key when server revision is newer`() = runTest {
        val actions = mutableListOf<String>()
        val refresher = MessagingV2GroupEpochRefresher(
            currentOwnerUserId = { "u1" },
            currentToken = { "t1" },
            isPurgeInProgress = { false },
            fetchSnapshot = { _, _ -> Result.success(GroupEpochSnapshot(isGroup = true, memberRevision = 9L)) },
            advanceMemberRevision = { chatId, revision ->
                actions += "advance:$chatId:$revision"
                1
            },
            invalidateSnapshot = { owner, chatId -> actions += "cache:$owner:$chatId" },
            invalidateSenderKey = { chatId, owner, revision -> actions += "sk:$owner:$chatId:$revision" },
        )

        assertEquals(9L, refresher.refresh("g1"))
        assertEquals(listOf("advance:g1:9", "cache:u1:g1", "sk:u1:g1:9"), actions)
    }

    @Test
    fun `skips invalidations when local revision is already current`() = runTest {
        val actions = mutableListOf<String>()
        val refresher = MessagingV2GroupEpochRefresher(
            currentOwnerUserId = { "u1" },
            currentToken = { "t1" },
            isPurgeInProgress = { false },
            fetchSnapshot = { _, _ -> Result.success(GroupEpochSnapshot(isGroup = true, memberRevision = 5L)) },
            advanceMemberRevision = { _, _ -> 0 },
            invalidateSnapshot = { _, _ -> actions += "cache" },
            invalidateSenderKey = { _, _, _ -> actions += "sk" },
        )

        assertEquals(5L, refresher.refresh("g1"))
        assertEquals(emptyList(), actions)
    }

    @Test
    fun `aborts before DB mutation when session changes or purge begins during fetch`() = runTest {
        var currentOwner: String? = "u1"
        var purge = false
        var advanced = false
        val refresher = MessagingV2GroupEpochRefresher(
            currentOwnerUserId = { currentOwner },
            currentToken = { "t1" },
            isPurgeInProgress = { purge },
            fetchSnapshot = { _, _ ->
                currentOwner = "u2"
                Result.success(GroupEpochSnapshot(isGroup = true, memberRevision = 8L))
            },
            advanceMemberRevision = { _, _ ->
                advanced = true
                1
            },
            invalidateSnapshot = { _, _ -> advanced = true },
            invalidateSenderKey = { _, _, _ -> advanced = true },
        )

        assertNull(refresher.refresh("g1"))
        assertEquals(false, advanced)

        currentOwner = "u1"
        val purgeRefresher = MessagingV2GroupEpochRefresher(
            currentOwnerUserId = { currentOwner },
            currentToken = { "t1" },
            isPurgeInProgress = { purge },
            fetchSnapshot = { _, _ ->
                purge = true
                Result.success(GroupEpochSnapshot(isGroup = true, memberRevision = 8L))
            },
            advanceMemberRevision = { _, _ ->
                advanced = true
                1
            },
            invalidateSnapshot = { _, _ -> advanced = true },
            invalidateSenderKey = { _, _, _ -> advanced = true },
        )
        assertNull(purgeRefresher.refresh("g1"))
        assertEquals(false, advanced)
    }

    @Test
    fun `returns null for non-group failure or blank session and rethrows cancellation`() = runTest {
        val failures = mutableListOf<String>()
        val nonGroup = MessagingV2GroupEpochRefresher(
            currentOwnerUserId = { "u1" },
            currentToken = { "t1" },
            isPurgeInProgress = { false },
            fetchSnapshot = { _, _ -> Result.success(GroupEpochSnapshot(isGroup = false, memberRevision = 4L)) },
            advanceMemberRevision = { _, _ -> error("must not advance") },
            invalidateSnapshot = { _, _ -> error("must not invalidate") },
            invalidateSenderKey = { _, _, _ -> error("must not invalidate") },
        )
        assertNull(nonGroup.refresh("d1"))

        val networkFail = MessagingV2GroupEpochRefresher(
            currentOwnerUserId = { "u1" },
            currentToken = { "t1" },
            isPurgeInProgress = { false },
            fetchSnapshot = { _, _ -> Result.failure(IOException("offline")) },
            advanceMemberRevision = { _, _ -> error("must not advance") },
            invalidateSnapshot = { _, _ -> },
            invalidateSenderKey = { _, _, _ -> },
            onFailure = { id, _ -> failures += id },
        )
        assertNull(networkFail.refresh("g1"))
        assertEquals(listOf("g1"), failures)

        val cancelled = MessagingV2GroupEpochRefresher(
            currentOwnerUserId = { "u1" },
            currentToken = { "t1" },
            isPurgeInProgress = { false },
            fetchSnapshot = { _, _ -> Result.failure(CancellationException("stop")) },
            advanceMemberRevision = { _, _ -> error("must not advance") },
            invalidateSnapshot = { _, _ -> },
            invalidateSenderKey = { _, _, _ -> },
        )
        assertFailsWith<CancellationException> { cancelled.refresh("g1") }
    }
}
