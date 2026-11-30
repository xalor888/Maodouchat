package com.maodouchat.ui.screen.settings

import android.content.Context
import androidx.core.content.edit

/**
 * 组件排版工作台的顺序持久化。
 *
 * 此前工作台的 `componentOrder` 只活在 `remember` 里，退出重进就回到默认序——
 * 「保存」按钮只弹了个 Toast，等于没存。这里把顺序写进 SharedPreferences：
 * 进页面读回、保存/重置写回，并对历史脏值做去重 + 补全（新增微件自动落到末尾），
 * 避免旧版本残留的 key 让页面缺项。
 */
internal object WorkbenchOrderPrefs {
    private const val PREFS = "theme_workbench"
    private const val KEY_ORDER = "component_order"
    private const val SEPARATOR = ","

    fun read(context: Context, defaults: List<String>): List<String> {
        val raw = prefs(context).getString(KEY_ORDER, null)?.takeIf { it.isNotBlank() }
            ?: return defaults
        val known = defaults.toSet()
        val stored = raw.split(SEPARATOR)
            .map { it.trim() }
            .filter { it.isNotEmpty() && it in known }
            .distinct()
        if (stored.isEmpty()) return defaults
        // 旧版本存的顺序可能缺项（后来新增的微件）——补到末尾，保证不漏渲染。
        val missing = defaults.filterNot { it in stored }
        return stored + missing
    }

    fun write(context: Context, order: List<String>) {
        val sanitized = order.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        prefs(context).edit { putString(KEY_ORDER, sanitized.joinToString(SEPARATOR)) }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
