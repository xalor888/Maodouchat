package com.maodouchat.server.repository

import com.maodouchat.server.db.AiUserSettings
import com.maodouchat.server.db.Users
import com.maodouchat.server.model.AiSettingsDto
import com.maodouchat.server.model.AiSettingsUpdateRequest
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update

/**
 * 账号级 AI 设置的读写。写入侧只接受非敏感项并做范围收敛；
 * 读取侧无记录时返回默认值（updatedAt = 0 表示「从未同步」）。
 */
class AiSettingsRepository {

    fun get(userId: String): AiSettingsDto = transaction {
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

    fun update(userId: String, request: AiSettingsUpdateRequest): AiSettingsDto = transaction {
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
        val model = request.model?.let(::normalizeModel)
            ?: existing?.get(AiUserSettings.model)
            ?: ""
        val temperature = request.temperature?.let(::clampTemperature)
            ?: existing?.get(AiUserSettings.temperature)
        val topP = request.topP?.let(::clampTopP)
            ?: existing?.get(AiUserSettings.topP)
        val maxTokens = request.maxTokens?.let(::clampMaxTokens)
            ?: existing?.get(AiUserSettings.maxTokens)
            ?: DEFAULT_MAX_TOKENS
        val systemPrompt = request.systemPrompt?.let(::normalizeSystemPrompt)
            ?: existing?.get(AiUserSettings.systemPrompt)
            ?: ""

        if (existing == null) {
            AiUserSettings.insert {
                it[AiUserSettings.userId] = userId
                it[AiUserSettings.model] = model
                it[AiUserSettings.temperature] = temperature
                it[AiUserSettings.topP] = topP
                it[AiUserSettings.maxTokens] = maxTokens
                it[AiUserSettings.systemPrompt] = systemPrompt
                it[AiUserSettings.updatedAt] = now
            }
        } else {
            AiUserSettings.update({ AiUserSettings.userId eq userId }) {
                it[AiUserSettings.model] = model
                it[AiUserSettings.temperature] = temperature
                it[AiUserSettings.topP] = topP
                it[AiUserSettings.maxTokens] = maxTokens
                it[AiUserSettings.systemPrompt] = systemPrompt
                it[AiUserSettings.updatedAt] = now
            }
        }
        AiSettingsDto(
            model = model,
            temperature = temperature,
            topP = topP,
            maxTokens = maxTokens,
            systemPrompt = systemPrompt,
            updatedAt = now,
        )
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
