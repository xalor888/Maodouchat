package com.maodouchat.domain.messaging

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 一次性的审批凭证：只有引擎发出过 NeedsApproval 的事件，才会在 [AgentApprovalRegistry]
 * 里留下对应调用；拿着这张凭证才能继续执行该次副作用工具。
 *
 * 构造器是 internal，app 模块无法伪造；凭证与具体调用（id + 名称 + 参数）绑定，用一次即失效。
 */
class AgentApprovalToken internal constructor(internal val nonce: String) {
    override fun equals(other: Any?): Boolean = other is AgentApprovalToken && other.nonce == nonce

    override fun hashCode(): Int = nonce.hashCode()

    // 不要把 nonce 写进日志。
    override fun toString(): String = "AgentApprovalToken"
}

object AgentApprovalRegistry {

    private val issued = ConcurrentHashMap<String, AgentToolCall>()

    internal fun issue(call: AgentToolCall): AgentApprovalToken {
        val token = AgentApprovalToken(UUID.randomUUID().toString())
        issued[token.nonce] = call
        return token
    }

    fun isPending(token: AgentApprovalToken?): Boolean =
        token != null && issued.containsKey(token.nonce)

    /** 凭证必须存在、绑定同一次调用，并且只能消费一次。 */
    fun consume(token: AgentApprovalToken?, call: AgentToolCall): Boolean {
        if (token == null) return false
        val pending = issued[token.nonce] ?: return false
        if (pending != call) return false
        return issued.remove(token.nonce, pending)
    }

    fun revoke(token: AgentApprovalToken?) {
        if (token != null) issued.remove(token.nonce)
    }
}
