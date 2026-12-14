package com.maodouchat.ai.agent

import com.maodouchat.data.local.entity.AiTaskEntity
import com.maodouchat.domain.messaging.AgentEntityIdPolicy
import com.maodouchat.domain.messaging.AgentTaskDueResolution
import com.maodouchat.domain.messaging.AgentTaskResultPolicy
import com.maodouchat.domain.messaging.AgentToolHostPolicy
import com.maodouchat.domain.messaging.AgentToolInputPolicy
import com.maodouchat.domain.messaging.AgentWriteErrorPolicy
import java.util.UUID

// Agent 工具执行簇：任务写操作（创建/完成/删除）。
// 从 AgentMessagingWriteTools 按簇搬出，函数体逐字一致。
internal object AgentTaskWriteTools {
        internal suspend fun createTask(ports: AgentToolPorts, chatId: String, title: String, dueText: String?): String {
            val cleanTitle = AgentToolInputPolicy.cleanTaskTitle(title)
            if (chatId.isBlank() || cleanTitle.isBlank()) return AgentWriteErrorPolicy.required("chatId", "title")
            if (ports.database.chatDao().getChatById(chatId) == null) return AgentWriteErrorPolicy.chatNotFound()
            AgentMessagingReadGates.denySecretOrLockedChat(ports, chatId)?.let { return it }
            val now = System.currentTimeMillis()
            val cleanDueText = AgentToolInputPolicy.cleanTaskDueText(dueText)
            val entity = AiTaskEntity(
                id = AgentEntityIdPolicy.taskId(UUID.randomUUID().toString()),
                chatId = chatId,
                sourceQuery = AgentToolHostPolicy.AGENT_SOURCE,
                title = cleanTitle,
                dueText = cleanDueText,
                // 只写原文不解析的话，提醒队列（shouldSchedule 要求 dueAt != null）永远不会排上。
                dueAt = AgentTaskDueResolution.resolve(cleanDueText, now),
                createdAt = now,
                updatedAt = now
            )
            ports.database.aiTaskDao().upsertAll(listOf(entity))
            // 走 DAO 直写，不经 AiTaskRepository.saveTasks；不在这里排队就得等下一次对账。
            ports.onTaskCreated(entity)
            return AgentTaskResultPolicy.created(entity.id)
        }

        internal suspend fun completeTask(ports: AgentToolPorts, taskId: String, completed: Boolean): String {
            if (taskId.isBlank()) return AgentWriteErrorPolicy.required("taskId")
            if (ports.database.aiTaskDao().getById(taskId) == null) return AgentWriteErrorPolicy.taskNotFound()
            val now = System.currentTimeMillis()
            ports.database.aiTaskDao().setCompleted(
                taskId = taskId,
                completed = completed,
                completedAt = if (completed) now else null,
                updatedAt = now
            )
            return AgentTaskResultPolicy.completed(taskId, completed)
        }

        internal suspend fun deleteTask(ports: AgentToolPorts, taskId: String): String {
            if (taskId.isBlank()) return AgentWriteErrorPolicy.required("taskId")
            if (ports.database.aiTaskDao().getById(taskId) == null) return AgentWriteErrorPolicy.taskNotFound()
            ports.database.aiTaskDao().delete(taskId)
            return AgentTaskResultPolicy.deleted(taskId)
        }
}
