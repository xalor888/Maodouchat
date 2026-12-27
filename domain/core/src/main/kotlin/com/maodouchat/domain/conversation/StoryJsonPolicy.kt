package com.maodouchat.domain.conversation

import org.json.JSONArray
import org.json.JSONObject

object StoryJsonPolicy {
    fun encode(data: StoryStoreData, nowMs: Long? = null): String {
        val normalized = StoryPolicy.normalizeData(data, nowMs)
        val storiesArray = JSONArray()
        for (story in normalized.stories) {
            val item = JSONObject()
                .put("id", story.id)
                .put("authorId", story.authorId)
                .put("authorName", story.authorName)
                .put("text", story.text)
                .put("caption", story.caption)
                .put("backgroundPresetId", story.backgroundPresetId)
                .put("privacy", story.privacy.name)
                .put("createdAtMs", story.createdAtMs)
                .put("expiresAtMs", story.expiresAtMs)
            if (!story.authorAvatar.isNullOrBlank()) {
                item.put("authorAvatar", story.authorAvatar)
            }
            if (story.viewCount != null && story.viewCount >= 0) {
                item.put("viewCount", story.viewCount)
            }
            storiesArray.put(item)
        }
        val viewedArray = JSONArray()
        for (storyId in normalized.viewedStoryIds) {
            viewedArray.put(storyId)
        }
        return JSONObject()
            .put("stories", storiesArray)
            .put("viewedStoryIds", viewedArray)
            .toString()
    }

    fun decode(raw: String, nowMs: Long? = null): StoryStoreData = runCatching {
        val root = JSONObject(raw)
        val storiesArray = root.optJSONArray("stories")
        val stories = buildList {
            if (storiesArray != null) {
                for (index in 0 until storiesArray.length()) {
                    val item = storiesArray.optJSONObject(index) ?: continue
                    val id = item.optString("id", "").trim()
                    val authorId = item.optString("authorId", "").trim()
                    val text = item.optString("text", "")
                    if (id.isEmpty() || authorId.isEmpty() || text.isBlank()) continue
                    val privacyName = item.optString("privacy", StoryPrivacy.CONTACTS.name)
                    val privacy = StoryPrivacy.entries.firstOrNull { it.name == privacyName }
                        ?: StoryPrivacy.CONTACTS
                    val avatar = item.optString("authorAvatar", "").trim().takeIf { it.isNotEmpty() }
                    val viewCount = if (item.has("viewCount") && !item.isNull("viewCount")) {
                        item.optInt("viewCount", -1).takeIf { it >= 0 }
                    } else {
                        null
                    }
                    add(
                        Story(
                            id = id,
                            authorId = authorId,
                            authorName = item.optString("authorName", authorId),
                            authorAvatar = avatar,
                            text = text,
                            caption = item.optString("caption", ""),
                            backgroundPresetId = item.optString(
                                "backgroundPresetId",
                                StoryBackgroundPreset.OCEAN.id,
                            ),
                            privacy = privacy,
                            createdAtMs = item.optLong("createdAtMs", 0L),
                            expiresAtMs = item.optLong("expiresAtMs", 0L),
                            viewCount = viewCount,
                        ),
                    )
                }
            }
        }
        val viewedArray = root.optJSONArray("viewedStoryIds")
        val viewedIds = LinkedHashSet<String>()
        if (viewedArray != null) {
            for (index in 0 until viewedArray.length()) {
                val storyId = viewedArray.optString(index, "").trim()
                if (storyId.isNotEmpty()) {
                    viewedIds.add(storyId)
                }
            }
        }
        StoryPolicy.normalizeData(
            StoryStoreData(
                stories = stories,
                viewedStoryIds = viewedIds,
            ),
            nowMs = nowMs,
        )
    }.getOrDefault(StoryStoreData())
}
