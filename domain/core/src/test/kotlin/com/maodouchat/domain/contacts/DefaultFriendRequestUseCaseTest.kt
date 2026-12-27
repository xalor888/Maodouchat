package com.maodouchat.domain.contacts

import com.maodouchat.core.model.FriendRequestDto
import com.maodouchat.core.model.UserDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean

class DefaultFriendRequestUseCaseTest {

    private fun mockDto(
        id: String,
        fromId: String,
        toId: String,
        status: String = "PENDING",
        createdAt: Long = 1000L
    ): FriendRequestDto = FriendRequestDto(
        id = id,
        fromUser = UserDto(id = fromId, name = "User $fromId"),
        toUser = UserDto(id = toId, name = "User $toId"),
        message = "Hi",
        status = status,
        createdAt = createdAt,
        updatedAt = createdAt
    )

    @Test
    fun sendFriendRequest_failsOnSelfOrBlank() = runBlocking {
        val useCase = DefaultFriendRequestUseCase(
            sessionProvider = { "alice" to "token-alice" },
            getIncomingRequestsApi = { _ -> error("unexpected getIncomingRequestsApi call") },
            getOutgoingRequestsApi = { _ -> error("unexpected getOutgoingRequestsApi call") },
            sendFriendRequestApi = { _, _, _ -> error("unexpected sendFriendRequestApi call") },
            acceptFriendRequestApi = { _, _ -> error("unexpected acceptFriendRequestApi call") },
            rejectFriendRequestApi = { _, _ -> error("unexpected rejectFriendRequestApi call") },
            cancelFriendRequestApi = { _, _ -> error("unexpected cancelFriendRequestApi call") },
            sessionGate = { true })
        val selfResult = useCase.sendFriendRequest("alice")
        assertTrue(selfResult.isFailure)

        val blankResult = useCase.sendFriendRequest("   ")
        assertTrue(blankResult.isFailure)
    }

    @Test
    fun sendFriendRequest_duplicateSubmissionBlocked() = runBlocking {
        val barrier = CompletableDeferred<Unit>()
        val useCase = DefaultFriendRequestUseCase(
            sessionProvider = { "alice" to "token-alice" },
            sendFriendRequestApi = { _, target, _ ->
                barrier.await()
                Result.success(mockDto("req-1", "alice", target))
            },
            getIncomingRequestsApi = { _ -> error("unexpected getIncomingRequestsApi call") },
            getOutgoingRequestsApi = { _ -> error("unexpected getOutgoingRequestsApi call") },
            acceptFriendRequestApi = { _, _ -> error("unexpected acceptFriendRequestApi call") },
            rejectFriendRequestApi = { _, _ -> error("unexpected rejectFriendRequestApi call") },
            cancelFriendRequestApi = { _, _ -> error("unexpected cancelFriendRequestApi call") },
            sessionGate = { true })

        // 第一个请求正在进行中
        val firstJob = async { useCase.sendFriendRequest("bob") }
        yield() // 让出事件循环，firstJob 得以开跑并记录 inFlightSends（单线程下确定性，不靠墙钟）

        // 第二个并发请求对同一个目标
        val secondResult = useCase.sendFriendRequest("bob")
        assertTrue(secondResult.isFailure)
        assertTrue(secondResult.exceptionOrNull()?.message?.contains("already in progress") == true)

        // 释放 barrier
        barrier.complete(Unit)
        val firstResult = firstJob.await()
        assertTrue(firstResult.isSuccess)
    }

