package com.maodouchat.domain.messaging

/**
 * 工具执行回执：副作用工具的幂等台账。
 *
 * 幂等键就是模型给的 `tool_call id`（[callId]）——同一轮次重放时它不变，
 * 所以「查台账」等价于「这个调用是否已经发生过」。
 *
 * 两段式写入是为了覆盖「执行到一半被杀」：
 * - 执行**前**写 [State.STARTED]（认领），崩溃后就知道这个调用可能已经生效；
 * - 执行**后**写 [State.COMPLETED] 并带上结果，恢复时直接回放，不再执行。
 *
 * 只写了 STARTED 的调用，结果未知：不能重跑（可能重复发消息），
 * 只能如实告诉模型「可能已执行、结果未知」。
 */
data class ToolReceipt(
    val callId: String,
    val toolName: String,
    val argumentsJson: String,
    val result: String,
    val state: State = State.COMPLETED,
    /** 归属的轮次（会话 + 第几条用户消息）；跨轮同样参数不算重复。 */
    val turnKey: String = "",
    val executedAt: Long = 0L
) {
    enum class State {
        /** 已弹审批卡但用户还没点：进程被杀后要能把卡片恢复出来。 */
        AWAITING_APPROVAL,
        /** 用户点了拒绝：不再执行，也不再弹卡。 */
        REJECTED,
        STARTED,
        COMPLETED
    }
}

/** 回执台账的持久化端口；app 侧落到 Room，测试用内存实现。 */
interface AgentToolReceiptStore {
    suspend fun find(turnKey: String, fingerprint: String): ToolReceipt?
    suspend fun record(receipt: ToolReceipt)
    suspend fun pendingApprovals(turnKey: String): List<ToolReceipt>
}

/**
 * 哪些工具需要回执：写/发类有副作用，重放会真的再发一条消息、再删一次好友。
 * 只读工具重跑无副作用，保持原行为（拿最新数据）。
 */
object AgentToolReceiptPolicy {

    fun requiresReceipt(toolName: String): Boolean {
        val spec = AgentToolPolicy.toolByName(toolName) ?: return false
        return spec.risk != Risk.READ
    }

    /** 结果未知时回填给模型的话：不重跑，也不假装成功。 */
    fun indeterminate(toolName: String): String =
        "Error: $toolName may have already executed before the app was killed; " +
            "it was not run again to avoid a duplicate side effect. Verify the current state before retrying."

    /** 已完成的调用重放时的包装：结果原样回放，前缀标明是回放而非本次执行。 */
    fun replayNote(toolName: String): String =
        "[replayed from a previous run: $toolName was not executed again]\n"

    /**
     * 幂等指纹 = 工具名 + 规范化参数（键排序、空白归一）。
     * 只看 callId 不够：进程重启后模型会生成新的 callId，但参数一样时
     * 再发一条消息就是重复副作用。
     */
    fun fingerprint(toolName: String, argumentsJson: String): String =
        toolName + "\u0000" + canonicalJson(argumentsJson)

    private fun canonicalJson(raw: String): String {
        val obj = runCatching { org.json.JSONObject(raw) }.getOrNull() ?: return raw.trim()
        return canonicalObject(obj)
    }

    private fun canonicalObject(obj: org.json.JSONObject): String {
        val keys = obj.keys().asSequence().sorted().toList()
        return keys.joinToString(prefix = "{", postfix = "}") { key ->
            org.json.JSONObject.quote(key) + ":" + canonicalValue(obj.opt(key))
        }
    }

    private fun canonicalValue(value: Any?): String = when (value) {
        null, org.json.JSONObject.NULL -> "null"
        is org.json.JSONObject -> canonicalObject(value)
        is org.json.JSONArray -> (0 until value.length()).joinToString(prefix = "[", postfix = "]") {
            canonicalValue(value.opt(it))
        }
        is String -> org.json.JSONObject.quote(value)
        else -> value.toString()
    }
}
