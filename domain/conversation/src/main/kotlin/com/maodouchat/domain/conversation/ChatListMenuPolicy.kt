package com.maodouchat.domain.conversation

/**
 * P1-PRIV-06：会话列表长按菜单的隐私收敛策略。
 *
 * 密聊（chatType=SECRET）或 PIN 锁定会话禁止暴露真实身份/直接擦除明文：
 * - 禁止复制真实名称、查看真实资料；
 * - 禁止从列表直接清空本地历史（密聊须进详情页，PIN 会话须先解锁）。
 */
object ChatListMenuPolicy {

    data class Visibility(
        val canCopyName: Boolean,
        val canViewProfile: Boolean,
        val canClearHistory: Boolean,
    )

    fun visibility(isSecret: Boolean, isLocked: Boolean): Visibility {
        val allowed = !isSecret && !isLocked
        return Visibility(
            canCopyName = allowed,
            canViewProfile = allowed,
            canClearHistory = allowed,
        )
    }
}
