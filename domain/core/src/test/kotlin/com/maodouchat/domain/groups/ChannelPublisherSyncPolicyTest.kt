package com.maodouchat.domain.groups

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.ChannelPublisherSettingsDto
import com.maodouchat.core.model.UpdateChannelPublisherSettingsRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChannelPublisherSyncPolicyTest {

    @Test
    fun `json codec migrates legacy local settings as dirty pending upload and round trips sync entries`() {
        val legacyCustom = ChannelPublisherJsonPolicy.decodeSyncEntry(
            """{"signMessages":true,"includeCustomTitle":false}""",
        )
        assertEquals(ChannelPublisherSettings(signMessages = true, includeCustomTitle = false), legacyCustom.settings)
        assertEquals(0L, legacyCustom.syncedVersion)
        assertTrue(legacyCustom.dirty)

        val legacyDefault = ChannelPublisherJsonPolicy.decodeSyncEntry(
            """{"signMessages":false,"includeCustomTitle":true}""",
        )
        assertEquals(ChannelPublisherSettings(), legacyDefault.settings)
        assertFalse(legacyDefault.dirty)
        assertTrue(legacyDefault.isEphemeralDefault)

        val synced = ChannelPublisherSyncEntry(
            settings = ChannelPublisherSettings(signMessages = true, includeCustomTitle = true),
            syncedVersion = 5L,
            updatedAt = 900L,
            dirty = false,
        )
        val encoded = ChannelPublisherJsonPolicy.encodeSyncEntry(synced)
        assertEquals(synced, ChannelPublisherJsonPolicy.decodeSyncEntry(encoded))
        assertEquals(ChannelPublisherSyncEntry(), ChannelPublisherJsonPolicy.decodeSyncEntry("{bad-json"))
    }

    @Test
    fun `recordLocalChange clears unsynced default and preserves syncedVersion when resetting synced default`() {
        val unsyncedCustom = ChannelPublisherSyncPolicy.recordLocalChange(
            current = ChannelPublisherSyncEntry(),
            next = ChannelPublisherSettings(signMessages = true, includeCustomTitle = true),
            nowMs = 100L,
        )
        assertTrue(unsyncedCustom.dirty)
        assertEquals(0L, unsyncedCustom.syncedVersion)

        val unsyncedReset = ChannelPublisherSyncPolicy.recordLocalChange(
            current = unsyncedCustom,
            next = ChannelPublisherSettings(),
            nowMs = 200L,
        )
        assertTrue(unsyncedReset.isEphemeralDefault)

        val syncedCustom = ChannelPublisherSyncEntry(
            settings = ChannelPublisherSettings(signMessages = true, includeCustomTitle = false),
            syncedVersion = 3L,
            updatedAt = 300L,
            dirty = false,
        )
        val syncedReset = ChannelPublisherSyncPolicy.recordLocalChange(
            current = syncedCustom,
            next = ChannelPublisherSettings(),
            nowMs = 400L,
        )
        assertEquals(ChannelPublisherSettings(), syncedReset.settings)
        assertEquals(3L, syncedReset.syncedVersion)
        assertTrue(syncedReset.dirty)
        assertFalse(syncedReset.isEphemeralDefault)
    }

    @Test
    fun `reconcileRemote enforces monotonic versions and offline dirty precedence`() {
        val localV3 = ChannelPublisherSyncEntry(
            settings = ChannelPublisherSettings(signMessages = true, includeCustomTitle = true),
            syncedVersion = 3L,
            updatedAt = 30L,
            dirty = false,
        )
        assertEquals(
            ChannelPublisherReconcileDecision.Ignore,
            ChannelPublisherSyncPolicy.reconcileRemote(
                localV3,
                ChannelPublisherSettingsDto("ch_1", signMessages = false, version = 2L, updatedAt = 20L),
            ),
        )

        val dirtySameBase = localV3.copy(
            settings = ChannelPublisherSettings(signMessages = false, includeCustomTitle = false),
            dirty = true,
        )
        assertEquals(
            ChannelPublisherReconcileDecision.KeepAndPush(dirtySameBase),
            ChannelPublisherSyncPolicy.reconcileRemote(
                dirtySameBase,
                ChannelPublisherSettingsDto("ch_1", signMessages = true, includeCustomTitle = true, version = 3L, updatedAt = 30L),
            ),
        )

        val remoteMatchesDirty = ChannelPublisherSettingsDto(
            channelId = "ch_1",
            signMessages = false,
            includeCustomTitle = false,
            version = 3L,
            updatedAt = 35L,
        )
        assertEquals(
            ChannelPublisherReconcileDecision.Persist(ChannelPublisherSyncPolicy.toSyncEntry(remoteMatchesDirty)),
            ChannelPublisherSyncPolicy.reconcileRemote(dirtySameBase, remoteMatchesDirty),
        )

        val newerRemote = ChannelPublisherSettingsDto(
            channelId = "ch_1",
            signMessages = true,
            includeCustomTitle = false,
            version = 4L,
            updatedAt = 40L,
        )
        assertEquals(
            ChannelPublisherReconcileDecision.Persist(ChannelPublisherSyncPolicy.toSyncEntry(newerRemote)),
            ChannelPublisherSyncPolicy.reconcileRemote(dirtySameBase, newerRemote),
        )
    }

    @Test
    fun `coordinator keeps dirty state offline and retries cleanly on later sync`() = runTest {
        val store = mutableMapOf<String, ChannelPublisherSyncEntry>()
        var failPush = true
        val coordinator = ChannelPublisherSettingsSyncCoordinator(
            readLocal = { user, ch -> store["$user:$ch"] ?: ChannelPublisherSyncEntry() },
            writeLocal = { user, ch, entry -> store["$user:$ch"] = entry },
            fetchRemote = { _, ch -> Result.success(ChannelPublisherSettingsDto(ch, version = 0L)) },
            pushRemote = { _, ch, req ->
                if (failPush) {
                    Result.failure(IOException("offline"))
                } else {
                    Result.success(
                        ChannelPublisherSettingsDto(
                            channelId = ch,
                            signMessages = req.signMessages,
                            includeCustomTitle = req.includeCustomTitle,
                            version = (req.expectedVersion ?: 0L) + 1L,
                            updatedAt = 500L,
                        ),
                    )
                }
            },
            sessionMayContinue = { true },
            nowMs = { 100L },
        )

        val local = coordinator.updateLocal(
            "u1",
            "ch_1",
            ChannelPublisherSettings(signMessages = true, includeCustomTitle = false),
        )
        assertTrue(local!!.dirty)

        val offlineAfterFail = coordinator.pushPending("u1", "ch_1")
        assertTrue(offlineAfterFail!!.dirty)
        assertEquals(0L, offlineAfterFail.syncedVersion)

        failPush = false
        val synced = coordinator.syncChannel("u1", "ch_1")
        assertFalse(synced!!.dirty)
        assertEquals(1L, synced.syncedVersion)
        assertTrue(synced.settings.signMessages)
        assertFalse(synced.settings.includeCustomTitle)
    }

    @Test
    fun `coordinator resolves 409 conflict and clears dirty on 403 role revocation`() = runTest {
        val store = mutableMapOf(
            "u1:ch_1" to ChannelPublisherSyncEntry(
                settings = ChannelPublisherSettings(signMessages = true, includeCustomTitle = true),
                syncedVersion = 1L,
                updatedAt = 10L,
                dirty = true,
            ),
        )
        var remoteDto = ChannelPublisherSettingsDto(
            channelId = "ch_1",
            signMessages = false,
            includeCustomTitle = false,
            version = 2L,
            updatedAt = 20L,
        )
        var pushError = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 409,
            serverCode = ChannelPublisherSyncPolicy.ERROR_CODE_CONFLICT,
        )
        val coordinator = ChannelPublisherSettingsSyncCoordinator(
            readLocal = { user, ch -> store["$user:$ch"] ?: ChannelPublisherSyncEntry() },
            writeLocal = { user, ch, entry -> store["$user:$ch"] = entry },
            fetchRemote = { _, _ -> Result.success(remoteDto) },
            pushRemote = { _, _, _ -> Result.failure(pushError) },
            sessionMayContinue = { true },
        )

        val resolvedConflict = coordinator.pushPending("u1", "ch_1")
        assertFalse(resolvedConflict!!.dirty)
        assertEquals(2L, resolvedConflict.syncedVersion)
        assertFalse(resolvedConflict.settings.signMessages)
        assertFalse(resolvedConflict.settings.includeCustomTitle)

        store["u1:ch_1"] = resolvedConflict.copy(
            settings = ChannelPublisherSettings(signMessages = true, includeCustomTitle = false),
            dirty = true,
        )
        pushError = ApiException(
            kind = ApiFailureKind.HTTP,
            statusCode = 403,
            serverCode = ChannelPublisherSyncPolicy.ERROR_CODE_ROLE_REQUIRED,
        )
        val resolvedForbidden = coordinator.pushPending("u1", "ch_1")
        assertFalse(resolvedForbidden!!.dirty)
        assertEquals(2L, resolvedForbidden.syncedVersion)
        assertFalse(resolvedForbidden.settings.signMessages)
    }

    @Test
    fun `coordinator drops stale in-flight response after account switch and gates redundant event pulls`() = runTest {
        val store = mutableMapOf<String, ChannelPublisherSyncEntry>()
        var activeUser = "user-a"
        var fetchCalls = 0
        val gate = CompletableDeferred<Unit>()
        val coordinator = ChannelPublisherSettingsSyncCoordinator(
            readLocal = { user, ch -> store["$user:$ch"] ?: ChannelPublisherSyncEntry() },
            writeLocal = { user, ch, entry -> store["$user:$ch"] = entry },
            fetchRemote = { _, ch ->
                fetchCalls++
                gate.await()
                Result.success(ChannelPublisherSettingsDto(ch, signMessages = true, version = 3L, updatedAt = 30L))
            },
            pushRemote = { _, _, _ -> error("unexpected push") },
            sessionMayContinue = { owner -> owner == activeUser },
        )

        val inFlight = async { coordinator.syncChannel("user-a", "ch_1", eventVersion = 3L) }
        activeUser = "user-b"
        gate.complete(Unit)
        assertNull(inFlight.await())
        assertTrue(store.isEmpty())

        store["user-b:ch_1"] = ChannelPublisherSyncEntry(
            settings = ChannelPublisherSettings(signMessages = true),
            syncedVersion = 3L,
            updatedAt = 30L,
            dirty = false,
        )
        val before = fetchCalls
        val skipped = coordinator.syncChannel("user-b", "ch_1", eventVersion = 3L)
        assertEquals(before, fetchCalls)
        assertEquals(3L, skipped?.syncedVersion)
        assertEquals(3L, ChannelPublisherSyncPolicy.parseEventVersion("3"))
        assertNull(ChannelPublisherSyncPolicy.parseEventVersion("0"))
        assertNull(ChannelPublisherSyncPolicy.parseEventVersion("not-a-number"))
    }

    @Test
    fun `double toggle during in-flight push keeps latest dirty setting at advanced version`() = runTest {
        val store = mutableMapOf<String, ChannelPublisherSyncEntry>()
        val pushStarted = CompletableDeferred<Unit>()
        val allowPushFinish = CompletableDeferred<Unit>()
        val seenRequests = mutableListOf<UpdateChannelPublisherSettingsRequest>()
        val coordinator = ChannelPublisherSettingsSyncCoordinator(
            readLocal = { user, ch -> store["$user:$ch"] ?: ChannelPublisherSyncEntry() },
            writeLocal = { user, ch, entry -> store["$user:$ch"] = entry },
            fetchRemote = { _, ch -> Result.success(ChannelPublisherSettingsDto(ch, version = 0L)) },
            pushRemote = { _, ch, req ->
                seenRequests += req
                if (seenRequests.size == 1) {
                    pushStarted.complete(Unit)
                    allowPushFinish.await()
                }
                Result.success(
                    ChannelPublisherSettingsDto(
                        channelId = ch,
                        signMessages = req.signMessages,
                        includeCustomTitle = req.includeCustomTitle,
                        version = (req.expectedVersion ?: 0L) + 1L,
                        updatedAt = 200L + seenRequests.size,
                    ),
                )
            },
            sessionMayContinue = { true },
            nowMs = { 100L },
        )

        coordinator.updateLocal("u1", "ch_1", ChannelPublisherSettings(signMessages = true, includeCustomTitle = true))
        val firstPush = async { coordinator.pushPending("u1", "ch_1") }
        pushStarted.await()
        coordinator.updateLocal("u1", "ch_1", ChannelPublisherSettings(signMessages = true, includeCustomTitle = false))
        allowPushFinish.complete(Unit)

        val afterFirst = firstPush.await()!!
        assertEquals(1L, afterFirst.syncedVersion)
        assertTrue(afterFirst.dirty)
        assertFalse(afterFirst.settings.includeCustomTitle)

        val afterSecond = coordinator.pushPending("u1", "ch_1")!!
        assertEquals(2L, afterSecond.syncedVersion)
        assertFalse(afterSecond.dirty)
        assertFalse(afterSecond.settings.includeCustomTitle)
        assertEquals(listOf(0L, 1L), seenRequests.map { it.expectedVersion })
    }
}
