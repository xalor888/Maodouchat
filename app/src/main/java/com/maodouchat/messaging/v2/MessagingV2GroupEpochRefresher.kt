package com.maodouchat.messaging.v2

import com.maodouchat.domain.messaging.SenderKeyRetrySessionPolicy
import kotlinx.coroutines.CancellationException

internal data class GroupEpochSnapshot(
    val isGroup: Boolean,
    val memberRevision: Long,
)

internal class MessagingV2GroupEpochRefresher(
    private val currentOwnerUserId: () -> String?,
    private val currentToken: () -> String?,
    private val isPurgeInProgress: () -> Boolean,
    private val fetchSnapshot: suspend (token: String, conversationId: String) -> Result<GroupEpochSnapshot>,
    private val advanceMemberRevision: suspend (conversationId: String, newRevision: Long) -> Int,
    private val invalidateSnapshot: (ownerUserId: String, conversationId: String) -> Unit,
    private val invalidateSenderKey: suspend (conversationId: String, ownerUserId: String, newRevision: Long) -> Unit,
    private val onFailure: (conversationId: String, error: Throwable) -> Unit = { _, _ -> },
) {
    suspend fun refresh(conversationId: String): Long? {
        val owner = currentOwnerUserId()?.takeIf(String::isNotBlank) ?: return null
        val token = currentToken()?.takeIf(String::isNotBlank) ?: return null
        val snapshot = fetchSnapshot(token, conversationId)
            .onFailure { error ->
                if (error is CancellationException) throw error
                onFailure(conversationId, error)
            }
            .getOrNull() ?: return null
        if (!snapshot.isGroup || snapshot.memberRevision <= 0L) return null
        if (
            !SenderKeyRetrySessionPolicy.mayContinueBatch(
                owner,
                currentToken().orEmpty(),
                currentOwnerUserId(),
                isPurgeInProgress(),
            )
        ) {
            return null
        }
        val advanced = advanceMemberRevision(conversationId, snapshot.memberRevision) > 0
        if (advanced) {
            invalidateSnapshot(owner, conversationId)
            invalidateSenderKey(conversationId, owner, snapshot.memberRevision)
        }
        return snapshot.memberRevision
    }
}
