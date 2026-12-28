package com.maodouchat.domain.conversation

object StoryPolicy {
    const val MINUTE_MS = 60_000L
    const val HOUR_MS = 60L * MINUTE_MS
    const val DEFAULT_TTL_HOURS = 24
    const val DEFAULT_TTL_MS = DEFAULT_TTL_HOURS * HOUR_MS
    const val MAX_TEXT_LENGTH = 200
    const val MAX_CAPTION_LENGTH = 120
    const val MAX_AUTHOR_NAME_LENGTH = 64
    const val MAX_IMAGE_URL_LENGTH = 512
    const val MAX_VOICE_URL_LENGTH = 512
    const val MAX_VIDEO_URL_LENGTH = 512
    const val MAX_UPLOAD_IMAGE_DIMENSION = 1_080
    const val UPLOAD_IMAGE_QUALITY = 80
    const val MIN_VOICE_DURATION_MS = 500L
    const val MAX_VOICE_DURATION_MS = 30_000L
    const val MAX_VOICE_BYTES = 1_500_000
    const val MAX_BASE64_VOICE_CHARS = 2_000_000
    const val MIN_VIDEO_DURATION_MS = 500L
    const val MAX_VIDEO_DURATION_MS = 30_000L
    const val MAX_VIDEO_BYTES = 8_000_000
    const val MAX_VIDEO_DIMENSION = 3_840
    const val MAX_VIDEO_PIXELS = 3_840L * 2_160L
    const val MAX_STORIES_PER_AUTHOR = 20
    const val MAX_TOTAL_STORIES = 200
    const val MAX_VIEWED_IDS = 500
    const val MAX_REACTION_LENGTH = 16
    const val MAX_VIEWERS_LIST_LIMIT = 100
    const val AUTO_ADVANCE_DURATION_MS = 5_000L

    val TTL_HOUR_PRESETS: List<Int> = listOf(6, 12, 24, 48)
    val QUICK_REACTIONS: List<String> = listOf("❤️", "👍", "😂", "😮", "😢", "🔥")
    private val QUICK_REACTION_SET: Set<String> = QUICK_REACTIONS.toSet()

    private val HORIZONTAL_SPACES = Regex("[ \\t\\r]+")
    private val EXCESS_NEWLINES = Regex("\\n{3,}")
    private val ALL_WHITESPACE = Regex("\\s+")

    fun normalizeText(raw: String): String =
        raw.replace("\r\n", "\n")
            .replace(HORIZONTAL_SPACES, " ")
            .lines()
            .joinToString("\n") { it.trim() }
            .replace(EXCESS_NEWLINES, "\n\n")
            .trim()

    fun normalizeCaption(raw: String): String =
        raw.replace(ALL_WHITESPACE, " ").trim()

    fun normalizeImageUrl(raw: String?): String? {
        return normalizeMediaUrl(raw, MAX_IMAGE_URL_LENGTH)
    }

    fun normalizeVoiceUrl(raw: String?): String? {
        return normalizeMediaUrl(raw, MAX_VOICE_URL_LENGTH)
    }

    fun normalizeVideoUrl(raw: String?): String? {
        return normalizeMediaUrl(raw, MAX_VIDEO_URL_LENGTH)
    }

    fun normalizeVoiceDurationMs(raw: Long?): Long? {
        if (raw == null) return null
        return raw.takeIf { it in MIN_VOICE_DURATION_MS..MAX_VOICE_DURATION_MS }
    }

    fun normalizeVideoDurationMs(raw: Long?): Long? {
        if (raw == null) return null
        return raw.takeIf { it in MIN_VIDEO_DURATION_MS..MAX_VIDEO_DURATION_MS }
    }

