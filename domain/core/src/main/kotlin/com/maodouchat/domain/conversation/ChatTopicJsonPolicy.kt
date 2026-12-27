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
        val metaObject = JSONObject()
        for ((messageId, meta) in normalized.messageMetaById) {
            metaObject.put(
                messageId,
                JSONObject()
                    .put("senderUserId", meta.senderUserId)
                    .put("serverTimestampMs", meta.serverTimestampMs),
            )
        }
        val readStatesObject = JSONObject()
        for ((topicId, state) in normalized.readStates) {
            val item = JSONObject()
                .put("topicId", state.topicId)
                .put("lastReadTimestampMs", state.lastReadTimestampMs)
                .put("markedUnread", state.markedUnread)
                .put("updatedAtMs", state.updatedAtMs)
            if (!state.lastReadMessageId.isNullOrBlank()) {
                item.put("lastReadMessageId", state.lastReadMessageId)
            }
            if (state.unreadCount != null) {
                item.put("unreadCount", state.unreadCount)
            }
            if (!state.firstUnreadMessageId.isNullOrBlank()) {
                item.put("firstUnreadMessageId", state.firstUnreadMessageId)
            }
            readStatesObject.put(topicId, item)
        }
        return JSONObject()
            .put("topics", topicsArray)
            .put("messageTopicIds", assignmentsObject)
            .put("messageMetaById", metaObject)
            .put("readStates", readStatesObject)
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
        val metaObject = root.optJSONObject("messageMetaById")
        val metaById = LinkedHashMap<String, ChatTopicMessageMeta>()
        if (metaObject != null) {
            val keys = metaObject.keys()
            while (keys.hasNext()) {
                val messageId = keys.next().trim()
                val item = metaObject.optJSONObject(messageId) ?: continue
                metaById[messageId] = ChatTopicMessageMeta(
                    senderUserId = item.optString("senderUserId", "").trim(),
                    serverTimestampMs = item.optLong("serverTimestampMs", 0L),
                )
            }
        }
        val readStatesObject = root.optJSONObject("readStates")
        val readStates = LinkedHashMap<String, ChatTopicReadState>()
        if (readStatesObject != null) {
            val keys = readStatesObject.keys()
            while (keys.hasNext()) {
                val topicId = keys.next().trim()
                val item = readStatesObject.optJSONObject(topicId) ?: continue
                val lastReadMessageId = if (item.has("lastReadMessageId") && !item.isNull("lastReadMessageId")) {
                    item.optString("lastReadMessageId", "").trim().takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                val unreadCount = if (item.has("unreadCount") && !item.isNull("unreadCount")) {
                    item.optInt("unreadCount", 0).coerceAtLeast(0)
                } else {
                    null
                }
                val firstUnreadMessageId = if (item.has("firstUnreadMessageId") && !item.isNull("firstUnreadMessageId")) {
                    item.optString("firstUnreadMessageId", "").trim().takeIf { it.isNotEmpty() }
                } else {
                    null
                }
                readStates[topicId] = ChatTopicReadState(
                    topicId = item.optString("topicId", topicId).trim().ifEmpty { topicId },
                    lastReadMessageId = lastReadMessageId,
                    lastReadTimestampMs = item.optLong("lastReadTimestampMs", 0L),
                    markedUnread = item.optBoolean("markedUnread", false),
                    unreadCount = unreadCount,
                    firstUnreadMessageId = firstUnreadMessageId,
                    updatedAtMs = item.optLong("updatedAtMs", 0L),
                )
            }
        }
        ChatTopicPolicy.normalizeData(
            ChatTopicStoreData(
                topics = topics,
                messageTopicIds = assignments,
                messageMetaById = metaById,
                readStates = readStates,
            ),
        )
    }.getOrDefault(ChatTopicStoreData())
}
