package com.maodouchat.domain.contacts

import kotlinx.coroutines.CancellationException

/**
 * 默认联系人变更用例实现。
 *
 * 封装：
 * 1. 本地备注修改
 * 2. 好友删除（远端同步与本地好友缓存剔除）
 * 3. 拉黑与解封（拦截拉黑自己、远端同步与好友关系解绑）
 * 4. 严格会话状态与账号隔离校验
 */
class DefaultContactMutationUseCase(
    private val sessionProvider: () -> Pair<String?, String?>,
    private val sessionGate: ContactsSessionGate,
    private val setNicknameLocal: suspend (userId: String, nickname: String) -> Unit,
    private val removeFriendApi: suspend (token: String, friendUserId: String) -> Result<Unit>,
    private val blockUserApi: suspend (token: String, targetUserId: String) -> Result<Unit>,
    private val unblockUserApi: suspend (token: String, targetUserId: String) -> Result<Unit>,
    private val onFriendRemoved: suspend (ownerUserId: String, friendUserId: String) -> Unit = { _, _ -> },
    private val onUserBlocked: suspend (ownerUserId: String, targetUserId: String) -> Unit = { _, _ -> }
) : ContactMutationUseCase {

    override suspend fun setNickname(userId: String, nickname: String): Result<Unit> {
        val targetId = userId.trim()
        if (targetId.isBlank()) {
            return Result.failure(IllegalArgumentException("User ID cannot be blank"))
        }

        val (ownerUserId, _) = sessionProvider()
        if (ownerUserId.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Session expired or user not logged in"))
        }

        return try {
            val cleanNickname = nickname.trim()
            setNicknameLocal(targetId, cleanNickname)
            Result.success(Unit)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    override suspend fun removeFriend(userId: String): Result<Unit> =
        executeRemoteMutation(
            userId = userId,
            blankMessage = "User ID cannot be blank",
            actionName = "remove friend",
            apiCall = removeFriendApi,
            onSuccess = onFriendRemoved,
        )

    override suspend fun blockUser(userId: String): Result<Unit> =
        executeRemoteMutation(
            userId = userId,
            blankMessage = "Target user ID cannot be blank",
            actionName = "block user",
            selfTargetMessage = "Cannot block yourself",
            apiCall = blockUserApi,
            onSuccess = onUserBlocked,
        )

    override suspend fun unblockUser(userId: String): Result<Unit> =
        executeRemoteMutation(
            userId = userId,
            blankMessage = "Target user ID cannot be blank",
            actionName = "unblock user",
            apiCall = unblockUserApi,
        )

    private suspend fun executeRemoteMutation(
        userId: String,
        blankMessage: String,
        actionName: String,
        selfTargetMessage: String? = null,
        apiCall: suspend (token: String, targetUserId: String) -> Result<Unit>,
        onSuccess: suspend (ownerUserId: String, targetUserId: String) -> Unit = { _, _ -> },
    ): Result<Unit> {
        val targetId = userId.trim()
        if (targetId.isBlank()) {
            return Result.failure(IllegalArgumentException(blankMessage))
        }

        val (ownerUserId, token) = sessionProvider()
        if (ownerUserId.isNullOrBlank() || token.isNullOrBlank()) {
            return Result.failure(IllegalStateException("Session expired or user not logged in"))
        }

        if (selfTargetMessage != null && targetId == ownerUserId) {
            return Result.failure(IllegalArgumentException(selfTargetMessage))
        }

        if (!sessionGate.sessionMayContinue(ownerUserId)) {
            return Result.failure(IllegalStateException("Session validation failed"))
        }

        return try {
            val apiResult = apiCall(token, targetId)

            // API 返回后、写好友缓存前复检实时会话（含登出清库）。
            if (!sessionGate.sessionMayContinue(ownerUserId)) {
                return Result.failure(IllegalStateException("Account switched during $actionName"))
            }

            apiResult.fold(
                onSuccess = {
                    onSuccess(ownerUserId, targetId)
                    Result.success(Unit)
                },
                onFailure = { error ->
                    Result.failure(error)
                }
            )
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }
}
