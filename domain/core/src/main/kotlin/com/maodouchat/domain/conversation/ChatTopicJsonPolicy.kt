package com.maodouchat.domain.conversation

import org.json.JSONArray
import org.json.JSONObject

object ChatTopicJsonPolicy {
    fun encodeChatData(data: ChatTopicStoreData): String {
        val normalized = ChatTopicPolicy.normalizeData(data)
        val topicsArray = JSONArray()
        for (topic in normalized.topics) {
            topicsArray.put(
                JSONObject()
                    .put("id", topic.id)
                    .put("title", topic.title)
                    .put("iconEmoji", topic.iconEmoji)
                    .put("isPinned", topic.isPinned)
                    .put("isClosed", topic.isClosed)
                    .put("createdAtMs", topic.createdAtMs)
                    .put("updatedAtMs", topic.updatedAtMs),
            )
        }
        val assignmentsObject = JSONObject()
        for ((messageId, topicId) in normalized.messageTopicIds) {
            assignmentsObject.put(messageId, topicId)
        }
        return JSONObject()
            .put("topics", topicsArray)
            .put("messageTopicIds", assignmentsObject)
            .toString()
    }

    fun decodeChatData(raw: String): ChatTopicStoreData = runCatching {
        val root = JSONObject(raw)
        val topicsArray = root.optJSONArray("topics")
        val topics = buildList {
            if (topicsArray != null) {
                for (index in 0 until topicsArray.length()) {
                    val item = topicsArray.optJSONObject(index) ?: continue
                    val id = item.optString("id", "").trim()
                    val title = item.optString("title", "").trim()
                    if (id.isEmpty() || title.isEmpty()) continue
                    add(
                        ChatTopic(
                            id = id,
                            title = title,
                            iconEmoji = item.optString("iconEmoji", ChatTopicPolicy.DEFAULT_ICON_EMOJI),
                            isPinned = item.optBoolean("isPinned", false),
                            isClosed = item.optBoolean("isClosed", false),
                            createdAtMs = item.optLong("createdAtMs", 0L),
                            updatedAtMs = item.optLong("updatedAtMs", 0L),
                        ),
                    )
                }
            }
        }
        val assignmentsObject = root.optJSONObject("messageTopicIds")
        val assignments = LinkedHashMap<String, String>()
        if (assignmentsObject != null) {
            val keys = assignmentsObject.keys()
            while (keys.hasNext()) {
                val messageId = keys.next().trim()
                val topicId = assignmentsObject.optString(messageId, "").trim()
                if (messageId.isNotEmpty() && topicId.isNotEmpty()) {
                    assignments[messageId] = topicId
                }
            }
        }
        ChatTopicPolicy.normalizeData(
            ChatTopicStoreData(
                topics = topics,
                messageTopicIds = assignments,
            ),
        )
    }.getOrDefault(ChatTopicStoreData())
}
