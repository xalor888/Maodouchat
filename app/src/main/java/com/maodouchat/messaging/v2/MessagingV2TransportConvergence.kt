package com.maodouchat.messaging.v2

import kotlinx.coroutines.CancellationException

/**
 * One transport convergence pass: inbox sync, outbox flush, and optional unified user-event sync,
 * in that order.
 *
 * 各阶段必须失败隔离：整机断网时 inbox 先抛错，若与 outbox 共用一个 try，发件箱
 * 永远不会被刷写，`attempts` 停在 0，`OutboxGiveUpPolicy` 永不触发，消息永久转圈。
 * 同样地，统一事件流同步（`user_events`）失败（例如 409 `DEVICE_NOT_READY` 或瞬态网络错误）
 * 不得阻断既有的 inbox/outbox 收敛。
 */
internal suspend fun convergeTransportStages(
    syncInbox: suspend () -> Unit,
    flushOutbox: suspend () -> Unit,
    onDeferred: (stage: String, error: Exception) -> Unit,
    syncUserEvents: (suspend () -> Unit)? = null,
) {
    runStage(INBOX_STAGE, syncInbox, onDeferred)
    runStage(OUTBOX_STAGE, flushOutbox, onDeferred)
    if (syncUserEvents != null) {
        runStage(USER_EVENTS_STAGE, syncUserEvents, onDeferred)
    }
}

private suspend fun runStage(
    stage: String,
    block: suspend () -> Unit,
    onDeferred: (stage: String, error: Exception) -> Unit,
) {
    try {
        block()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        onDeferred(stage, error)
    }
}

internal const val INBOX_STAGE = "inbox"
internal const val OUTBOX_STAGE = "outbox"
internal const val USER_EVENTS_STAGE = "user_events"
