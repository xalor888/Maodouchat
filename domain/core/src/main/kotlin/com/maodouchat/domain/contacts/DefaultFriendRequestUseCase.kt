package com.maodouchat.domain.contacts

import com.maodouchat.core.model.FriendRequestDto
import com.maodouchat.core.model.User
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException

/**
 * 好友申请用例实现。
 *
 * 核心防御特性：
 * 1. 账号隔离：门禁校验防串号与会话泄露。
 * 2. 并发防重：同一目标用户的好友申请不允许并发重入。
 * 3. 接受/撤回竞态拦截：同一申请 ID 在接受或撤回期间锁定，终态记录拦截反向操作。
 * 4. 乱序到达校正：统一去重并按创建时间倒序排定单向因果顺序。
 */
class DefaultFriendRequestUseCase(
    private val sessionProvider: () -> Pair<String?, String?>,
    private val sessionGate: ContactsSessionGate,
    private val getIncomingRequestsApi: suspend (token: String) -> Result<List<FriendRequestDto>>,
    private val getOutgoingRequestsApi: suspend (token: String) -> Result<List<FriendRequestDto>>,
    private val sendFriendRequestApi: suspend (token: String, targetUserId: String, note: String) -> Result<FriendRequestDto>,
    private val acceptFriendRequestApi: suspend (token: String, requestId: String) -> Result<FriendRequestDto>,
    private val rejectFriendRequestApi: suspend (token: String, requestId: String) -> Result<FriendRequestDto>,
    private val cancelFriendRequestApi: suspend (token: String, requestId: String) -> Result<FriendRequestDto>,
    private val onFriendAccepted: suspend (ownerUserId: String, friend: User) -> Unit = { _, _ -> }
) : FriendRequestUseCase {

    private val inFlightSends = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val inFlightMutations = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val settledRequests = ConcurrentHashMap<String, String>()
    private val cachedRequests = ConcurrentHashMap<String, FriendRequestItem>()

    override suspend fun loadRequests(): Result<FriendRequestsSnapshot> {
        val (ownerUserId, token) = activeSession() ?: return sessionExpiredFailure()

        if (!sessionGate.sessionMayContinue(ownerUserId)) {
            return Result.failure(IllegalStateException("Session validation failed"))
        }

        return try {
            val incomingResult = getIncomingRequestsApi(token)
            val outgoingResult = getOutgoingRequestsApi(token)

            // 两个 API 都可能挂起；写缓存前复检实时会话（含登出清库）。
            if (!sessionGate.sessionMayContinue(ownerUserId)) {
                return Result.failure(IllegalStateException("Account switched during requests load"))
            }

            if (incomingResult.isFailure && outgoingResult.isFailure) {
                return Result.failure(incomingResult.exceptionOrNull() ?: outgoingResult.exceptionOrNull() ?: RuntimeException("Failed to load friend requests"))
            }

            val incomingItems = (incomingResult.getOrNull() ?: emptyList())
                .map { it.toFriendRequestItem(outgoing = false) }
                .distinctBy { it.id }
                .sortedByDescending { it.createdAt }

            val outgoingItems = (outgoingResult.getOrNull() ?: emptyList())
                .map { it.toFriendRequestItem(outgoing = true) }
                .distinctBy { it.id }
                .sortedByDescending { it.createdAt }

            incomingItems.forEach { cachedRequests[it.id] = it }
            outgoingItems.forEach { cachedRequests[it.id] = it }

            Result.success(FriendRequestsSnapshot(incoming = incomingItems, outgoing = outgoingItems))
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    override suspend fun sendFriendRequest(targetUserId: String, note: String): Result<FriendRequestItem> {
        val target = targetUserId.trim()
        if (target.isBlank()) {
            return Result.failure(IllegalArgumentException("Target user ID cannot be blank"))
        }

        val (ownerUserId, token) = activeSession() ?: return sessionExpiredFailure()

        if (target == ownerUserId) {
            return Result.failure(IllegalArgumentException("Cannot send friend request to yourself"))
        }

        if (!inFlightSends.add(target)) {
            return Result.failure(IllegalStateException("A friend request to this user is already in progress"))
        }

        return try {
            if (!sessionGate.sessionMayContinue(ownerUserId)) {
                return Result.failure(IllegalStateException("Session validation failed"))
            }

            val apiResult = sendFriendRequestApi(token, target, note.trim())

            if (!sessionGate.sessionMayContinue(ownerUserId)) {
                return Result.failure(IllegalStateException("Account switched during send request"))
            }

            apiResult.fold(
                onSuccess = { dto ->
                    val item = dto.toFriendRequestItem(outgoing = true)
                    cachedRequests[item.id] = item
                    Result.success(item)
                },
                onFailure = { error ->
                    Result.failure(error)
                }
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            inFlightSends.remove(target)
        }
    }

    override suspend fun acceptFriendRequest(requestId: String): Result<FriendRequestItem?> =
        executeRequestMutation(
            requestId = requestId,
            actionName = "accept",
            apiCall = acceptFriendRequestApi,
        ) { ownerUserId, id, dto ->
            settledRequests[id] = "ACCEPTED"
            val item = cachedRequests[id] ?: dto.toFriendRequestItem(outgoing = false)
            onFriendAccepted(ownerUserId, item.user)
            item
        }

    override suspend fun rejectFriendRequest(requestId: String): Result<Unit> =
        executeRequestMutation(
            requestId = requestId,
            actionName = "reject",
            apiCall = rejectFriendRequestApi,
        ) { _, id, _ ->
            settledRequests[id] = "REJECTED"
        }

    override suspend fun cancelFriendRequest(requestId: String): Result<Unit> =
        executeRequestMutation(
            requestId = requestId,
            actionName = "cancel",
            apiCall = cancelFriendRequestApi,
        ) { _, id, _ ->
            settledRequests[id] = "CANCELLED"
        }

    private fun activeSession(): Pair<String, String>? {
        val (ownerUserId, token) = sessionProvider()
        if (ownerUserId.isNullOrBlank() || token.isNullOrBlank()) return null
        return ownerUserId to token
    }

    private fun <T> sessionExpiredFailure(): Result<T> =
        Result.failure(IllegalStateException("Session expired or user not logged in"))

    private suspend fun <T> executeRequestMutation(
        requestId: String,
        actionName: String,
        apiCall: suspend (token: String, requestId: String) -> Result<FriendRequestDto>,
        onSuccess: suspend (ownerUserId: String, id: String, dto: FriendRequestDto) -> T,
    ): Result<T> {
        val id = requestId.trim()
        if (id.isBlank()) {
            return Result.failure(IllegalArgumentException("Request ID cannot be blank"))
        }

        val settled = settledRequests[id]
        if (settled != null) {
            return Result.failure(IllegalStateException("Request $id has already been settled as $settled"))
        }

        if (!inFlightMutations.add(id)) {
            return Result.failure(IllegalStateException("Operation already in flight for request $id"))
        }

        return try {
            val (ownerUserId, token) = activeSession() ?: return sessionExpiredFailure()

            if (!sessionGate.sessionMayContinue(ownerUserId)) {
                return Result.failure(IllegalStateException("Session validation failed"))
            }

            val apiResult = apiCall(token, id)

            // API 返回后、写用户表/好友缓存前复检实时会话（含登出清库）。
            if (!sessionGate.sessionMayContinue(ownerUserId)) {
                return Result.failure(IllegalStateException("Account switched during $actionName request"))
            }

            apiResult.fold(
                onSuccess = { dto -> Result.success(onSuccess(ownerUserId, id, dto)) },
                onFailure = { error ->
                    Result.failure(error)
                }
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            inFlightMutations.remove(id)
        }
    }

    private fun FriendRequestDto.toFriendRequestItem(outgoing: Boolean): FriendRequestItem {
        val peer = if (outgoing) toUser else fromUser
        return FriendRequestItem(
            id = id,
            user = User(
                id = peer.id,
                name = peer.name,
                avatar = peer.avatar,
                email = peer.email,
                isOnline = peer.isOnline,
                status = peer.status,
                lastSeen = peer.lastSeen,
            ),
            message = message,
            createdAt = createdAt,
            outgoing = outgoing,
        )
    }

    override suspend fun batchAcceptFriendRequests(requestIds: List<String>): Map<String, Result<FriendRequestItem?>> {
        val results = mutableMapOf<String, Result<FriendRequestItem?>>()
        for (id in requestIds.distinct()) {
            results[id] = acceptFriendRequest(id)
        }
        return results
    }

    override suspend fun batchRejectFriendRequests(requestIds: List<String>): Map<String, Result<Unit>> {
        val results = mutableMapOf<String, Result<Unit>>()
        for (id in requestIds.distinct()) {
            results[id] = rejectFriendRequest(id)
        }
        return results
    }
}
