package com.maodouchat.domain.messaging

// 待办任务列表行格式，自 app 侧 ai/agent 任务读簇收敛；
// 查库与屏蔽过滤仍在 app 侧，这里只定行文本。
object AgentTaskLinePolicy {

    /**
     * [dueResolved] 表示 dueText 已解析出 dueAt（提醒真的会排队）；
     * 只有原文没有 dueAt 时模型无从判断提醒是否生效，所以单独标出来。
     */
    fun taskLine(
        id: String,
        chatId: String,
        title: String,
        isCompleted: Boolean,
        dueText: String?,
        dueResolved: Boolean,
    ): String =
        "$id\t$chatId\t$title\tcompleted=$isCompleted\tdue=${dueText.orEmpty()}\tdueResolved=$dueResolved"
}
