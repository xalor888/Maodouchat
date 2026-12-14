package com.maodouchat.ai.agent

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.maodouchat.core.session.AccountIsolationPolicy
import com.maodouchat.network.TokenManager

/**
 * 「@我 / 问题 / 时间约定」勾掉状态的本地持久层。
 *
 * 只存提取项已经生成的 key（含 chatId 与正文摘要），不额外存消息明文；
 * 键按 userId 分区，换号时删掉上一账号的整组 key，退出登录（无账号）时整份清空。
 * 保留条数与进程内状态一致：最新 [MAX_HANDLED_KEYS] 条。
 */
internal object MaodouInboxHandledStore {

    const val MAX_HANDLED_KEYS = 500

    private const val PREFS_NAME = "ai_inbox_handled"
    private const val KEY_OWNER = "owner"
    private const val KEY_HANDLED = "handled"
    private const val SEPARATOR = "\n"

    fun load(context: Context): Set<String> {
        val prefs = prefs(context)
        val userId = currentUserId(context)
        if (userId == null) {
            // 无登录态：这些 key 已无归属账号，直接丢弃，避免登出后残留。
            prefs.edit(commit = true) { clear() }
            return emptySet()
        }
        purgePreviousOwner(prefs, userId)
        return read(prefs, userId)
    }

    fun toggle(context: Context, key: String): Set<String> {
        val prefs = prefs(context)
        val userId = currentUserId(context)
        if (userId == null) {
            prefs.edit(commit = true) { clear() }
            return emptySet()
        }
        purgePreviousOwner(prefs, userId)
        val current = read(prefs, userId)
        val next = if (key in current) {
            current - key
        } else {
            (current + key).toList().takeLast(MAX_HANDLED_KEYS).toSet()
        }
        write(prefs, userId, next)
        return next
    }

    /** 登出/换号清理：删掉该账号的 key，并释放 owner 标记。 */
    fun clearForUser(context: Context, userId: String) {
        if (userId.isBlank()) return
        val prefs = prefs(context)
        val scoped = scopedKey(userId)
        val owner = prefs.getString(KEY_OWNER, null)
        prefs.edit(commit = true) {
            remove(scoped)
            if (owner == null || owner == userId) remove(KEY_OWNER)
        }
    }

    private fun read(prefs: SharedPreferences, userId: String): Set<String> =
        prefs.getString(scopedKey(userId), null)
            ?.split(SEPARATOR)
            ?.filter { it.isNotBlank() }
            ?.toSet()
            .orEmpty()

    private fun write(prefs: SharedPreferences, userId: String, keys: Set<String>) {
        prefs.edit {
            if (keys.isEmpty()) {
                remove(scopedKey(userId))
            } else {
                putString(scopedKey(userId), keys.joinToString(SEPARATOR))
            }
        }
    }

    /** 账号切换后上一账号的勾选不能串到新账号；顺带写下 owner 标记。 */
    private fun purgePreviousOwner(prefs: SharedPreferences, userId: String) {
        val owner = prefs.getString(KEY_OWNER, null)
        if (owner == userId) return
        prefs.edit {
            if (!owner.isNullOrBlank() && owner != userId) remove(scopedKey(owner))
            putString(KEY_OWNER, userId)
        }
    }

    private fun scopedKey(userId: String): String =
        AccountIsolationPolicy.preferenceKey(KEY_HANDLED, userId)

    private fun currentUserId(context: Context): String? =
        TokenManager.getInstance(context.applicationContext).getUserId()?.takeIf(String::isNotBlank)

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
