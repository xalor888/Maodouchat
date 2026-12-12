package com.maodouchat.ai.agent

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.core.model.AiSettingsDto
import com.maodouchat.core.model.AiSettingsUpdateRequest
import com.maodouchat.domain.messaging.AiSettingsApplyPolicy
import com.maodouchat.domain.messaging.AiSettingsSyncPolicy
import com.maodouchat.domain.messaging.AiTurnOverrides
import com.maodouchat.domain.messaging.LocalAiProvider
import com.maodouchat.network.TokenManager
import com.maodouchat.network.api.AiSettingsEndpoints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 账号级 AI 设置云同步：模型名 / 采样参数 / 系统提示词。
 *
 * 不做的事：API key、baseUrl、额外请求头与会话正文永不上传。会话历史仍是
 * 设备本地 Room 数据，跨设备同步需要先解决 E2EE 边界（见 docs/ai-settings-sync.md）。
 */
object AiSettingsSync {
    private const val KEY_SYSTEM_PROMPT = "ai_settings_system_prompt"
    private const val KEY_LOCAL_DIRTY_AT = "ai_settings_local_dirty_at"
    private const val KEY_APPLIED_AT = "ai_settings_applied_at"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun hydrate(context: Context) {
        AiTurnOverrides.customSystemPrompt = cachedSystemPrompt(context)
    }

    fun cachedSystemPrompt(context: Context): String =
        LocalAiStorePrefs.prefs(context)
            ?.getString(LocalAiStorePrefs.scoped(context, KEY_SYSTEM_PROMPT), "")
            .orEmpty()

    fun stageSystemPrompt(context: Context, prompt: String) {
        val normalized = AiSettingsSyncPolicy.normalizeSystemPrompt(prompt)
        LocalAiStorePrefs.prefs(context)?.edit {
            putString(LocalAiStorePrefs.scoped(context, KEY_SYSTEM_PROMPT), normalized)
            putLong(LocalAiStorePrefs.scoped(context, KEY_LOCAL_DIRTY_AT), System.currentTimeMillis())
        }
        AiTurnOverrides.customSystemPrompt = normalized
    }

    suspend fun pullAndApply(context: Context): Boolean {
        hydrate(context)
        val token = TokenManager.getInstance(context).getToken()?.takeIf { it.isNotBlank() } ?: return false
        val remote = AiSettingsEndpoints.getAiSettings(token).getOrNull() ?: return false
        val prefs = LocalAiStorePrefs.prefs(context) ?: return false
        val dirtyAt = prefs.getLong(LocalAiStorePrefs.scoped(context, KEY_LOCAL_DIRTY_AT), 0L)
        if (!AiSettingsSyncPolicy.shouldApplyRemote(dirtyAt, remote.updatedAt)) return false

        applyRemote(context, remote)
        prefs.edit {
            putString(
                LocalAiStorePrefs.scoped(context, KEY_SYSTEM_PROMPT),
                AiSettingsSyncPolicy.normalizeSystemPrompt(remote.systemPrompt)
            )
            putLong(LocalAiStorePrefs.scoped(context, KEY_APPLIED_AT), remote.updatedAt)
        }
        AiTurnOverrides.customSystemPrompt =
            AiSettingsSyncPolicy.normalizeSystemPrompt(remote.systemPrompt)
        return true
    }

    suspend fun push(context: Context): Boolean {
        val token = TokenManager.getInstance(context).getToken()?.takeIf { it.isNotBlank() } ?: return false
        val provider = LocalAiProviderStore.activeProvider(context) ?: return false
        val prompt = cachedSystemPrompt(context)
        val response = AiSettingsEndpoints.putAiSettings(
            token,
            AiSettingsUpdateRequest(
                model = AiSettingsSyncPolicy.normalizeModel(provider.model),
                temperature = AiSettingsSyncPolicy.clampTemperature(provider.temperature),
                topP = AiSettingsSyncPolicy.clampTopP(provider.topP),
                maxTokens = AiSettingsSyncPolicy.clampMaxTokens(provider.maxTokens),
                systemPrompt = prompt,
            )
        ).getOrNull() ?: return false
        LocalAiStorePrefs.prefs(context)?.edit {
            putLong(LocalAiStorePrefs.scoped(context, KEY_LOCAL_DIRTY_AT), System.currentTimeMillis())
            putLong(LocalAiStorePrefs.scoped(context, KEY_APPLIED_AT), response.updatedAt)
        }
        return true
    }

    fun pushAsync(context: Context) {
        val appContext = context.applicationContext
        scope.launch { runCatching { push(appContext) } }
    }

    internal fun applyRemote(context: Context, remote: AiSettingsDto) {
        if (remote.model.isBlank()) return
        val current = LocalAiProviderStore.activeProvider(context)
            ?: LocalAiProviderStore.newProviderDraft()
        val updated: LocalAiProvider = AiSettingsApplyPolicy.apply(
            current,
            remote.model,
            remote.temperature,
            remote.topP,
            remote.maxTokens,
        )
        LocalAiProviderStore.upsertProvider(context, updated)
    }
}
