package com.maodouchat.ai.agent

import com.maodouchat.MaodouchatApp
import com.maodouchat.domain.messaging.AgentToolArgs
import com.maodouchat.domain.messaging.AgentToolHostPolicy
import com.maodouchat.domain.messaging.AgentTraceTool
import com.maodouchat.domain.messaging.AgentTurnTrace

object AgentToolHost {
    suspend fun execute(name: String, argumentsJson: String): String {
        val startedAt = System.nanoTime()
        var result = ""
        try {
            result = executeInner(name, argumentsJson)
            return result
        } finally {
            AgentTurnTrace.addTool(
                AgentTraceTool(
                    name = name,
                    args = argumentsJson.take(2_000),
                    durationMs = (System.nanoTime() - startedAt) / 1_000_000,
                    resultChars = result.length,
                    resultPreview = result,
                )
            )
        }
    }

    private suspend fun executeInner(name: String, argumentsJson: String): String {
        val args = parseArgs(argumentsJson)
        val ports = AgentToolPorts.fromApp(MaodouchatApp.instance)
        if (ports.userId.isBlank()) return AgentToolHostPolicy.NOT_SIGNED_IN
        return execute(ports, name, args)
    }

    internal suspend fun execute(ports: AgentToolPorts, name: String, args: Map<String, String>): String {
        if (ports.userId.isBlank()) return AgentToolHostPolicy.NOT_SIGNED_IN
        if (name == "rewrite_text") return AgentToolHostPolicy.REWRITE_HANDLED_BY_ENGINE
        val result = (AgentMessagingToolHost.execute(name, ports, ports.userId, args)
            ?: AgentSocialToolHost.execute(name, ports, ports.userId, args)
            ?: AgentTaskToolHost.execute(name, ports, ports.userId, args)
            ?: AgentToolHostPolicy.unknownTool(name)).let { AgentToolHostPolicy.truncateResult(it) }
        AgentToolAuditLog.record(
            database = ports.database,
            ownerUserId = ports.userId,
            toolName = name,
            arguments = args,
            result = result,
            sessionId = MaodouAgentService.currentSessionId.value,
        )
        return result
    }

    fun preview(name: String, argumentsJson: String): String {
        val args = parseArgs(argumentsJson)
        return AgentMessagingToolHost.preview(name, args)
            ?: AgentSocialToolHost.preview(name, args)
            ?: AgentTaskToolHost.preview(name, args)
            ?: AgentToolHostPolicy.previewFallback(name, argumentsJson)
    }

    internal fun parseArgs(raw: String): Map<String, String> = AgentToolArgs.parseArgs(raw)

    internal fun parseBool(raw: String?): Boolean? = AgentToolArgs.parseBool(raw)

    internal fun fail(error: Throwable): String = AgentToolArgs.fail(error)
}
