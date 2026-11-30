package com.maodouchat.ui.screen.groupplay

/**
 * PollDto 带 creatorId，但共享的 PollListItem 不含；这里只为本页解析「我创建的」。
 */
internal fun parseClosablePollIds(body: String, currentUserId: String): Set<String> {
    if (currentUserId.isBlank()) return emptySet()
    return runCatching {
        val array = org.json.JSONArray(body)
        buildSet {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                if (item.optString("creatorId") == currentUserId) {
                    item.optString("id").takeIf(String::isNotBlank)?.let(::add)
                }
            }
        }
    }.getOrDefault(emptySet())
}
