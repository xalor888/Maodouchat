package com.maodouchat.domain.messaging

/**
 * 测试用回执台账：同一份 backing map 跨「进程重启」共享，验证持久化语义。
 */
class ToolReceiptLedger(
    private val backing: MutableMap<String, ToolReceipt> = mutableMapOf()
) : AgentToolReceiptStore {
    override suspend fun find(turnKey: String, fingerprint: String): ToolReceipt? =
        backing[slot(turnKey, fingerprint)]

    override suspend fun record(receipt: ToolReceipt) {
        val fingerprint = AgentToolReceiptPolicy.fingerprint(receipt.toolName, receipt.argumentsJson)
        backing[slot(receipt.turnKey, fingerprint)] = receipt
    }

    override suspend fun pendingApprovals(turnKey: String): List<ToolReceipt> =
        backing.values.filter {
            it.turnKey == turnKey && it.state == ToolReceipt.State.AWAITING_APPROVAL
        }

    /** 测试便捷入口：按工具名 + 参数取回执（与 find 的指纹口径一致）。 */
    suspend fun receiptFor(toolName: String, argumentsJson: String, turnKey: String = ""): ToolReceipt? =
        find(turnKey, AgentToolReceiptPolicy.fingerprint(toolName, argumentsJson))

    /** 模拟把同一份落盘数据交给「重启后」的新进程对象。 */
    fun backingSnapshot(): MutableMap<String, ToolReceipt> = backing

    private fun slot(turnKey: String, fingerprint: String): String = "$turnKey\u0000$fingerprint"
}
