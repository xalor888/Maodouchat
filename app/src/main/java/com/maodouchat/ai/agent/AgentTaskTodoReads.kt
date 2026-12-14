package com.maodouchat.ai.agent

import com.maodouchat.domain.messaging.AgentReadEmptyPolicy
import com.maodouchat.domain.messaging.AgentTaskLinePolicy
import com.maodouchat.domain.messaging.AgentTaskReadLimitPolicy

// Agent 工具执行簇：待办任务只读查询。从 AgentTaskReadTools 按读子簇拆出，函数体逐字一致。
internal object AgentTaskTodoReads {
    internal suspend fun listTasks(ports: AgentToolPorts, limit: Int): String {
        val scope = AgentReadableScopes.forUser(ports)
        val tasks = ports.database.aiTaskDao().listRecent(AgentTaskReadLimitPolicy.taskQueryLimit(limit))
            .filter { it.chatId.isBlank() || scope.allowsChat(it.chatId) }
            .take(AgentTaskReadLimitPolicy.taskResultLimit(limit))
        if (tasks.isEmpty()) return AgentReadEmptyPolicy.noTasks()
        return tasks.joinToString("\n") { task ->
            AgentTaskLinePolicy.taskLine(
                task.id,
                task.chatId,
                task.title,
                task.isCompleted,
                task.dueText,
                dueResolved = task.dueAt != null,
            )
        }
    }
}
