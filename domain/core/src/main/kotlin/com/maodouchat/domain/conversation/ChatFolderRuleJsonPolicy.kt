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
            root.put(cleanId, encodeRuleObject(normalized))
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
                val normalized = decodeRuleObject(item)
                if (!normalized.isEmpty) {
                    put(folderId, normalized)
                }
            }
        }
    }.getOrDefault(emptyMap())

    fun encodeRuleCanonical(rule: ChatFolderRule?): String {
        if (rule == null) return ""
        val normalized = ChatFolderRulePolicy.normalizeRule(rule)
        if (normalized.isEmpty) return ""
        return encodeRuleObject(normalized).toString()
    }

    fun encodeSyncMeta(meta: Map<String, ChatFolderRuleSyncEntry>): String {
        val root = JSONObject()
        meta.forEach { (folderId, entry) ->
            val cleanId = folderId.trim()
            if (cleanId.isEmpty()) return@forEach
            val obj = JSONObject()
                .put("updatedAt", entry.updatedAt.coerceAtLeast(0L))
                .put("dirty", entry.dirty)
                .put("baseUpdatedAt", entry.baseUpdatedAt.coerceAtLeast(0L))
                .put("hasBase", entry.hasBase)
            val normalizedBase = entry.baseRule
                ?.let(ChatFolderRulePolicy::normalizeRule)
                ?.takeUnless(ChatFolderRule::isEmpty)
            if (normalizedBase != null) {
                obj.put("baseRule", encodeRuleObject(normalizedBase))
            }
            root.put(cleanId, obj)
        }
        return root.toString()
    }

    fun decodeSyncMeta(raw: String): Map<String, ChatFolderRuleSyncEntry> = runCatching {
        val root = JSONObject(raw)
        buildMap {
            val keys = root.keys()
            while (keys.hasNext()) {
                val folderId = keys.next().trim()
                if (folderId.isEmpty()) continue
                val item = root.optJSONObject(folderId) ?: continue
                val baseRule = item.optJSONObject("baseRule")
                    ?.let(::decodeRuleObject)
                    ?.takeUnless(ChatFolderRule::isEmpty)
                val baseUpdatedAt = item.optLong("baseUpdatedAt", 0L).coerceAtLeast(0L)
                put(
                    folderId,
                    ChatFolderRuleSyncEntry(
                        updatedAt = item.optLong("updatedAt", 0L).coerceAtLeast(0L),
                        dirty = item.optBoolean("dirty", false),
                        baseRule = baseRule,
                        baseUpdatedAt = baseUpdatedAt,
                        hasBase = item.optBoolean("hasBase", baseUpdatedAt > 0L || baseRule != null),
                    ),
                )
            }
        }
    }.getOrDefault(emptyMap())

    private fun encodeRuleObject(normalized: ChatFolderRule): JSONObject =
        JSONObject()
            .put("includeDirect", normalized.includeDirect)
            .put("includeGroups", normalized.includeGroups)
            .put("includeChannels", normalized.includeChannels)
            .put("unreadOnly", normalized.unreadOnly)
            .put("mutedFilter", normalized.mutedFilter.name)
            .put("keyword", normalized.keyword)
            .put("excludedChatIds", JSONArray(normalized.excludedChatIds.sorted()))

    private fun decodeRuleObject(item: JSONObject): ChatFolderRule {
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
        return ChatFolderRulePolicy.normalizeRule(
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
    }
}
