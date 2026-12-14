package com.maodouchat.domain.messaging

/**
 * 账号级 AI 设置的跨设备合并规则（非敏感项：模型名 / 采样参数 / 系统提示词）。
 *
 * 服务端只做最后写入者优先：本地显式保存后记录 dirtyAt，远端 `updatedAt`
 * 只有比 dirtyAt 更新才允许覆盖本地，避免刚保存又被旧快照回冲。
 */
object AiSettingsSyncPolicy {
    const val MAX_MODEL_CHARS = 200
    const val MAX_SYSTEM_PROMPT_CHARS = 4_000
    const val MIN_MAX_TOKENS = 16
    const val MAX_MAX_TOKENS = 128_000

    fun shouldApplyRemote(localDirtyAt: Long, remoteUpdatedAt: Long): Boolean =
        remoteUpdatedAt > 0 && remoteUpdatedAt > localDirtyAt

    fun normalizeModel(raw: String): String = raw.trim().take(MAX_MODEL_CHARS)

    fun normalizeSystemPrompt(raw: String): String = raw.trim().take(MAX_SYSTEM_PROMPT_CHARS)

    fun clampTemperature(raw: Double?): Double? = raw?.coerceIn(0.0, 2.0)

    fun clampTopP(raw: Double?): Double? = raw?.coerceIn(0.0, 1.0)

    fun clampMaxTokens(raw: Int): Int = raw.coerceIn(MIN_MAX_TOKENS, MAX_MAX_TOKENS)
}
