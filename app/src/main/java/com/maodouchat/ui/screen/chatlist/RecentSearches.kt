package com.maodouchat.ui.screen.chatlist

import android.content.Context
import androidx.core.content.edit
import com.maodouchat.domain.conversation.RecentSearchHistoryPolicy
import com.maodouchat.session.CurrentSession

/**
 * 最近搜索历史：本机存储，上限 8 条，去重、最新在前。
 *
 * 按当前账号分库：搜索词可能包含私密内容，账号切换后不能让下一个用户看到
 * 上一个账号的搜索历史。
 */
internal object RecentSearches {
    private const val PREFS = "global_search_recent"
    private const val KEY = "queries"

    fun load(context: Context): List<String> {
        val raw = prefs(context)
            .getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) add(arr.getString(i))
            }.filter(String::isNotBlank)
        }.getOrDefault(emptyList())
    }

    fun push(context: Context, query: String): List<String> {
        val updated = RecentSearchHistoryPolicy.push(load(context), query)
        persist(context, updated)
        return updated
    }

    fun clear(context: Context) {
        prefs(context).edit { remove(KEY) }
    }

    private fun persist(context: Context, queries: List<String>) {
        val arr = org.json.JSONArray()
        queries.forEach(arr::put)
        prefs(context)
            .edit { putString(KEY, arr.toString()) }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(
        "$PREFS:${CurrentSession.ownerUserId().ifBlank { "anonymous" }}",
        Context.MODE_PRIVATE
    )
}
