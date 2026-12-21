package com.maodouchat.domain.calls

import com.maodouchat.core.model.CallType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CallLogWriterTest {

    private class Fixture {
        var now = 5_000L
        var callId = "call-1"
        var ownerId = "u1"
        var state = CallUiState(
            contactId = "u2",
            contactName = "Bob",
            callType = CallType.VIDEO,
            isIncoming = true,
        )
        val stored = mutableListOf<CallLogEntry>()
        val upserts = mutableListOf<Pair<CallLogEntry, String?>>()

        fun writer() = CallLogWriter(
            listCallLogs = { peerId -> stored.filter { it.peerId == peerId } },
            upsertCallLog = { entry, expected -> upserts += entry to expected },
            currentState = { state },
            activeCallId = { callId },
            callLogOwnerUserId = { ownerId },
            nowMillis = { now },
        )
    }

    private fun storedEntry(state: State, startedAt: Long = 1_000L, durationMs: Long = 100L) =
        CallLogEntry(
            id = "call-1",
            peerId = "u2",
            peerName = "Bob",
            isVideo = true,
            direction = Direction.INCOMING,
            state = state,
            startedAt = startedAt,
            durationMs = durationMs,
            isGroup = false,
        )

    @Test
    fun blankCallIdDoesNothing() {
        val f = Fixture()
        f.callId = ""
        f.writer().writeCallLog(State.ANSWERED)

        assertTrue(f.upserts.isEmpty())
    }

    @Test
    fun blankPeerDoesNothing() {
        val f = Fixture()
        f.state = f.state.copy(contactId = "")
        f.writer().writeCallLog(State.ANSWERED)

        assertTrue(f.upserts.isEmpty())
    }

    @Test
    fun newEntryWritesStartedAtNowWithZeroDuration() {
        val f = Fixture()
        f.writer().writeCallLog(State.MISSED)

        val (entry, expected) = f.upserts.single()
        assertEquals("call-1", entry.id)
        assertEquals("u2", entry.peerId)
        assertEquals("Bob", entry.peerName)
        assertTrue(entry.isVideo)
        assertEquals(Direction.INCOMING, entry.direction)
        assertEquals(State.MISSED, entry.state)
        assertEquals(5_000L, entry.startedAt)
        assertEquals(0L, entry.durationMs)
        assertEquals("u1", expected)
    }

    @Test
    fun blankContactNameFallsBackToPeerId() {
        val f = Fixture()
        f.state = f.state.copy(contactName = "")
        f.writer().writeCallLog(State.MISSED)

        assertEquals("u2", f.upserts.single().first.peerName)
    }

    @Test
    fun answeredOverMissedResetsStartedAt() {
        val f = Fixture()
        f.stored += storedEntry(State.MISSED)
        f.writer().writeCallLog(State.ANSWERED)

        val entry = f.upserts.single().first
        assertEquals(State.ANSWERED, entry.state)
        assertEquals(5_000L, entry.startedAt)
        assertEquals(100L, entry.durationMs)
    }

    @Test
    fun answeredOverAnsweredAccumulatesDuration() {
        val f = Fixture()
        f.stored += storedEntry(State.ANSWERED)
        f.writer().writeCallLog(State.ANSWERED)

        val entry = f.upserts.single().first
        assertEquals(1_000L, entry.startedAt)
        assertEquals(4_000L, entry.durationMs)
    }

    @Test
    fun missedOverAnsweredKeepsStartedAt() {
        val f = Fixture()
        f.stored += storedEntry(State.ANSWERED)
        f.writer().writeCallLog(State.MISSED)

        val entry = f.upserts.single().first
        assertEquals(State.MISSED, entry.state)
        assertEquals(1_000L, entry.startedAt)
        assertEquals(100L, entry.durationMs)
    }

    @Test
    fun outgoingAudioGroupEntry() {
        val f = Fixture()
        f.state = f.state.copy(isIncoming = false, callType = CallType.AUDIO, isGroupCall = true)
        f.writer().writeCallLog(State.ANSWERED)

        val entry = f.upserts.single().first
        assertEquals(Direction.OUTGOING, entry.direction)
        assertEquals(false, entry.isVideo)
        assertTrue(entry.isGroup)
    }

    @Test
    fun blankOwnerPassesNullExpectedUserId() {
        val f = Fixture()
        f.ownerId = ""
        f.writer().writeCallLog(State.MISSED)

        assertEquals(null, f.upserts.single().second)
    }

    @Test
    fun groupCallLogWriteRejectedAfterAccountSwitch() {
        var ownerSnapshot = ""
        val reset = CallSessionResetController(
            beginCallSession = { _, _ -> 1L },
            newCallId = { "call-1" },
            setEndingCall = {},
            setActiveCallId = {},
            setActiveGroupId = {},
            setMeshGroupMemberIds = {},
            setGroupMemberIds = {},
            setPendingOfferSdp = {},
            setCallLogOwnerUserId = { ownerSnapshot = it },
            ownerUserId = { "u1" },
        )
        reset.resetForNewGroupCall("g-1", listOf("u2", "u3"), "u1")
        assertEquals("u1", ownerSnapshot)

        // 通话中换号：liveUserId 变成 u2；upsert 按 CallLogStore.upsert 同款 expectedUserId 守卫落盘。
        val liveUserId = "u2"
        val stored = mutableListOf<Pair<String, CallLogEntry>>()
        val writer = CallLogWriter(
            listCallLogs = { peerId ->
                stored.filter { it.first == liveUserId }.map { it.second }.filter { it.peerId == peerId }
            },
            upsertCallLog = { entry, expectedUserId ->
                if (expectedUserId == null || expectedUserId == liveUserId) {
                    stored += liveUserId to entry
                }
            },
            currentState = {
                CallUiState(
                    contactId = "g-1",
                    contactName = "Group",
                    callType = CallType.AUDIO,
                    isGroupCall = true,
                )
            },
            activeCallId = { "call-1" },
            callLogOwnerUserId = { ownerSnapshot },
            nowMillis = { 5_000L },
        )
        writer.writeCallLog(State.ANSWERED)

        assertTrue(stored.isEmpty(), "换号后旧账号群呼记录不得写进新账号: $stored")
    }
}
