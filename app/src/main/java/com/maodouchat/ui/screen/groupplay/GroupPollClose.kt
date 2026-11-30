package com.maodouchat.ui.screen.groupplay

import com.maodouchat.domain.groups.GroupPlayJson

/**
 * PollDto 带 creatorId，但共享的 PollListItem 不含；这里只为本页解析「我创建的」。
 */
internal fun parseClosablePollIds(body: String, currentUserId: String): Set<String> =
    parseClosableIds(body, currentUserId)

/** 与 [parseClosablePollIds] 同构：PkDto 的 `creatorId` 只用于决定「结束 PK」是否可见。 */
internal fun parseClosablePkIds(body: String, currentUserId: String): Set<String> =
    parseClosableIds(body, currentUserId)

/** 列表端点允许对象包装（`{polls:[...]}` / `{pks:[...]}`），统一交给 GroupPlayJson 解包。 */
private fun parseClosableIds(body: String, currentUserId: String): Set<String> {
    if (currentUserId.isBlank()) return emptySet()
    return runCatching {
        val array = org.json.JSONArray(GroupPlayJson.arrayText(body))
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
