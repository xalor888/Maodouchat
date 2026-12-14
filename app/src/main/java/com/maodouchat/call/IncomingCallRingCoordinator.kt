package com.maodouchat.call

import com.maodouchat.core.model.CallType
import com.maodouchat.domain.calls.PendingIncomingCall
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 来电响铃编排：本地昵称立即可用就立刻 setPending/导航，网络昵称只做异步回填。
 * 切号门禁在本地查询后与网络回填后各复检一次，取消原样传播。
 */
internal class IncomingCallRingCoordinator(
    private val currentOwnerUserId: () -> String,
    private val sessionMayContinue: (String) -> Boolean,
    private val localCallerName: suspend (String) -> String?,
    private val remoteCallerName: suspend (String, String) -> String?,
    private val setPending: (PendingIncomingCall) -> Unit,
    private val peekPending: () -> PendingIncomingCall?,
    private val placeSystemCall: (callerName: String, callId: String, isVideo: Boolean) -> Unit,
    private val navigate: () -> Unit,
) {
    suspend fun ring(
        scope: CoroutineScope,
        fromUserId: String,
        offerSdp: String,
        callId: String,
        groupId: String,
        groupMemberIds: List<String>,
        token: String,
        autoAnswer: Boolean = false,
    ): Job? {
        val ownerUserId = currentOwnerUserId()
        if (ownerUserId.isBlank() || !sessionMayContinue(ownerUserId)) return null
        val localName = try {
            localCallerName(fromUserId)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        // 本地昵称查询也可能挂起：落 pending 前再确认会话未切换。
        if (currentOwnerUserId() != ownerUserId || !sessionMayContinue(ownerUserId)) return null
        val displayName = localName?.takeIf { it.isNotBlank() } ?: fromUserId
        val callType = CallType.detectFromSdp(offerSdp)
        setPending(
            PendingIncomingCall(
                contactId = fromUserId,
                contactName = displayName,
                callType = callType,
                offerSdp = offerSdp,
                callId = callId,
                groupId = groupId,
                groupMemberIds = groupMemberIds,
                autoAnswer = autoAnswer,
            )
        )
        placeSystemCall(displayName, callId, callType == CallType.VIDEO)
        navigate()
        if (token.isBlank()) return null
        return scope.launch {
            val remoteName = try {
                remoteCallerName(token, fromUserId)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            if (remoteName.isNullOrBlank() || remoteName == displayName) return@launch
            if (currentOwnerUserId() != ownerUserId || !sessionMayContinue(ownerUserId)) return@launch
            val current = peekPending() ?: return@launch
            val sameCall = if (callId.isNotBlank()) {
                current.callId == callId
            } else {
                current.contactId == fromUserId
            }
            if (!sameCall) return@launch
            setPending(current.copy(contactName = remoteName))
        }
    }
}
