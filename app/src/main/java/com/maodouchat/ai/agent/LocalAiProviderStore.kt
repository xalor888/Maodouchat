package com.maodouchat.ai.agent

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.domain.messaging.AgentOverlayMode
import com.maodouchat.domain.messaging.AgentOverlayModePolicy
import com.maodouchat.domain.messaging.AgentSession
import com.maodouchat.domain.messaging.LocalAiProtocol
import com.maodouchat.domain.messaging.LocalAiProvider
import com.maodouchat.domain.messaging.LocalAiProviderJsonCodec

/**
 * Account-scoped encrypted store for user-owned model endpoints.
 * Keys never go to the Maodou chat server.
 *
 * 实现已按簇拆到 LocalAiProviderCrud / LocalAiProviderDrafts /
 * LocalAiProviderJsonCodec / LocalAiSessionStorage / LocalAiStorePrefs，
 * 这里只保留统一入口（含测试引用的 internal 编解码委托）。
 */
object LocalAiProviderStore {
    fun listProviders(context: Context): List<LocalAiProvider> =
        LocalAiProviderCrud.listProviders(context)

    fun activeProvider(context: Context): LocalAiProvider? =
        LocalAiProviderCrud.activeProvider(context)

    fun upsertProvider(context: Context, provider: LocalAiProvider): LocalAiProvider =
        LocalAiProviderCrud.upsertProvider(context, provider)

    fun deleteProvider(context: Context, id: String) =
        LocalAiProviderCrud.deleteProvider(context, id)

    fun setActive(context: Context, id: String) =
        LocalAiProviderCrud.setActive(context, id)

    fun overlayMode(context: Context): AgentOverlayMode {
        val raw = LocalAiStorePrefs.prefs(context)
            ?.getString(LocalAiStorePrefs.scoped(context, LocalAiStorePrefs.KEY_OVERLAY), AgentOverlayMode.DISABLED.name)
        return AgentOverlayModePolicy.parse(raw)
    }

    fun setOverlayMode(context: Context, mode: AgentOverlayMode) {
        LocalAiStorePrefs.prefs(context)?.edit {
            putString(LocalAiStorePrefs.scoped(context, LocalAiStorePrefs.KEY_OVERLAY), mode.name)
        }
    }

    fun loadSessions(context: Context): List<AgentSession> =
        LocalAiSessionStorage.loadSessions(context)

    fun saveSessions(context: Context, sessions: List<AgentSession>) =
        LocalAiSessionStorage.saveSessions(context, sessions)

    /** 增量落盘：只写一个会话；回复结束等高频路径用它，`saveSessions` 留给全量场景。 */
    suspend fun saveSession(context: Context, session: AgentSession) =
        LocalAiSessionStorage.saveSession(context, session)

    fun renameSession(context: Context, id: String, title: String): Boolean =
        LocalAiSessionStorage.renameSession(context, id, title)

    fun deleteSession(context: Context, id: String): Boolean =
        LocalAiSessionStorage.deleteSession(context, id)

    fun newProviderDraft(protocol: LocalAiProtocol = LocalAiProtocol.OPENAI_CHAT_COMPLETIONS): LocalAiProvider =
        LocalAiProviderDrafts.newProviderDraft(protocol)

    fun isConfigured(context: Context): Boolean =
        LocalAiProviderDrafts.isConfigured(context)

    internal fun parseProviders(raw: String): List<LocalAiProvider> =
        LocalAiProviderJsonCodec.parseProviders(raw)

    internal fun encodeProviders(list: List<LocalAiProvider>): String =
        LocalAiProviderJsonCodec.encodeProviders(list)

    internal fun parseSessions(raw: String): List<AgentSession> =
        LocalAiSessionStorage.parseSessions(raw)

    internal fun encodeSessions(list: List<AgentSession>): String =
        LocalAiSessionStorage.encodeSessions(list)
}
