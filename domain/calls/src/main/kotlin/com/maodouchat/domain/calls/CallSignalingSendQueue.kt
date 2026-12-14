package com.maodouchat.domain.calls

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * P1-CALL-01：按 (callId, toUserId) 串行发送出站信令。
 *
 * 序号在入队时（同一把锁内）分配并入队，保证「分配顺序 == 发送顺序」；同一目标的后续任务挂在前一个
 * 任务之后依次执行，不同目标各有独立链可并行。每个目标队列空闲后自动从表里移除，不留常驻消费者。
 */
class CallSignalingSendQueue(
    private val scope: CoroutineScope,
    private val cursor: CallSignalingOutboundCursor,
) {
    private data class Target(val callId: String, val toUserId: String)

    private val lock = Any()
    private val tails = mutableMapOf<Target, Job>()

    fun submit(
        callId: String,
        toUserId: String,
        type: String,
        send: suspend (Ticket) -> Unit,
    ) {
        synchronized(lock) {
            val target = Target(callId, toUserId)
            val previous = tails[target]
            val ticket = cursor.next(callId, toUserId, type)
            var job: Job? = null
            job = scope.launch(start = CoroutineStart.LAZY) {
                previous?.join()
                try {
                    send(ticket)
                } finally {
                    synchronized(lock) {
                        if (tails[target] === job) tails.remove(target)
                    }
                }
            }
            tails[target] = job
            job.start()
        }
    }
}
