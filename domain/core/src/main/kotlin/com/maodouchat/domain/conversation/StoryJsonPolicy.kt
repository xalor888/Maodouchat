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
            if (story.reactionCount != null && story.reactionCount >= 0) {
                item.put("reactionCount", story.reactionCount)
            }
            val normalizedReaction = StoryPolicy.normalizeReaction(story.myReaction)
            if (normalizedReaction != null) {
                item.put("myReaction", normalizedReaction)
            }
            if (!story.imageUrl.isNullOrBlank()) {
                item.put("mediaType", StoryMediaType.IMAGE.name)
                item.put("imageUrl", story.imageUrl)
                val width = story.mediaWidth
                val height = story.mediaHeight
                if (width != null && height != null && width > 0 && height > 0) {
                    item.put("mediaWidth", width)
                    item.put("mediaHeight", height)
                }
            } else if (!story.voiceUrl.isNullOrBlank()) {
                item.put("mediaType", StoryMediaType.VOICE.name)
                item.put("voiceUrl", story.voiceUrl)
                val durationMs = story.mediaDurationMs
                if (durationMs != null && durationMs > 0L) {
                    item.put("mediaDurationMs", durationMs)
                }
            } else if (!story.videoUrl.isNullOrBlank()) {
                item.put("mediaType", StoryMediaType.VIDEO.name)
                item.put("videoUrl", story.videoUrl)
                val width = story.mediaWidth
                val height = story.mediaHeight
                if (width != null && height != null && width > 0 && height > 0) {
                    item.put("mediaWidth", width)
                    item.put("mediaHeight", height)
                }
                val durationMs = story.mediaDurationMs
                if (durationMs != null && durationMs > 0L) {
                    item.put("mediaDurationMs", durationMs)
                }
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
                    val imageUrl = StoryPolicy.normalizeImageUrl(
                        if (item.has("imageUrl") && !item.isNull("imageUrl")) {
                            item.optString("imageUrl", "")
                        } else {
                            null
                        },
                    )
                    val voiceUrl = StoryPolicy.normalizeVoiceUrl(
                        if (item.has("voiceUrl") && !item.isNull("voiceUrl")) {
                            item.optString("voiceUrl", "")
                        } else {
                            null
                        },
                    )
                    val videoUrl = StoryPolicy.normalizeVideoUrl(
                        if (item.has("videoUrl") && !item.isNull("videoUrl")) {
                            item.optString("videoUrl", "")
                        } else {
                            null
                        },
                    )
                    if (
                        id.isEmpty() ||
                        authorId.isEmpty() ||
                        (text.isBlank() && imageUrl == null && voiceUrl == null && videoUrl == null)
                    ) {
                        continue
                    }
                    val rawMediaType = if (item.has("mediaType") && !item.isNull("mediaType")) {
                        item.optString("mediaType", "").trim().uppercase()
                    } else {
                        ""
                    }
                    val preferredType = StoryMediaType.entries.firstOrNull { it.name == rawMediaType }
                    val mediaType = StoryPolicy.resolveExclusiveMediaType(
                        preferred = preferredType,
                        hasImage = imageUrl != null,
                        hasVoice = voiceUrl != null,
                        hasVideo = videoUrl != null,
                    )
                    val resolvedImageUrl = if (mediaType == StoryMediaType.IMAGE) imageUrl else null
                    val resolvedVoiceUrl = if (mediaType == StoryMediaType.VOICE) voiceUrl else null
                    val resolvedVideoUrl = if (mediaType == StoryMediaType.VIDEO) videoUrl else null
                    val rawWidth = if (item.has("mediaWidth") && !item.isNull("mediaWidth")) {
                        item.optInt("mediaWidth", 0)
                    } else {
                        0
                    }
                    val rawHeight = if (item.has("mediaHeight") && !item.isNull("mediaHeight")) {
                        item.optInt("mediaHeight", 0)
                    } else {
                        0
                    }
                    val hasValidDimensions = (resolvedImageUrl != null || resolvedVideoUrl != null) &&
                        rawWidth > 0 &&
                        rawHeight > 0
                    val rawDurationMs = if (item.has("mediaDurationMs") && !item.isNull("mediaDurationMs")) {
                        item.optLong("mediaDurationMs", 0L)
                    } else {
                        0L
                    }
                    val durationMs = when (mediaType) {
                        StoryMediaType.VOICE -> rawDurationMs.takeIf { it in 1L..StoryPolicy.MAX_VOICE_DURATION_MS }
                        StoryMediaType.VIDEO -> rawDurationMs.takeIf { it in 1L..StoryPolicy.MAX_VIDEO_DURATION_MS }
                        StoryMediaType.IMAGE,
                        null -> null
                    }
                    val privacyName = item.optString("privacy", StoryPrivacy.CONTACTS.name)
                    val privacy = StoryPrivacy.entries.firstOrNull { it.name == privacyName }
                        ?: StoryPrivacy.CONTACTS
                    val avatar = item.optString("authorAvatar", "").trim().takeIf { it.isNotEmpty() }
                    val viewCount = if (item.has("viewCount") && !item.isNull("viewCount")) {
                        item.optInt("viewCount", -1).takeIf { it >= 0 }
                    } else {
                        null
                    }
                    val reactionCount = if (item.has("reactionCount") && !item.isNull("reactionCount")) {
                        item.optInt("reactionCount", -1).takeIf { it >= 0 }
                    } else {
                        null
                    }
                    val myReaction = if (item.has("myReaction") && !item.isNull("myReaction")) {
                        StoryPolicy.normalizeReaction(item.optString("myReaction", ""))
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
                            mediaType = mediaType,
                            imageUrl = resolvedImageUrl,
                            mediaWidth = if (hasValidDimensions) rawWidth else null,
                            mediaHeight = if (hasValidDimensions) rawHeight else null,
                            voiceUrl = resolvedVoiceUrl,
                            videoUrl = resolvedVideoUrl,
                            mediaDurationMs = durationMs,
                            reactionCount = reactionCount,
                            myReaction = myReaction,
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
