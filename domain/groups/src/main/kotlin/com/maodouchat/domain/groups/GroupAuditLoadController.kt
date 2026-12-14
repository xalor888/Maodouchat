package com.maodouchat.domain.groups

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 群审计分页加载（offset 语义），追加去重后写入审计列表。 */
class GroupAuditLoadController(
    private val scope: CoroutineScope,
    private val currentState: () -> GroupDetailUiState,
    private val updateState: ((GroupDetailUiState) -> GroupDetailUiState) -> Unit,
    private val chatId: () -> String,
    private val ownerUserId: () -> String,
    private val sessionActive: (String) -> Boolean,
    private val groupAuditController: GroupAuditController,
    private val auditOffsetGet: () -> Int,
    private val auditOffsetSet: (Int) -> Unit,
) {
    fun loadMoreAudit() {
        if (currentState().isLoadingMoreAudit || !currentState().hasMoreAudit) return
        val auditOwnerUserId = ownerUserId()
        if (auditOwnerUserId.isBlank()) return
        updateState { it.copy(isLoadingMoreAudit = true) }
        scope.launch {
            try {
                if (!sessionActive(auditOwnerUserId)) {
                    if (isCurrentAuditOwner(auditOwnerUserId)) {
                        updateState { it.copy(isLoadingMoreAudit = false) }
                    }
                    return@launch
                }
                val offset = auditOffsetGet()
                val result = groupAuditController.fetchAuditLogs(chatId(), limit = 100, offset = offset)
                if (!isCurrentAuditOwner(auditOwnerUserId) || !sessionActive(auditOwnerUserId)) {
                    if (isCurrentAuditOwner(auditOwnerUserId)) {
                        updateState { it.copy(isLoadingMoreAudit = false) }
                    }
                    return@launch
                }
                result.fold(
                    onSuccess = { page ->
                        auditOffsetSet(offset + page.size)
                        updateState { st ->
                            if (page.isEmpty()) {
                                st.copy(isLoadingMoreAudit = false, hasMoreAudit = false)
                            } else {
                                st.copy(
                                    auditLogs = (st.auditLogs + page).distinctBy { it.id },
                                    isLoadingMoreAudit = false,
                                    hasMoreAudit = page.size >= 100
                                )
                            }
                        }
                    },
                    onFailure = { error ->
                        updateState {
                            it.copy(
                                isLoadingMoreAudit = false,
                                message = error.message?.take(120)
                            )
                        }
                    }
                )
            } catch (error: CancellationException) {
                if (isCurrentAuditOwner(auditOwnerUserId)) updateState { it.copy(isLoadingMoreAudit = false) }
                throw error
            } catch (error: Exception) {
                if (isCurrentAuditOwner(auditOwnerUserId)) updateState { it.copy(isLoadingMoreAudit = false, message = error.message?.take(120)) }
            }
        }
    }

    private fun isCurrentAuditOwner(expected: String): Boolean =
        expected.isNotBlank() && ownerUserId() == expected
}
