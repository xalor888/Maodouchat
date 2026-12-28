package com.maodouchat.server.repository

import com.maodouchat.server.db.AiUserSettings
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.serverTransaction
import com.maodouchat.server.model.AiSettingsDto
import com.maodouchat.server.model.AiSettingsUpdateRequest
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.statements.UpdateBuilder
import org.jetbrains.exposed.sql.update

/**
 * 账号级 AI 设置的读写。写入侧只接受非敏感项并做范围收敛；
 * 读取侧无记录时返回默认值（updatedAt = 0 表示「从未同步」）。
 */
class AiSettingsRepository {

    suspend fun get(userId: String): AiSettingsDto = serverTransaction {
        AiUserSettings.selectAll()
            .where { AiUserSettings.userId eq userId }
            .singleOrNull()
            ?.let { row ->
                AiSettingsDto(
                    model = row[AiUserSettings.model],
                    temperature = row[AiUserSettings.temperature],
                    topP = row[AiUserSettings.topP],
                    maxTokens = row[AiUserSettings.maxTokens],
                    systemPrompt = row[AiUserSettings.systemPrompt],
                    updatedAt = row[AiUserSettings.updatedAt],
                )
            }
            ?: AiSettingsDto()
    }

    suspend fun update(userId: String, request: AiSettingsUpdateRequest): AiSettingsDto = serverTransaction {
        val user = Users.selectAll()
            .where { Users.id eq userId }
            .forUpdate()
            .firstOrNull()
            ?: throw IllegalArgumentException("user not found")
        require(user[Users.deletedAt] == null) { "user not found" }

        val existing = AiUserSettings.selectAll()
            .where { AiUserSettings.userId eq userId }
            .forUpdate()
            .singleOrNull()
        val now = System.currentTimeMillis()
        val resolved = AiSettingsDto(
            model = request.model?.let(::normalizeModel)
                ?: existing?.get(AiUserSettings.model)
                ?: "",
            temperature = request.temperature?.let(::clampTemperature)
                ?: existing?.get(AiUserSettings.temperature),
            topP = request.topP?.let(::clampTopP)
                ?: existing?.get(AiUserSettings.topP),
            maxTokens = request.maxTokens?.let(::clampMaxTokens)
                ?: existing?.get(AiUserSettings.maxTokens)
                ?: DEFAULT_MAX_TOKENS,
            systemPrompt = request.systemPrompt?.let(::normalizeSystemPrompt)
                ?: existing?.get(AiUserSettings.systemPrompt)
                ?: "",
            updatedAt = now,
        )

        if (existing == null) {
            AiUserSettings.insert {
                it[AiUserSettings.userId] = userId
                it.fillAiSettings(resolved)
            }
        } else {
            AiUserSettings.update({ AiUserSettings.userId eq userId }) {
                it.fillAiSettings(resolved)
            }
        }
        resolved
    }

    private fun UpdateBuilder<*>.fillAiSettings(settings: AiSettingsDto) {
        this[AiUserSettings.model] = settings.model
        this[AiUserSettings.temperature] = settings.temperature
        this[AiUserSettings.topP] = settings.topP
        this[AiUserSettings.maxTokens] = settings.maxTokens
        this[AiUserSettings.systemPrompt] = settings.systemPrompt
        this[AiUserSettings.updatedAt] = settings.updatedAt
    }

    companion object {
        const val MAX_MODEL_CHARS = 200
        const val MAX_SYSTEM_PROMPT_CHARS = 4_000
        const val DEFAULT_MAX_TOKENS = 4_096
        const val MIN_MAX_TOKENS = 16
        const val MAX_MAX_TOKENS = 128_000

        fun normalizeModel(raw: String): String = raw.trim().take(MAX_MODEL_CHARS)

        fun normalizeSystemPrompt(raw: String): String = raw.trim().take(MAX_SYSTEM_PROMPT_CHARS)

        fun clampTemperature(raw: Double): Double = raw.coerceIn(0.0, 2.0)

        fun clampTopP(raw: Double): Double = raw.coerceIn(0.0, 1.0)

        fun clampMaxTokens(raw: Int): Int = raw.coerceIn(MIN_MAX_TOKENS, MAX_MAX_TOKENS)
    }
}
