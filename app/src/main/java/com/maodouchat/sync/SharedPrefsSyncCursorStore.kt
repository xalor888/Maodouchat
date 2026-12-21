package com.maodouchat.sync

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.maodouchat.core.realtime.SyncCursorStore
import com.maodouchat.core.session.AccountIsolationPolicy

/**
 * 基于 SharedPreferences 的 [SyncCursorStore] 实现（沿用 `CustomThemeStore` / `PluginRegistryStore` 风格）。
 *
 * 保证本地游标 `lastPts` 单调只增：写入负数或小于等于当前值时忽略，绝不回退。
 * 当传入非空 [userId] 时，键名通过 [AccountIsolationPolicy.preferenceKey] 做账号隔离。
 */
class SharedPrefsSyncCursorStore(
    private val prefs: SharedPreferences,
    userId: String? = null,
) : SyncCursorStore {

    constructor(
        context: Context,
        userId: String? = null,
        prefsName: String = PREFS_NAME,
    ) : this(
        prefs = (context.applicationContext ?: context)
            .getSharedPreferences(prefsName, Context.MODE_PRIVATE),
        userId = userId,
    )

    private val storageKey: String = userId
        ?.trim()
        ?.takeIf(String::isNotEmpty)
        ?.let { AccountIsolationPolicy.preferenceKey(KEY_LAST_PTS, it) }
        ?: KEY_LAST_PTS

    @Synchronized
    override fun read(): Long = prefs.getLong(storageKey, 0L).coerceAtLeast(0L)

    @Synchronized
    override fun write(pts: Long) {
        val candidate = pts.coerceAtLeast(0L)
        if (candidate <= read()) return
        prefs.edit { putLong(storageKey, candidate) }
    }

    companion object {
        const val PREFS_NAME = "user_sync_cursor_prefs"
        const val KEY_LAST_PTS = "last_pts"
    }
}
