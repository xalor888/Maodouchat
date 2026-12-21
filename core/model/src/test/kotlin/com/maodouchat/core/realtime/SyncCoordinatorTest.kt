package com.maodouchat.core.realtime

import com.maodouchat.core.network.SyncApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncCoordinatorTest {

    private class FakeCursorStore(initial: Long = 0L) : SyncCursorStore {
        var value: Long = initial
        val writes = mutableListOf<Long>()

        override fun read(): Long = value

        override fun write(pts: Long) {
            writes.add(pts)
            if (pts > value) value = pts
        }
    }

    private fun event(pts: Long, kind: String = SyncEventKind.MESSAGE, conv: String = "dm_1") =
        SyncEvent(pts = pts, kind = kind, conversationId = conv, payloadRef = "msg_$pts", createdAt = pts * 10L)

    @Test
    fun `executes fetch then dispatch then ack then write in exact order`() = runTest {
        val trace = mutableListOf<String>()
        val cursorStore = object : SyncCursorStore {
            var current = 10L
            override fun read(): Long {
                trace.add("read:$current")
                return current
            }
            override fun write(pts: Long) {
                trace.add("write:$pts")
                current = pts
            }
        }
        val api = object : SyncApi {
            override suspend fun fetchSync(
                token: String,
                since: Long,
                limit: Int,
                conversationId: String?,
            ): Result<SyncPage> {
                trace.add("fetch:$since")
                return Result.success(
                    SyncPage(
                        events = listOf(event(11L), event(12L)),
                        nextPts = 12L,
                        hasMore = false,
                    ),
                )
            }

            override suspend fun ackSync(token: String, pts: Long): Result<SyncAckResponse> {
                trace.add("ack:$pts")
                return Result.success(SyncAckResponse(pts = pts))
            }
        }
        val coordinator = SyncCoordinator(
            api = api,
            cursorStore = cursorStore,
            listener = SyncEventListener { e -> trace.add("event:${e.pts}") },
        )

        val result = coordinator.syncOnce(token = "jwt-1")

        assertTrue(result.isSuccess)
        assertEquals(
            SyncOutcome(pagesFetched = 1, eventsProcessed = 2, finalPts = 12L, hasMoreRemaining = false),
            result.getOrThrow(),
        )
        assertEquals(
            listOf("read:10", "fetch:10", "event:11", "event:12", "ack:12", "write:12"),
            trace,
        )
    }

    @Test
    fun `paginates while hasMore is true and advances cursor per page`() = runTest {
        val pages = ArrayDeque(
            listOf(
                SyncPage(events = listOf(event(1L), event(2L)), nextPts = 2L, hasMore = true),
                SyncPage(events = listOf(event(3L), event(4L)), nextPts = 4L, hasMore = true),
                SyncPage(events = listOf(event(5L)), nextPts = 5L, hasMore = false),
            ),
        )
        val fetchedSince = mutableListOf<Long>()
        val acked = mutableListOf<Long>()
        val dispatched = mutableListOf<Long>()
        val cursorStore = FakeCursorStore(0L)
        val api = object : SyncApi {
            override suspend fun fetchSync(
                token: String,
                since: Long,
                limit: Int,
                conversationId: String?,
            ): Result<SyncPage> {
                fetchedSince.add(since)
                return Result.success(pages.removeFirst())
            }

            override suspend fun ackSync(token: String, pts: Long): Result<SyncAckResponse> {
                acked.add(pts)
                return Result.success(SyncAckResponse(pts))
            }
        }
        val coordinator = SyncCoordinator(
            api = api,
            cursorStore = cursorStore,
            listener = SyncEventListener { dispatched.add(it.pts) },
            pageSize = 2,
        )

        val outcome = coordinator.syncOnce("jwt").getOrThrow()

        assertEquals(listOf(0L, 2L, 4L), fetchedSince)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), dispatched)
        assertEquals(listOf(2L, 4L, 5L), acked)
        assertEquals(listOf(2L, 4L, 5L), cursorStore.writes)
        assertEquals(5L, cursorStore.value)
        assertEquals(
            SyncOutcome(pagesFetched = 3, eventsProcessed = 5, finalPts = 5L, hasMoreRemaining = false),
            outcome,
        )
    }

    @Test
    fun `stops at maxPages cap and reports hasMoreRemaining`() = runTest {
        var next = 0L
        val cursorStore = FakeCursorStore(0L)
        val api = object : SyncApi {
            override suspend fun fetchSync(
                token: String,
                since: Long,
                limit: Int,
                conversationId: String?,
            ): Result<SyncPage> {
                next++
                return Result.success(
                    SyncPage(events = listOf(event(next)), nextPts = next, hasMore = true),
                )
            }

            override suspend fun ackSync(token: String, pts: Long): Result<SyncAckResponse> =
                Result.success(SyncAckResponse(pts))
        }
        val coordinator = SyncCoordinator(api = api, cursorStore = cursorStore, maxPages = 5)

        val outcome = coordinator.syncOnce("jwt").getOrThrow()

        assertEquals(5, outcome.pagesFetched)
        assertEquals(5, outcome.eventsProcessed)
        assertEquals(5L, outcome.finalPts)
        assertTrue(outcome.hasMoreRemaining)
        assertEquals(5L, cursorStore.value)
    }

    @Test
    fun `stops cleanly when server returns hasMore without advancing cursor`() = runTest {
        val cursorStore = FakeCursorStore(10L)
        val api = object : SyncApi {
            override suspend fun fetchSync(
                token: String,
                since: Long,
                limit: Int,
                conversationId: String?,
            ): Result<SyncPage> = Result.success(
                SyncPage(events = emptyList(), nextPts = 10L, hasMore = true),
            )

            override suspend fun ackSync(token: String, pts: Long): Result<SyncAckResponse> =
                error("should not ack when cursor did not advance")
        }
        val coordinator = SyncCoordinator(api = api, cursorStore = cursorStore, maxPages = 50)

        val outcome = coordinator.syncOnce("jwt").getOrThrow()

        assertEquals(1, outcome.pagesFetched)
        assertEquals(0, outcome.eventsProcessed)
        assertEquals(10L, outcome.finalPts)
        assertTrue(outcome.hasMoreRemaining)
        assertTrue(cursorStore.writes.isEmpty())
    }

    @Test
    fun `fetch failure does not dispatch, ack, or advance cursor`() = runTest {
        val cursorStore = FakeCursorStore(7L)
        var ackCalled = false
        var listenerCalled = false
        val api = object : SyncApi {
            override suspend fun fetchSync(
                token: String,
                since: Long,
                limit: Int,
                conversationId: String?,
            ): Result<SyncPage> = Result.failure(IllegalStateException("network down"))

            override suspend fun ackSync(token: String, pts: Long): Result<SyncAckResponse> {
                ackCalled = true
                return Result.success(SyncAckResponse(pts))
            }
        }
        val coordinator = SyncCoordinator(
            api = api,
            cursorStore = cursorStore,
            listener = SyncEventListener { listenerCalled = true },
        )

        val result = coordinator.syncOnce("jwt")

        assertTrue(result.isFailure)
        assertFalse(listenerCalled)
        assertFalse(ackCalled)
        assertTrue(cursorStore.writes.isEmpty())
        assertEquals(7L, cursorStore.value)
    }

    @Test
    fun `ack failure does not advance local cursor`() = runTest {
        val cursorStore = FakeCursorStore(7L)
        val dispatched = mutableListOf<Long>()
        val api = object : SyncApi {
            override suspend fun fetchSync(
                token: String,
                since: Long,
                limit: Int,
                conversationId: String?,
            ): Result<SyncPage> = Result.success(
                SyncPage(events = listOf(event(8L), event(9L)), nextPts = 9L, hasMore = false),
            )

            override suspend fun ackSync(token: String, pts: Long): Result<SyncAckResponse> =
                Result.failure(IllegalStateException("ack timeout"))
        }
        val coordinator = SyncCoordinator(
            api = api,
            cursorStore = cursorStore,
            listener = SyncEventListener { dispatched.add(it.pts) },
        )

        val result = coordinator.syncOnce("jwt")

        assertTrue(result.isFailure)
        assertEquals(listOf(8L, 9L), dispatched)
        assertTrue(cursorStore.writes.isEmpty())
        assertEquals(7L, cursorStore.value)
    }

    @Test
    fun `listener failure prevents ack and cursor advance`() = runTest {
        val cursorStore = FakeCursorStore(3L)
        var ackCalled = false
        val api = object : SyncApi {
            override suspend fun fetchSync(
                token: String,
                since: Long,
                limit: Int,
                conversationId: String?,
            ): Result<SyncPage> = Result.success(
                SyncPage(events = listOf(event(4L)), nextPts = 4L, hasMore = false),
            )

            override suspend fun ackSync(token: String, pts: Long): Result<SyncAckResponse> {
                ackCalled = true
                return Result.success(SyncAckResponse(pts))
            }
        }
        val coordinator = SyncCoordinator(
            api = api,
            cursorStore = cursorStore,
            listener = SyncEventListener { throw IllegalStateException("listener boom") },
        )

        val result = coordinator.syncOnce("jwt")

        assertTrue(result.isFailure)
        assertFalse(ackCalled)
        assertTrue(cursorStore.writes.isEmpty())
        assertEquals(3L, cursorStore.value)
    }

    @Test
    fun `empty up-to-date page does not send redundant ack`() = runTest {
        val cursorStore = FakeCursorStore(20L)
        var ackCalled = false
        val api = object : SyncApi {
            override suspend fun fetchSync(
                token: String,
                since: Long,
                limit: Int,
                conversationId: String?,
            ): Result<SyncPage> = Result.success(
                SyncPage(events = emptyList(), nextPts = 20L, hasMore = false),
            )

            override suspend fun ackSync(token: String, pts: Long): Result<SyncAckResponse> {
                ackCalled = true
                return Result.success(SyncAckResponse(pts))
            }
        }
        val coordinator = SyncCoordinator(api = api, cursorStore = cursorStore)

        val outcome = coordinator.syncOnce("jwt").getOrThrow()

        assertFalse(ackCalled)
        assertTrue(cursorStore.writes.isEmpty())
        assertEquals(
            SyncOutcome(pagesFetched = 1, eventsProcessed = 0, finalPts = 20L, hasMoreRemaining = false),
            outcome,
        )
    }

    @Test(expected = CancellationException::class)
    fun `rethrows CancellationException from listener`() = runTest {
        val cursorStore = FakeCursorStore(0L)
        val api = object : SyncApi {
            override suspend fun fetchSync(
                token: String,
                since: Long,
                limit: Int,
                conversationId: String?,
            ): Result<SyncPage> = Result.success(
                SyncPage(events = listOf(event(1L)), nextPts = 1L, hasMore = false),
            )

            override suspend fun ackSync(token: String, pts: Long): Result<SyncAckResponse> =
                Result.success(SyncAckResponse(pts))
        }
        val coordinator = SyncCoordinator(
            api = api,
            cursorStore = cursorStore,
            listener = SyncEventListener { throw CancellationException("cancelled") },
        )

        coordinator.syncOnce("jwt")
    }

    @Test
    fun `server pts hint is monotonic read-only and never replaces consumed cursor`() = runTest {
        val cursorStore = FakeCursorStore(5L)
        val requestedSince = mutableListOf<Long>()
        val api = object : SyncApi {
            override suspend fun fetchSync(
                token: String,
                since: Long,
                limit: Int,
                conversationId: String?,
            ): Result<SyncPage> {
                requestedSince.add(since)
                return Result.success(
                    SyncPage(events = listOf(event(6L)), nextPts = 6L, hasMore = false),
                )
            }

            override suspend fun ackSync(token: String, pts: Long): Result<SyncAckResponse> =
                Result.success(SyncAckResponse(pts))
        }
        val coordinator = SyncCoordinator(api = api, cursorStore = cursorStore)

        assertEquals(null, coordinator.latestKnownServerPts())
        coordinator.recordServerPtsHint(-3L)
        assertEquals(null, coordinator.latestKnownServerPts())
        coordinator.recordServerPtsHint(100L)
        coordinator.recordServerPtsHint(80L)
        assertEquals(100L, coordinator.latestKnownServerPts())
        assertEquals(5L, cursorStore.value)

        val outcome = coordinator.syncOnce("jwt").getOrThrow()

        assertEquals(listOf(5L), requestedSince)
        assertEquals(6L, outcome.finalPts)
        assertEquals(6L, cursorStore.value)
        assertEquals(100L, coordinator.latestKnownServerPts())
    }
}