    @Test
    fun loadRequests_deduplicatesAndOrdersOutOfOrderArrival() = runBlocking {
        val useCase = DefaultFriendRequestUseCase(
            sessionProvider = { "alice" to "token-alice" },
            getIncomingRequestsApi = {
                // 模拟乱序和重复到达的数据
                Result.success(
                    listOf(
                        mockDto("req-1", "bob", "alice", createdAt = 100L),
                        mockDto("req-2", "charlie", "alice", createdAt = 500L),
                        mockDto("req-1", "bob", "alice", createdAt = 100L), // 重复
                        mockDto("req-3", "david", "alice", createdAt = 300L)
                    )
                )
            },
            getOutgoingRequestsApi = { Result.success(emptyList()) },
            sendFriendRequestApi = { _, _, _ -> error("unexpected sendFriendRequestApi call") },
            acceptFriendRequestApi = { _, _ -> error("unexpected acceptFriendRequestApi call") },
            rejectFriendRequestApi = { _, _ -> error("unexpected rejectFriendRequestApi call") },
            cancelFriendRequestApi = { _, _ -> error("unexpected cancelFriendRequestApi call") },
            sessionGate = { true })

        val result = useCase.loadRequests()
        assertTrue(result.isSuccess)
        val snapshot = result.getOrNull()!!
        assertEquals(3, snapshot.incoming.size)
        // 验证因果时序已按 createdAt 倒序校正 (req-2(500), req-3(300), req-1(100))
        assertEquals("req-2", snapshot.incoming[0].id)
        assertEquals("req-3", snapshot.incoming[1].id)
        assertEquals("req-1", snapshot.incoming[2].id)
    }

    @Test
    fun acceptVsCancel_raceConditionBlockedDuringInFlight() = runBlocking {
        val barrier = CompletableDeferred<Unit>()
        val useCase = DefaultFriendRequestUseCase(
            sessionProvider = { "alice" to "token-alice" },
            acceptFriendRequestApi = { _, _ ->
                barrier.await()
                Result.success(mockDto("req-123", "bob", "alice", status = "ACCEPTED"))
            },
            getIncomingRequestsApi = { _ -> error("unexpected getIncomingRequestsApi call") },
            getOutgoingRequestsApi = { _ -> error("unexpected getOutgoingRequestsApi call") },
            sendFriendRequestApi = { _, _, _ -> error("unexpected sendFriendRequestApi call") },
            rejectFriendRequestApi = { _, _ -> error("unexpected rejectFriendRequestApi call") },
            cancelFriendRequestApi = { _, _ -> error("unexpected cancelFriendRequestApi call") },
            sessionGate = { true })

        val acceptJob = async { useCase.acceptFriendRequest("req-123") }
        yield() // 让出事件循环，accept 进入 in-flight（同上）

        // 在 accept 未完成时尝试 cancel 撤回
        val cancelResult = useCase.cancelFriendRequest("req-123")
        assertTrue("Competing cancel should be rejected", cancelResult.isFailure)
        assertTrue(cancelResult.exceptionOrNull()?.message?.contains("already in flight") == true)

        barrier.complete(Unit)
        val acceptResult = acceptJob.await()
        assertTrue(acceptResult.isSuccess)
    }

    @Test
    fun acceptVsCancel_settledRequestBlocksCounterAction() = runBlocking {
        val useCase = DefaultFriendRequestUseCase(
            sessionProvider = { "alice" to "token-alice" },
            acceptFriendRequestApi = { _, _ -> Result.success(mockDto("req-123", "bob", "alice", status = "ACCEPTED")) },
            cancelFriendRequestApi = { _, _ -> Result.success(mockDto("req-123", "bob", "alice", status = "CANCELLED")) },
            rejectFriendRequestApi = { _, _ -> Result.success(mockDto("req-123", "bob", "alice", status = "REJECTED")) },
            getIncomingRequestsApi = { _ -> error("unexpected getIncomingRequestsApi call") },
            getOutgoingRequestsApi = { _ -> error("unexpected getOutgoingRequestsApi call") },
            sendFriendRequestApi = { _, _, _ -> error("unexpected sendFriendRequestApi call") },
            sessionGate = { true })

        val acceptResult = useCase.acceptFriendRequest("req-123")
        assertTrue(acceptResult.isSuccess)

        // 已经接受完成后，尝试撤回
        val cancelResult = useCase.cancelFriendRequest("req-123")
        assertTrue(cancelResult.isFailure)
        assertTrue(cancelResult.exceptionOrNull()?.message?.contains("already been settled") == true)

        // 已经接受完成后，再次尝试拒绝
        val rejectResult = useCase.rejectFriendRequest("req-123")
        assertTrue(rejectResult.isFailure)
        assertTrue(rejectResult.exceptionOrNull()?.message?.contains("already been settled") == true)
    }

