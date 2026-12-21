package com.maodouchat.domain.messaging

/**
 * 进程内 AI 轮次覆盖项。当前只有用户自定义系统提示词：由账号设置同步拉取后
 * 写入，[agentSystemPrompt] 每轮读取。默认空串 = 不改变既有提示词。
 */
object AiTurnOverrides {
    @Volatile
    var customSystemPrompt: String = ""
}
