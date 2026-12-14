package com.maodouchat

import com.maodouchat.core.model.SessionScopedEvent

/**
 * 会话过期事件消费：世代不符则消费丢弃并返回 true（调用方直接 return），
 * 否则返回 false 继续处理。收敛各收集器逐字相同的守卫样板。
 */
fun <T : SessionScopedEvent> consumeIfStale(
    req: T,
    consume: (T) -> Unit,
): Boolean {
    if (req.sessionGeneration != MaodouchatApp.currentSessionGeneration()) {
        consume(req)
        return true
    }
    return false
}