    @Test
    fun accountSwitched_abortsFriendRequestOperations() = runBlocking {
        var currentSession = "alice" to "token-alice"
        val friendAcceptedCalled = AtomicBoolean(false)

        val useCase = DefaultFriendRequestUseCase(
            sessionProvider = { currentSession },
            sendFriendRequestApi = { _, _, _ ->
                // 在网络请求返回期间切号为 eve
                currentSession = "eve" to "token-eve"
                Result.success(mockDto("req-x", "alice", "bob"))
            },
            onFriendAccepted = { _, _ ->
                friendAcceptedCalled.set(true)
            },
            getIncomingRequestsApi = { _ -> error("unexpected getIncomingRequestsApi call") },
            getOutgoingRequestsApi = { _ -> error("unexpected getOutgoingRequestsApi call") },
            acceptFriendRequestApi = { _, _ -> error("unexpected acceptFriendRequestApi call") },
            rejectFriendRequestApi = { _, _ -> error("unexpected rejectFriendRequestApi call") },
            cancelFriendRequestApi = { _, _ -> error("unexpected cancelFriendRequestApi call") },
            sessionGate = { expected ->
                currentSession.first == expected && !currentSession.second.isNullOrBlank()
            })

        val sendResult = useCase.sendFriendRequest("bob")
        assertTrue("Switched account must abort result", sendResult.isFailure)
        assertFalse(friendAcceptedCalled.get())
    }

    @Test
    fun rejectFriendRequest_successMarksSettled() = runBlocking {
        val useCase = DefaultFriendRequestUseCase(
            sessionProvider = { "alice" to "token-alice" },
            rejectFriendRequestApi = { _, _ -> Result.success(mockDto("req-7", "bob", "alice", status = "REJECTED")) },
            getIncomingRequestsApi = { _ -> error("unexpected getIncomingRequestsApi call") },
            getOutgoingRequestsApi = { _ -> error("unexpected getOutgoingRequestsApi call") },
            sendFriendRequestApi = { _, _, _ -> error("unexpected sendFriendRequestApi call") },
            acceptFriendRequestApi = { _, _ -> error("unexpected acceptFriendRequestApi call") },
            cancelFriendRequestApi = { _, _ -> error("unexpected cancelFriendRequestApi call") },
            sessionGate = { true })

        val rejectResult = useCase.rejectFriendRequest("req-7")
        assertTrue(rejectResult.isSuccess)

        val acceptResult = useCase.acceptFriendRequest("req-7")
        assertTrue(acceptResult.isFailure)
        assertTrue(acceptResult.exceptionOrNull()?.message?.contains("already been settled") == true)
    }

    @Test
    fun cancelFriendRequest_successMarksSettled() = runBlocking {
        val useCase = DefaultFriendRequestUseCase(
            sessionProvider = { "alice" to "token-alice" },
            cancelFriendRequestApi = { _, _ -> Result.success(mockDto("req-8", "alice", "bob", status = "CANCELLED")) },
            getIncomingRequestsApi = { _ -> error("unexpected getIncomingRequestsApi call") },
            getOutgoingRequestsApi = { _ -> error("unexpected getOutgoingRequestsApi call") },
            sendFriendRequestApi = { _, _, _ -> error("unexpected sendFriendRequestApi call") },
            acceptFriendRequestApi = { _, _ -> error("unexpected acceptFriendRequestApi call") },
            rejectFriendRequestApi = { _, _ -> error("unexpected rejectFriendRequestApi call") },
            sessionGate = { true })

        val cancelResult = useCase.cancelFriendRequest("req-8")
        assertTrue(cancelResult.isSuccess)

        val rejectResult = useCase.rejectFriendRequest("req-8")
        assertTrue(rejectResult.isFailure)
        assertTrue(rejectResult.exceptionOrNull()?.message?.contains("already been settled") == true)
    }

    @Test
    fun loadRequests_partialFailureStillSucceeds() = runBlocking {
        val useCase = DefaultFriendRequestUseCase(
            sessionProvider = { "alice" to "token-alice" },
            getIncomingRequestsApi = { Result.failure(RuntimeException("offline")) },
            getOutgoingRequestsApi = {
                Result.success(listOf(mockDto("req-out", "alice", "bob", createdAt = 200L)))
            },
            sendFriendRequestApi = { _, _, _ -> error("unexpected sendFriendRequestApi call") },
            acceptFriendRequestApi = { _, _ -> error("unexpected acceptFriendRequestApi call") },
            rejectFriendRequestApi = { _, _ -> error("unexpected rejectFriendRequestApi call") },
            cancelFriendRequestApi = { _, _ -> error("unexpected cancelFriendRequestApi call") },
            sessionGate = { true })

        val result = useCase.loadRequests()
        assertTrue(result.isSuccess)
        val snapshot = result.getOrNull()!!
        assertTrue(snapshot.incoming.isEmpty())
        assertEquals(1, snapshot.outgoing.size)
        assertEquals("req-out", snapshot.outgoing[0].id)
        assertTrue(snapshot.outgoing[0].outgoing)
    }

