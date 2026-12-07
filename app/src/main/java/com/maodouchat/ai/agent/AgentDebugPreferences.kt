package com.maodouchat.ai.agent

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.network.TokenManager

/** 调试模式开关：按账号隔离，只影响本机 AI 页的轨迹展示。 */
object AgentDebugPreferences {
    private const val PREFS = "agent_debug"
    private const val KEY_PREFIX = "enabled_"

    /** 当前账号 id（轨迹归属判定用）；UI 不直接碰 TokenManager。 */
    fun ownerId(context: Context): String =
        TokenManager.getInstance(context).getUserId().orEmpty()

    fun enabled(context: Context): Boolean =
        prefs(context).getBoolean(key(context), false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(key(context), enabled) }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun key(context: Context): String {
        val userId = TokenManager.getInstance(context).getUserId().orEmpty()
        return KEY_PREFIX + userId.ifBlank { "anon" }
    }
}