    private fun normalizeMediaUrl(raw: String?, maxLength: Int): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > maxLength) return null
        if (trimmed.any { it.isWhitespace() || it.code < 0x20 }) return null
        val lower = trimmed.lowercase()
        return trimmed.takeIf { lower.startsWith("https://") || lower.startsWith("http://") }
    }

    fun normalizeReaction(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > MAX_REACTION_LENGTH) return null
        return trimmed.takeIf { it in QUICK_REACTION_SET }
    }

    fun isExpired(story: Story, nowMs: Long): Boolean = story.expiresAtMs <= nowMs

    fun remainingMinutesCeil(story: Story, nowMs: Long): Int {
        val remainingMs = story.expiresAtMs - nowMs
        if (remainingMs <= 0L) return 0
        return ((remainingMs + MINUTE_MS - 1L) / MINUTE_MS).toInt()
    }

    fun remainingHoursCeil(story: Story, nowMs: Long): Int {
        val remainingMs = story.expiresAtMs - nowMs
        if (remainingMs <= 0L) return 0
        return ((remainingMs + HOUR_MS - 1L) / HOUR_MS).toInt()
    }

    fun normalizeData(data: StoryStoreData, nowMs: Long? = null): StoryStoreData {
        val sortedCandidates = data.stories.sortedWith(
            compareByDescending<Story> { it.createdAtMs }
                .thenBy { it.id },
        )
        val keptById = LinkedHashMap<String, Story>()
        val perAuthorCount = HashMap<String, Int>()

        for (story in sortedCandidates) {
            val cleanId = story.id.trim()
            val cleanAuthorId = story.authorId.trim()
            val cleanText = normalizeText(story.text)
            val normalizedImageUrl = normalizeImageUrl(story.imageUrl)
            val normalizedVoiceUrl = normalizeVoiceUrl(story.voiceUrl)
            val normalizedVideoUrl = normalizeVideoUrl(story.videoUrl)
            val resolvedMediaType = resolveExclusiveMediaType(
                preferred = story.mediaType,
                hasImage = normalizedImageUrl != null,
                hasVoice = normalizedVoiceUrl != null,
                hasVideo = normalizedVideoUrl != null,
            )
            val cleanImageUrl = if (resolvedMediaType == StoryMediaType.IMAGE) normalizedImageUrl else null
            val cleanVoiceUrl = if (resolvedMediaType == StoryMediaType.VOICE) normalizedVoiceUrl else null
            val cleanVideoUrl = if (resolvedMediaType == StoryMediaType.VIDEO) normalizedVideoUrl else null
            if (
                cleanId.isEmpty() ||
                cleanAuthorId.isEmpty() ||
                (
                    cleanText.isEmpty() &&
                        cleanImageUrl == null &&
                        cleanVoiceUrl == null &&
                        cleanVideoUrl == null
                )
            ) {
                continue
            }
            if (cleanId in keptById) continue
            if (nowMs != null && isExpired(story, nowMs)) continue
            val authorCount = perAuthorCount[cleanAuthorId] ?: 0
            if (authorCount >= MAX_STORIES_PER_AUTHOR) continue
            val cleanName = normalizeCaption(story.authorName)
                .take(MAX_AUTHOR_NAME_LENGTH)
                .ifEmpty { cleanAuthorId.take(MAX_AUTHOR_NAME_LENGTH) }
            val cleanAvatar = story.authorAvatar?.trim()?.takeIf { it.isNotEmpty() }
            val cleanCaption = normalizeCaption(story.caption).take(MAX_CAPTION_LENGTH)
            val normalizedPreset = StoryBackgroundPreset.fromId(story.backgroundPresetId).id
            val hasValidDimensions = (cleanImageUrl != null || cleanVideoUrl != null) &&
                (story.mediaWidth ?: 0) > 0 &&
                (story.mediaHeight ?: 0) > 0
            val cleanDurationMs = when (resolvedMediaType) {
                StoryMediaType.VOICE ->
                    story.mediaDurationMs?.takeIf { it in 1L..MAX_VOICE_DURATION_MS }
                StoryMediaType.VIDEO ->
                    story.mediaDurationMs?.takeIf { it in 1L..MAX_VIDEO_DURATION_MS }
                StoryMediaType.IMAGE,
                null -> null
            }
            keptById[cleanId] = story.copy(
                id = cleanId,
                authorId = cleanAuthorId,
                authorName = cleanName,
                authorAvatar = cleanAvatar,
                text = cleanText.take(MAX_TEXT_LENGTH),
                caption = cleanCaption,
                backgroundPresetId = normalizedPreset,
                viewCount = story.viewCount?.coerceAtLeast(0),
                mediaType = resolvedMediaType,
                imageUrl = cleanImageUrl,
                mediaWidth = if (hasValidDimensions) story.mediaWidth else null,
                mediaHeight = if (hasValidDimensions) story.mediaHeight else null,
                voiceUrl = cleanVoiceUrl,
                videoUrl = cleanVideoUrl,
                mediaDurationMs = cleanDurationMs,
                reactionCount = story.reactionCount?.coerceAtLeast(0),
                myReaction = normalizeReaction(story.myReaction),
            )
            perAuthorCount[cleanAuthorId] = authorCount + 1
            if (keptById.size >= MAX_TOTAL_STORIES) break
        }

        val validIds = keptById.keys
        val filteredViewed = data.viewedStoryIds
            .map { it.trim() }
            .filter { it.isNotEmpty() && it in validIds }
        val boundedViewed = if (filteredViewed.size > MAX_VIEWED_IDS) {
            filteredViewed.takeLast(MAX_VIEWED_IDS).toSet()
        } else {
            filteredViewed.toSet()
        }
        val orderedStories = keptById.values.sortedWith(
            compareBy<Story> { it.createdAtMs }
                .thenBy { it.id },
        )
        return StoryStoreData(
            stories = orderedStories,
            viewedStoryIds = boundedViewed,
        )
    }

    fun canView(
        story: Story,
        viewerId: String,
        nowMs: Long,
        contactIds: Set<String> = emptySet(),
        closeFriendIds: Set<String> = emptySet(),
    ): Boolean {
        if (isExpired(story, nowMs)) return false
        val cleanViewer = viewerId.trim()
        if (cleanViewer.isNotEmpty() && story.authorId == cleanViewer) return true
        return when (story.privacy) {
            StoryPrivacy.EVERYONE -> true
            StoryPrivacy.CONTACTS -> story.authorId in contactIds
            StoryPrivacy.CLOSE_FRIENDS -> story.authorId in closeFriendIds
            StoryPrivacy.ONLY_ME -> false
        }
    }

    fun canReact(
        story: Story,
        actorId: String,
        nowMs: Long,
        contactIds: Set<String> = emptySet(),
        closeFriendIds: Set<String> = emptySet(),
    ): Boolean {
        val cleanActor = actorId.trim()
        if (cleanActor.isEmpty() || story.authorId == cleanActor) return false
        return canView(story, cleanActor, nowMs, contactIds, closeFriendIds)
    }

    fun publishStory(
        data: StoryStoreData,
        authorId: String,
        authorName: String,
        authorAvatar: String? = null,
        text: String,
        caption: String = "",
        backgroundPresetId: String = StoryBackgroundPreset.OCEAN.id,
        privacy: StoryPrivacy = StoryPrivacy.CONTACTS,
        ttlHours: Int = DEFAULT_TTL_HOURS,
        nowMs: Long,
        idGenerator: () -> String,
        imageUrl: String? = null,
        mediaWidth: Int? = null,
        mediaHeight: Int? = null,
        voiceUrl: String? = null,
        mediaDurationMs: Long? = null,
        videoUrl: String? = null,
    ): StoryMutationResult {
        val cleanData = normalizeData(data, nowMs)
        val cleanAuthorId = authorId.trim()
        if (cleanAuthorId.isEmpty()) {
            return StoryMutationResult(cleanData, error = StoryValidationError.FORBIDDEN)
        }
        val rawImageUrl = imageUrl?.trim()?.takeIf { it.isNotEmpty() }
        val rawVoiceUrl = voiceUrl?.trim()?.takeIf { it.isNotEmpty() }
        val rawVideoUrl = videoUrl?.trim()?.takeIf { it.isNotEmpty() }
        if (rawVideoUrl != null && (rawImageUrl != null || rawVoiceUrl != null)) {
            return StoryMutationResult(cleanData, error = StoryValidationError.INVALID_VIDEO)
        }
        if (rawImageUrl != null && rawVoiceUrl != null) {
            return StoryMutationResult(cleanData, error = StoryValidationError.INVALID_VOICE)
        }
        val cleanImageUrl = rawImageUrl?.let(::normalizeImageUrl)
        if (rawImageUrl != null && cleanImageUrl == null) {
            return StoryMutationResult(cleanData, error = StoryValidationError.INVALID_IMAGE)
        }
        val cleanVoiceUrl = rawVoiceUrl?.let(::normalizeVoiceUrl)
        if (rawVoiceUrl != null && cleanVoiceUrl == null) {
            return StoryMutationResult(cleanData, error = StoryValidationError.INVALID_VOICE)
        }
        val cleanVideoUrl = rawVideoUrl?.let(::normalizeVideoUrl)
        if (rawVideoUrl != null && cleanVideoUrl == null) {
            return StoryMutationResult(cleanData, error = StoryValidationError.INVALID_VIDEO)
        }
        val cleanDurationMs = when {
            cleanVoiceUrl != null -> normalizeVoiceDurationMs(mediaDurationMs)
                ?: return StoryMutationResult(cleanData, error = StoryValidationError.INVALID_VOICE)
            cleanVideoUrl != null -> normalizeVideoDurationMs(mediaDurationMs)
                ?: return StoryMutationResult(cleanData, error = StoryValidationError.INVALID_VIDEO)
            else -> null
        }
        val cleanText = normalizeText(text)
        if (
            cleanText.isEmpty() &&
            cleanImageUrl == null &&
            cleanVoiceUrl == null &&
            cleanVideoUrl == null
        ) {
            return StoryMutationResult(cleanData, error = StoryValidationError.BLANK_TEXT)
        }
        if (cleanText.length > MAX_TEXT_LENGTH) {
            return StoryMutationResult(cleanData, error = StoryValidationError.TEXT_TOO_LONG)
        }
        val cleanCaption = normalizeCaption(caption)
        if (cleanCaption.length > MAX_CAPTION_LENGTH) {
            return StoryMutationResult(cleanData, error = StoryValidationError.CAPTION_TOO_LONG)
        }
        if (ttlHours !in TTL_HOUR_PRESETS) {
            return StoryMutationResult(cleanData, error = StoryValidationError.INVALID_EXPIRY)
        }
        val activeOwnCount = cleanData.stories.count { it.authorId == cleanAuthorId }
        if (activeOwnCount >= MAX_STORIES_PER_AUTHOR) {
            return StoryMutationResult(cleanData, error = StoryValidationError.LIMIT_REACHED)
        }

        val existingIds = cleanData.stories.mapTo(HashSet()) { it.id }
        val baseId = idGenerator().trim().ifEmpty { "story_$nowMs" }
        val uniqueId = generateUniqueId(baseId, existingIds)
        val cleanName = normalizeCaption(authorName)
            .take(MAX_AUTHOR_NAME_LENGTH)
            .ifEmpty { cleanAuthorId.take(MAX_AUTHOR_NAME_LENGTH) }
        val hasValidDimensions = (cleanImageUrl != null || cleanVideoUrl != null) &&
            (mediaWidth ?: 0) > 0 &&
            (mediaHeight ?: 0) > 0
        val resolvedMediaType = when {
            cleanVideoUrl != null -> StoryMediaType.VIDEO
            cleanVoiceUrl != null -> StoryMediaType.VOICE
            cleanImageUrl != null -> StoryMediaType.IMAGE
            else -> null
        }
        val created = Story(
            id = uniqueId,
            authorId = cleanAuthorId,
            authorName = cleanName,
            authorAvatar = authorAvatar?.trim()?.takeIf { it.isNotEmpty() },
            text = cleanText,
            caption = cleanCaption,
            backgroundPresetId = StoryBackgroundPreset.fromId(backgroundPresetId).id,
            privacy = privacy,
            createdAtMs = nowMs,
            expiresAtMs = nowMs + ttlHours * HOUR_MS,
            mediaType = resolvedMediaType,
            imageUrl = cleanImageUrl,
            mediaWidth = if (hasValidDimensions) mediaWidth else null,
            mediaHeight = if (hasValidDimensions) mediaHeight else null,
            voiceUrl = cleanVoiceUrl,
            videoUrl = cleanVideoUrl,
            mediaDurationMs = cleanDurationMs,
        )
        val updatedData = normalizeData(
            cleanData.copy(stories = cleanData.stories + created),
            nowMs = nowMs,
        )
        return StoryMutationResult(data = updatedData, story = created)
    }

    fun deleteStory(
        data: StoryStoreData,
        storyId: String,
        actorId: String,
        nowMs: Long,
    ): StoryMutationResult {
        val cleanData = normalizeData(data, nowMs)
        val target = cleanData.stories.firstOrNull { it.id == storyId }
            ?: return StoryMutationResult(cleanData, error = StoryValidationError.NOT_FOUND)
        if (target.authorId != actorId.trim()) {
            return StoryMutationResult(cleanData, error = StoryValidationError.FORBIDDEN)
        }
        val updated = cleanData.copy(
            stories = cleanData.stories.filterNot { it.id == storyId },
            viewedStoryIds = cleanData.viewedStoryIds - storyId,
        )
        return StoryMutationResult(data = updated, story = target)
    }

    fun updatePrivacy(
        data: StoryStoreData,
        storyId: String,
        actorId: String,
        privacy: StoryPrivacy,
        nowMs: Long,
    ): StoryMutationResult {
        val cleanData = normalizeData(data, nowMs)
        val target = cleanData.stories.firstOrNull { it.id == storyId }
            ?: return StoryMutationResult(cleanData, error = StoryValidationError.NOT_FOUND)
        if (target.authorId != actorId.trim()) {
            return StoryMutationResult(cleanData, error = StoryValidationError.FORBIDDEN)
        }
        val updatedStory = target.copy(privacy = privacy)
        val updated = cleanData.copy(
            stories = cleanData.stories.map { if (it.id == storyId) updatedStory else it },
        )
        return StoryMutationResult(data = updated, story = updatedStory)
    }

    fun markViewed(
        data: StoryStoreData,
        storyId: String,
        nowMs: Long,
    ): StoryStoreData {
        val cleanData = normalizeData(data, nowMs)
        if (cleanData.stories.none { it.id == storyId }) return cleanData
        if (storyId in cleanData.viewedStoryIds) return cleanData
        return normalizeData(
            cleanData.copy(viewedStoryIds = cleanData.viewedStoryIds + storyId),
            nowMs = nowMs,
        )
    }

    fun updateMyReaction(
        data: StoryStoreData,
        storyId: String,
        actorId: String,
        reaction: String?,
        nowMs: Long,
    ): StoryMutationResult {
        val cleanData = normalizeData(data, nowMs)
        val target = cleanData.stories.firstOrNull { it.id == storyId }
            ?: return StoryMutationResult(cleanData, error = StoryValidationError.NOT_FOUND)
        val cleanActor = actorId.trim()
        if (cleanActor.isEmpty() || target.authorId == cleanActor) {
            return StoryMutationResult(cleanData, error = StoryValidationError.FORBIDDEN)
        }
        val normalizedReaction = if (reaction == null) {
            null
        } else {
            normalizeReaction(reaction)
                ?: return StoryMutationResult(cleanData, error = StoryValidationError.INVALID_REACTION)
        }
        val updatedStory = target.copy(myReaction = normalizedReaction)
        val updatedViewed = if (normalizedReaction != null) {
            cleanData.viewedStoryIds + storyId
        } else {
            cleanData.viewedStoryIds
        }
        val updatedData = normalizeData(
            cleanData.copy(
                stories = cleanData.stories.map { if (it.id == storyId) updatedStory else it },
                viewedStoryIds = updatedViewed,
            ),
            nowMs = nowMs,
        )
        return StoryMutationResult(data = updatedData, story = updatedStory)
    }

    fun upsertStory(
        data: StoryStoreData,
        story: Story,
        viewed: Boolean? = null,
        nowMs: Long,
    ): StoryStoreData {
        val nextStories = data.stories.filterNot { it.id == story.id } + story
        val nextViewed = when (viewed) {
            true -> data.viewedStoryIds + story.id
            false -> data.viewedStoryIds - story.id
            null -> data.viewedStoryIds
        }
        return normalizeData(
            StoryStoreData(stories = nextStories, viewedStoryIds = nextViewed),
            nowMs = nowMs,
        )
    }

    fun removeStoryById(
        data: StoryStoreData,
        storyId: String,
        nowMs: Long,
    ): StoryStoreData = normalizeData(
        data.copy(
            stories = data.stories.filterNot { it.id == storyId },
            viewedStoryIds = data.viewedStoryIds - storyId,
        ),
        nowMs = nowMs,
    )

    fun validateDraft(
        text: String,
        caption: String,
        ttlHours: Int,
        hasImage: Boolean = false,
        hasVoice: Boolean = false,
        voiceDurationMs: Long? = null,
        hasVideo: Boolean = false,
        videoDurationMs: Long? = null,
    ): StoryValidationError? {
        if (hasVideo && (hasImage || hasVoice)) return StoryValidationError.INVALID_VIDEO
        if (hasImage && hasVoice) return StoryValidationError.INVALID_VOICE
        val cleanText = normalizeText(text)
        if (cleanText.isEmpty() && !hasImage && !hasVoice && !hasVideo) {
            return StoryValidationError.BLANK_TEXT
        }
        if (cleanText.length > MAX_TEXT_LENGTH) return StoryValidationError.TEXT_TOO_LONG
        val cleanCaption = normalizeCaption(caption)
        if (cleanCaption.length > MAX_CAPTION_LENGTH) return StoryValidationError.CAPTION_TOO_LONG
        if (ttlHours !in TTL_HOUR_PRESETS) return StoryValidationError.INVALID_EXPIRY
        if (hasVoice) {
            val duration = voiceDurationMs ?: return StoryValidationError.INVALID_VOICE
            if (duration < MIN_VOICE_DURATION_MS) return StoryValidationError.VOICE_TOO_SHORT
            if (duration > MAX_VOICE_DURATION_MS) return StoryValidationError.VOICE_TOO_LONG
        }
        if (hasVideo) {
            val duration = videoDurationMs ?: return StoryValidationError.INVALID_VIDEO
            if (duration < MIN_VIDEO_DURATION_MS) return StoryValidationError.VIDEO_TOO_SHORT
            if (duration > MAX_VIDEO_DURATION_MS) return StoryValidationError.VIDEO_TOO_LONG
        }
        return null
    }

    fun buildRings(
        data: StoryStoreData,
        viewerId: String,
        nowMs: Long,
        contactIds: Set<String> = emptySet(),
        closeFriendIds: Set<String> = emptySet(),
        trustServerVisibility: Boolean = false,
    ): List<StoryRing> {
        val cleanData = normalizeData(data, nowMs)
        val cleanViewer = viewerId.trim()
        val visibleStories = cleanData.stories.filter { story ->
            if (trustServerVisibility) {
                !isExpired(story, nowMs) &&
                    (story.authorId == cleanViewer || story.privacy != StoryPrivacy.ONLY_ME)
            } else {
                canView(
                    story = story,
                    viewerId = cleanViewer,
                    nowMs = nowMs,
                    contactIds = contactIds,
                    closeFriendIds = closeFriendIds,
                )
            }
        }
        if (visibleStories.isEmpty()) return emptyList()
        return visibleStories
            .groupBy { it.authorId }
            .map { (authorId, authorStories) ->
                val ordered = authorStories.sortedWith(
                    compareBy<Story> { it.createdAtMs }
                        .thenBy { it.id },
                )
                val latest = ordered.last()
                val isMine = cleanViewer.isNotEmpty() && authorId == cleanViewer
                val hasUnseen = ordered.any { it.id !in cleanData.viewedStoryIds }
                StoryRing(
                    authorId = authorId,
                    authorName = latest.authorName,
                    authorAvatar = latest.authorAvatar,
                    isMine = isMine,
                    stories = ordered,
                    hasUnseen = hasUnseen,
                    latestCreatedAtMs = latest.createdAtMs,
                )
            }
            .sortedWith(
                compareByDescending<StoryRing> { it.isMine }
                    .thenByDescending { it.hasUnseen }
                    .thenByDescending { it.latestCreatedAtMs }
                    .thenBy { it.authorName.lowercase() }
                    .thenBy { it.authorId },
            )
    }

    fun initialStoryIndex(ring: StoryRing, viewedStoryIds: Set<String>): Int {
        val firstUnseen = ring.stories.indexOfFirst { it.id !in viewedStoryIds }
        return if (firstUnseen >= 0) firstUnseen else 0
    }

    fun nextStoryStep(
        rings: List<StoryRing>,
        ringIndex: Int,
        storyIndex: Int,
    ): StoryViewerStep? {
        val currentRing = rings.getOrNull(ringIndex) ?: return null
        if (storyIndex + 1 < currentRing.stories.size) {
            return StoryViewerStep(ringIndex = ringIndex, storyIndex = storyIndex + 1)
        }
        val nextRingIndex = ringIndex + 1
        val nextRing = rings.getOrNull(nextRingIndex) ?: return null
        if (nextRing.stories.isEmpty()) return null
        return StoryViewerStep(ringIndex = nextRingIndex, storyIndex = 0)
    }

    fun previousStoryStep(
        rings: List<StoryRing>,
        ringIndex: Int,
        storyIndex: Int,
    ): StoryViewerStep? {
        if (rings.isEmpty()) return null
        val safeRingIndex = ringIndex.coerceIn(0, rings.lastIndex)
        if (storyIndex > 0) {
            return StoryViewerStep(ringIndex = safeRingIndex, storyIndex = storyIndex - 1)
        }
        if (safeRingIndex > 0) {
            val previousRing = rings[safeRingIndex - 1]
            val lastIndex = (previousRing.stories.size - 1).coerceAtLeast(0)
            return StoryViewerStep(ringIndex = safeRingIndex - 1, storyIndex = lastIndex)
        }
        return StoryViewerStep(ringIndex = 0, storyIndex = 0)
    }

    fun progressFraction(
        elapsedMs: Long,
        durationMs: Long = AUTO_ADVANCE_DURATION_MS,
    ): Float {
        if (durationMs <= 0L) return 1f
        return (elapsedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    fun resolveExclusiveMediaType(
        preferred: StoryMediaType?,
        hasImage: Boolean,
        hasVoice: Boolean,
        hasVideo: Boolean,
    ): StoryMediaType? = when {
        preferred == StoryMediaType.VIDEO && hasVideo -> StoryMediaType.VIDEO
        preferred == StoryMediaType.VOICE && hasVoice -> StoryMediaType.VOICE
        preferred == StoryMediaType.IMAGE && hasImage -> StoryMediaType.IMAGE
        hasVideo -> StoryMediaType.VIDEO
        hasVoice -> StoryMediaType.VOICE
        hasImage -> StoryMediaType.IMAGE
        else -> null
    }

    private fun generateUniqueId(baseId: String, existingIds: Set<String>): String {
        if (baseId !in existingIds) return baseId
        var suffix = 1
        while ("${baseId}_$suffix" in existingIds) {
            suffix += 1
        }
        return "${baseId}_$suffix"
    }
}
