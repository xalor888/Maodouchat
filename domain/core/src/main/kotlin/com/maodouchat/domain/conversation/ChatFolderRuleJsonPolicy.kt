package com.maodouchat.domain.conversation

import org.json.JSONArray
import org.json.JSONObject

object ChatFolderRuleJsonPolicy {
    fun encodeRules(rules: Map<String, ChatFolderRule>): String {
        val root = JSONObject()
        rules.forEach { (folderId, rule) ->
            val cleanId = folderId.trim()
            val normalized = ChatFolderRulePolicy.normalizeRule(rule)
            if (cleanId.isEmpty() || normalized.isEmpty) return@forEach
            root.put(
                cleanId,
                JSONObject()
                    .put("includeDirect", normalized.includeDirect)
                    .put("includeGroups", normalized.includeGroups)
                    .put("includeChannels", normalized.includeChannels)
                    .put("unreadOnly", normalized.unreadOnly)
                    .put("mutedFilter", normalized.mutedFilter.name)
                    .put("keyword", normalized.keyword)
                    .put("excludedChatIds", JSONArray(normalized.excludedChatIds.sorted())),
            )
        }
        return root.toString()
    }

    fun decodeRules(raw: String): Map<String, ChatFolderRule> = runCatching {
        val root = JSONObject(raw)
        buildMap {
            val keys = root.keys()
            while (keys.hasNext()) {
                val folderId = keys.next().trim()
                if (folderId.isEmpty()) continue
                val item = root.optJSONObject(folderId) ?: continue
                val mutedFilter = runCatching {
                    FolderMutedFilter.valueOf(item.optString("mutedFilter", FolderMutedFilter.ANY.name))
                }.getOrDefault(FolderMutedFilter.ANY)
                val excludedArr = item.optJSONArray("excludedChatIds")
                val excluded = buildSet {
                    if (excludedArr != null) {
                        for (index in 0 until excludedArr.length()) {
                            val chatId = excludedArr.optString(index, "").trim()
                            if (chatId.isNotEmpty()) add(chatId)
                        }
                    }
                }
                val normalized = ChatFolderRulePolicy.normalizeRule(
                    ChatFolderRule(
                        includeDirect = item.optBoolean("includeDirect", false),
                        includeGroups = item.optBoolean("includeGroups", false),
                        includeChannels = item.optBoolean("includeChannels", false),
                        unreadOnly = item.optBoolean("unreadOnly", false),
                        mutedFilter = mutedFilter,
                        keyword = item.optString("keyword", ""),
                        excludedChatIds = excluded,
                    ),
                )
                if (!normalized.isEmpty) {
                    put(folderId, normalized)
                }
            }
        }
    }.getOrDefault(emptyMap())
}