    @Test
    fun sendFriendRequest_successReturnsOutgoingItem() = runBlocking {
        val useCase = DefaultFriendRequestUseCase(
            sessionProvider = { "alice" to "token-alice" },
            sendFriendRequestApi = { _, target, _ ->
                assertEquals("bob", target)
                Result.success(mockDto("req-9", "alice", "bob"))
            },
            getIncomingRequestsApi = { _ -> error("unexpected getIncomingRequestsApi call") },
            getOutgoingRequestsApi = { _ -> error("unexpected getOutgoingRequestsApi call") },
            acceptFriendRequestApi = { _, _ -> error("unexpected acceptFriendRequestApi call") },
            rejectFriendRequestApi = { _, _ -> error("unexpected rejectFriendRequestApi call") },
            cancelFriendRequestApi = { _, _ -> error("unexpected cancelFriendRequestApi call") },
            sessionGate = { true })

        val result = useCase.sendFriendRequest("bob", "hey")
        assertTrue(result.isSuccess)
        val item = result.getOrNull()!!
        assertEquals("req-9", item.id)
        assertEquals("bob", item.user.id)
        assertEquals("Hi", item.message)
        assertTrue(item.outgoing)
    }

    @Test
    fun batchAcceptFriendRequests_deduplicatesIds() = runBlocking {
        var apiCalls = 0
        val useCase = DefaultFriendRequestUseCase(
            sessionProvider = { "alice" to "token-alice" },
            acceptFriendRequestApi = { _, id ->
                apiCalls++
                Result.success(mockDto(id, "bob", "alice", status = "ACCEPTED"))
            },
            getIncomingRequestsApi = { _ -> error("unexpected getIncomingRequestsApi call") },
            getOutgoingRequestsApi = { _ -> error("unexpected getOutgoingRequestsApi call") },
            sendFriendRequestApi = { _, _, _ -> error("unexpected sendFriendRequestApi call") },
            rejectFriendRequestApi = { _, _ -> error("unexpected rejectFriendRequestApi call") },
            cancelFriendRequestApi = { _, _ -> error("unexpected cancelFriendRequestApi call") },
            sessionGate = { true })

        val results = useCase.batchAcceptFriendRequests(listOf("req-a", "req-a", "req-b"))
        assertEquals(2, results.size)
        assertEquals(2, apiCalls)
        assertTrue(results["req-a"]?.isSuccess == true)
        assertTrue(results["req-b"]?.isSuccess == true)
    }

    @Test
    fun purgeStartedDuringAccept_doesNotDeliverAcceptedFriend() = runBlocking {
        var purgeInProgress = false
        val friendAcceptedCalled = AtomicBoolean(false)
        val useCase = DefaultFriendRequestUseCase(
            sessionProvider = { "alice" to "token-alice" },
            getIncomingRequestsApi = { _ -> error("unexpected getIncomingRequestsApi call") },
            getOutgoingRequestsApi = { _ -> error("unexpected getOutgoingRequestsApi call") },
            sendFriendRequestApi = { _, _, _ -> error("unexpected sendFriendRequestApi call") },
            acceptFriendRequestApi = { _, _ ->
                purgeInProgress = true
                Result.success(mockDto("req-purge", "bob", "alice", status = "ACCEPTED"))
            },
            rejectFriendRequestApi = { _, _ -> error("unexpected rejectFriendRequestApi call") },
            cancelFriendRequestApi = { _, _ -> error("unexpected cancelFriendRequestApi call") },
            onFriendAccepted = { _, _ -> friendAcceptedCalled.set(true) },
            sessionGate = { expected ->
                !purgeInProgress && expected == "alice"
            })

        val result = useCase.acceptFriendRequest("req-purge")
        assertTrue("清库期间接受结果不得写回", result.isFailure)
        assertFalse("清库期间不得插入好友到用户表/好友缓存", friendAcceptedCalled.get())
    }

