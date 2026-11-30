package com.maodouchat.domain.messaging

/**
 * 发件箱「放弃」终态的落库端口：删掉 outbox 行并把对应消息标记为 FAILED，两步必须在
 * 同一个事务里（要么都成、要么都不成）。实现方在 app 侧，持有数据库。
 *
 * 返回 `true` 表示这次调用完成了终态转移；并发下 outbox 行已被别人处理时返回 `false`
 * 而不是抛异常——放弃路径必须幂等。
 */
fun interface OutboxTerminalPort {
    suspend fun failTerminal(messageId: String, ownerUserId: String, expectedState: String): Boolean
}
