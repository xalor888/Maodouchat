package com.maodouchat.domain.messaging

/**
 * 「可重试的一轮」的唯一持有者。
 *
 * 真 bug：服务层只记「最后一条用户消息」和「最后一个待审批调用」，不记会话。
 * 用户切到另一个会话后再点重试，上一轮的文本与工具调用会被塞进新会话——
 * 内容串台，副作用工具还可能在错误会话里被执行。
 *
 * 这里把目标绑到会话 id：切会话 / 新会话都会让旧目标失效；
 * 同一会话里开新一轮则替换旧目标，且不继承上一轮待审批的工具调用。
 */
data class AgentRetryTarget(
    val sessionId: String,
    val userText: String,
    val approvedCall: AgentToolCall? = null
)

class AgentRetryState {

    private var target: AgentRetryTarget? = null

    val hasTarget: Boolean
        get() = target != null

    /** 开一轮：记录会话与用户文本，并清掉上一轮的工具调用。 */
    fun beginTurn(sessionId: String, userText: String) {
        target = if (sessionId.isBlank() || userText.isBlank()) {
            null
        } else {
            AgentRetryTarget(sessionId = sessionId, userText = userText, approvedCall = null)
        }
    }

    /** 审批卡片出现时记下待执行调用；没有进行中的一轮就忽略。 */
    fun recordApprovedCall(call: AgentToolCall) {
        target = target?.copy(approvedCall = call)
    }

    /** 当前会话下的重试目标；会话不符一律返回 null。 */
    fun current(currentSessionId: String?): AgentRetryTarget? =
        target?.takeIf { it.sessionId == currentSessionId && it.userText.isNotBlank() }

    /** 切会话：旧目标立即失效。 */
    fun onSessionSwitched(newSessionId: String) {
        target = null
    }

    /** 新建会话：旧目标同样失效。 */
    fun onNewSession(newSessionId: String) {
        target = null
    }

    fun clear() {
        target = null
    }
}