    @Test
    fun rejectAndCancel_abortOnAccountSwitchWithoutSettling() = runBlocking {
        var currentSession = "alice" to "token-alice"
        val useCase = DefaultFriendRequestUseCase(
            sessionProvider = { currentSession },
            getIncomingRequestsApi = { _ -> error("unexpected getIncomingRequestsApi call") },
            getOutgoingRequestsApi = { _ -> error("unexpected getOutgoingRequestsApi call") },
            sendFriendRequestApi = { _, _, _ -> error("unexpected sendFriendRequestApi call") },
            acceptFriendRequestApi = { _, _ -> error("unexpected acceptFriendRequestApi call") },
            rejectFriendRequestApi = { _, _ ->
                currentSession = "eve" to "token-eve"
                Result.success(mockDto("req-r", "bob", "alice", status = "REJECTED"))
            },
            cancelFriendRequestApi = { _, _ ->
                currentSession = "eve" to "token-eve"
                Result.success(mockDto("req-c", "alice", "bob", status = "CANCELLED"))
            },
            sessionGate = { expected -> currentSession.first == expected },
        )

        val rejectResult = useCase.rejectFriendRequest("req-r")
        assertTrue(rejectResult.isFailure)
        assertEquals("Account switched during reject request", rejectResult.exceptionOrNull()?.message)

        currentSession = "alice" to "token-alice"
        val cancelResult = useCase.cancelFriendRequest("req-c")
        assertTrue(cancelResult.isFailure)
        assertEquals("Account switched during cancel request", cancelResult.exceptionOrNull()?.message)
    }

    @Test
    fun acceptFriendRequest_propagatesCancellationAndReleasesLock() = runBlocking {
        var attempts = 0
        val useCase = DefaultFriendRequestUseCase(
            sessionProvider = { "alice" to "token-alice" },
            getIncomingRequestsApi = { _ -> error("unexpected getIncomingRequestsApi call") },
            getOutgoingRequestsApi = { _ -> error("unexpected getOutgoingRequestsApi call") },
            sendFriendRequestApi = { _, _, _ -> error("unexpected sendFriendRequestApi call") },
            acceptFriendRequestApi = { _, id ->
                attempts++
                if (attempts == 1) throw CancellationException("cancelled")
                Result.success(mockDto(id, "bob", "alice", status = "ACCEPTED"))
            },
            rejectFriendRequestApi = { _, _ -> error("unexpected rejectFriendRequestApi call") },
            cancelFriendRequestApi = { _, _ -> error("unexpected cancelFriendRequestApi call") },
            sessionGate = { true },
        )

        var thrown: Throwable? = null
        try {
            useCase.acceptFriendRequest("req-cancel")
        } catch (error: CancellationException) {
            thrown = error
        }
        assertEquals("cancelled", thrown?.message)
        assertTrue(useCase.acceptFriendRequest("req-cancel").isSuccess)
        assertEquals(2, attempts)
    }

    @Test
    fun loadRequests_abortsOnAccountSwitchMidFlight() = runBlocking {
        var currentSession = "alice" to "token-alice"
        val useCase = DefaultFriendRequestUseCase(
            sessionProvider = { currentSession },
            getIncomingRequestsApi = {
                Result.success(listOf(mockDto("req-in", "bob", "alice")))
            },
            getOutgoingRequestsApi = {
                currentSession = "eve" to "token-eve"
                Result.success(listOf(mockDto("req-out", "alice", "charlie")))
            },
            sendFriendRequestApi = { _, _, _ -> error("unexpected sendFriendRequestApi call") },
            acceptFriendRequestApi = { _, _ -> error("unexpected acceptFriendRequestApi call") },
            rejectFriendRequestApi = { _, _ -> error("unexpected rejectFriendRequestApi call") },
            cancelFriendRequestApi = { _, _ -> error("unexpected cancelFriendRequestApi call") },
            sessionGate = { expected -> currentSession.first == expected },
        )

        val result = useCase.loadRequests()
        assertTrue(result.isFailure)
        assertEquals("Account switched during requests load", result.exceptionOrNull()?.message)
    }
}
