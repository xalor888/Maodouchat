package com.maodouchat.messaging.v2

import kotlinx.coroutines.CancellationException

/**
 * One transport convergence pass: inbox sync and outbox flush, in that order.
 *
 * 两阶段必须失败隔离：整机断网时 inbox 先抛错，若与 outbox 共用一个 try，发件箱
 * 永远不会被刷写，`attempts` 停在 0，`OutboxGiveUpPolicy` 永不触发，消息永久转圈。
 * outbox flush 不消费 inbox 的任何结果，因此失败隔离不需要共享数据。
 */
internal suspend fun convergeTransportStages(
    syncInbox: suspend () -> Unit,
    flushOutbox: suspend () -> Unit,
    onDeferred: (stage: String, error: Exception) -> Unit,
) {
    runStage(INBOX_STAGE, syncInbox, onDeferred)
    runStage(OUTBOX_STAGE, flushOutbox, onDeferred)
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
