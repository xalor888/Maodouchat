package com.maodouchat.domain.messaging

import com.maodouchat.domain.messaging.AgentChatMessage

// 会话标题推导：首条用户消息正文截断，未发过言则沿用原标题，自 app 侧 MaodouAgentService 收敛。
object AgentSessionTitlePolicy {

    const val DEFAULT_TITLE: String = "新对话"

    const val MAX_SESSION_TITLE_CHARS: Int = 24

    /** 用户手动重命名的长度上限；比自动标题宽松，但仍是本地存储的硬上限。 */
    const val MAX_CUSTOM_TITLE_CHARS: Int = 40

    /**
     * 未发过言的会话沿用默认标题。默认标题是中文常量，英文界面直接显示会是「新对话」，
     * 会话列表据此改用本地化文案。
     */
    fun isDefaultTitle(title: String): Boolean = title == DEFAULT_TITLE

    fun deriveTitle(messages: List<AgentChatMessage>, currentTitle: String): String =
        messages.firstOrNull { it.role == "user" }?.content?.take(MAX_SESSION_TITLE_CHARS) ?: currentTitle
}
