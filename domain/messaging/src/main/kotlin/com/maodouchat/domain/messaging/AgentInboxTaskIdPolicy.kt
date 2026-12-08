package com.maodouchat.domain.messaging

/**
 * 收件箱提取项 → AI 待办主键的纯规则。
 *
 * 「已建待办」状态只在进程内（见 `MaodouInboxExtract.built`），进程一重建就没了；
 * 主键若还是随机 UUID，同一条提取项再点一次就会落两行同内容任务、排两个提醒。
 * 这里把主键钉在 [InboxExtractItem.key] 上：同一条提取项永远是同一个 id，
 * 落库走 `OnConflictStrategy.REPLACE`，重复点击与进程重建都只会留一行。
 *
 * key 已含 kind（`kind|chatId|正文|时间原文`），所以同一句话既是问题又是约定时
 * 会得到两个不同的 key、两条独立待办——这是预期，不在这里做跨分类合并。
 */
object AgentInboxTaskIdPolicy {

    const val ID_PREFIX: String = "ai_task_"

    /** 取 SHA-256 的前 16 个十六进制字符：碰撞概率与可读性之间的既有取舍（同 QuickReplyPolicy）。 */
    const val HASH_HEX_CHARS: Int = 16

    private val sha256Digest: ThreadLocal<java.security.MessageDigest> =
        ThreadLocal.withInitial { java.security.MessageDigest.getInstance("SHA-256") }

    /**
     * 空白 key 没有身份可言（`buildTask` 也是直接 return），返回 null 让调用方跳过；
     * 超长 key 不做截断——截断反而会让「前缀相同的两条」撞成同一个 id。
     */
    fun taskId(key: String): String? {
        if (key.isBlank()) return null
        val hash = sha256Digest.get()
            .digest(key.toByteArray(Charsets.UTF_8))
            .take(HASH_HEX_CHARS / 2)
            .joinToString("") { "%02x".format(it) }
        return ID_PREFIX + hash
    }
}
