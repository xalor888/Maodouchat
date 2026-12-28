package com.maodouchat.util

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.domain.conversation.ChatFolderRule
import com.maodouchat.domain.conversation.ChatFolderRuleJsonPolicy
import com.maodouchat.domain.conversation.ChatFolderRuleSyncEntry

/** 会话文件夹动态规则与云同步元数据本地缓存：按账号隔离。 */
object ChatFolderRulePreferences {
    private const val PREFS_NAME = "chat_folder_rule_prefs"
    private const val KEY_RULES = "rules"
    private const val KEY_SYNC_META = "rule_sync_meta"

    fun getRules(context: Context): Map<String, ChatFolderRule> {
        val userId = currentUserId(context) ?: return emptyMap()
        val raw = userScopedPrefs(context, PREFS_NAME)
            .getString(userScopedKey(KEY_RULES, userId), null)
            ?: return emptyMap()
        return ChatFolderRuleJsonPolicy.decodeRules(raw)
    }

    fun setRules(context: Context, rules: Map<String, ChatFolderRule>) {
        val userId = currentUserId(context) ?: return
        userScopedPrefs(context, PREFS_NAME).edit {
            if (rules.isEmpty()) {
                remove(userScopedKey(KEY_RULES, userId))
            } else {
                putString(
                    userScopedKey(KEY_RULES, userId),
                    ChatFolderRuleJsonPolicy.encodeRules(rules),
                )
            }
        }
    }

    fun getSyncMeta(context: Context): Map<String, ChatFolderRuleSyncEntry> {
        val userId = currentUserId(context) ?: return emptyMap()
        val raw = userScopedPrefs(context, PREFS_NAME)
            .getString(userScopedKey(KEY_SYNC_META, userId), null)
            ?: return emptyMap()
        return ChatFolderRuleJsonPolicy.decodeSyncMeta(raw)
    }

    fun setSyncMeta(context: Context, meta: Map<String, ChatFolderRuleSyncEntry>) {
        val userId = currentUserId(context) ?: return
        userScopedPrefs(context, PREFS_NAME).edit {
            if (meta.isEmpty()) {
                remove(userScopedKey(KEY_SYNC_META, userId))
            } else {
                putString(
                    userScopedKey(KEY_SYNC_META, userId),
                    ChatFolderRuleJsonPolicy.encodeSyncMeta(meta),
                )
            }
        }
    }

    fun clearForUser(context: Context, userId: String) {
        if (userId.isBlank()) return
        userScopedPrefs(context, PREFS_NAME).edit {
            remove(userScopedKey(KEY_RULES, userId))
            remove(userScopedKey(KEY_SYNC_META, userId))
        }
    }
}
