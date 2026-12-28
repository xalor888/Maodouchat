package com.maodouchat.domain.conversation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StoryPolicyTest {

    private val baseTime = 1_700_000_000_000L

    @Test
    fun `publishStory normalizes text, validates errors, and deduplicates ids`() {
        val empty = StoryStoreData()
        assertEquals(
            StoryValidationError.FORBIDDEN,
            StoryPolicy.publishStory(
                data = empty,
                authorId = "   ",
                authorName = "Alice",
                text = "Hello",
                nowMs = baseTime,
                idGenerator = { "s1" },
            ).error,
        )
        assertEquals(
            StoryValidationError.BLANK_TEXT,
            StoryPolicy.publishStory(
                data = empty,
                authorId = "u1",
                authorName = "Alice",
                text = "   \n  ",
                nowMs = baseTime,
                idGenerator = { "s1" },
            ).error,
        )
        assertEquals(
            StoryValidationError.TEXT_TOO_LONG,
            StoryPolicy.publishStory(
                data = empty,
                authorId = "u1",
                authorName = "Alice",
                text = "a".repeat(StoryPolicy.MAX_TEXT_LENGTH + 1),
                nowMs = baseTime,
                idGenerator = { "s1" },
            ).error,
        )
        assertEquals(
            StoryValidationError.CAPTION_TOO_LONG,
            StoryPolicy.publishStory(
                data = empty,
                authorId = "u1",
                authorName = "Alice",
                text = "Hello",
                caption = "c".repeat(StoryPolicy.MAX_CAPTION_LENGTH + 1),
                nowMs = baseTime,
                idGenerator = { "s1" },
            ).error,
        )
        assertEquals(
            StoryValidationError.INVALID_EXPIRY,
            StoryPolicy.publishStory(
                data = empty,
                authorId = "u1",
                authorName = "Alice",
                text = "Hello",
                ttlHours = 3,
                nowMs = baseTime,
                idGenerator = { "s1" },
            ).error,
        )

        val first = StoryPolicy.publishStory(
            data = empty,
            authorId = "u1",
            authorName = "  Alice   Chen ",
            text = "  Line   one \r\n\r\n\r\n  Line two  ",
            caption = "  Quick   note  ",
            backgroundPresetId = "SUNSET",
            privacy = StoryPrivacy.EVERYONE,
            ttlHours = 12,
            nowMs = baseTime,
            idGenerator = { "s1" },
        )
        assertTrue(first.isSuccess)
        val created = first.story
        assertNotNull(created)
        assertEquals("Alice Chen", created?.authorName)
        assertEquals("Line one\n\nLine two", created?.text)
        assertEquals("Quick note", created?.caption)
        assertEquals(StoryBackgroundPreset.SUNSET.id, created?.backgroundPresetId)
        assertEquals(baseTime + 12L * StoryPolicy.HOUR_MS, created?.expiresAtMs)

        val second = StoryPolicy.publishStory(
            data = first.data,
            authorId = "u1",
            authorName = "Alice Chen",
            text = "Second update",
            nowMs = baseTime + 1_000L,
            idGenerator = { "s1" },
        )
        assertTrue(second.isSuccess)
        assertEquals("s1_1", second.story?.id)
    }

    @Test
    fun `publishStory enforces per author cap while pruning expired entries`() {
        val activeStories = (1..StoryPolicy.MAX_STORIES_PER_AUTHOR).map { index ->
            Story(
                id = "active_$index",
                authorId = "u1",
                authorName = "Alice",
                text = "Story $index",
                createdAtMs = baseTime + index,
                expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS,
            )
        }
        val fullData = StoryStoreData(stories = activeStories)
        assertEquals(
            StoryValidationError.LIMIT_REACHED,
            StoryPolicy.publishStory(
                data = fullData,
                authorId = "u1",
                authorName = "Alice",
                text = "Overflow",
                nowMs = baseTime + 100L,
                idGenerator = { "overflow" },
            ).error,
        )

        val expiredOne = activeStories.first().copy(expiresAtMs = baseTime)
        val withExpired = StoryStoreData(stories = listOf(expiredOne) + activeStories.drop(1))
        val allowed = StoryPolicy.publishStory(
            data = withExpired,
            authorId = "u1",
            authorName = "Alice",
            text = "Replaces expired",
            nowMs = baseTime + 100L,
            idGenerator = { "replacement" },
        )
        assertTrue(allowed.isSuccess)
        assertEquals(StoryPolicy.MAX_STORIES_PER_AUTHOR, allowed.data.stories.size)
    }

    @Test
    fun `canView enforces expiry and privacy scopes`() {
        val everyone = Story("e", "author", "Author", text = "hi", privacy = StoryPrivacy.EVERYONE, createdAtMs = baseTime, expiresAtMs = baseTime + StoryPolicy.HOUR_MS)
        val contacts = everyone.copy(id = "c", privacy = StoryPrivacy.CONTACTS)
        val closeFriends = everyone.copy(id = "cf", privacy = StoryPrivacy.CLOSE_FRIENDS)
        val onlyMe = everyone.copy(id = "m", privacy = StoryPrivacy.ONLY_ME)

        assertFalse(StoryPolicy.canView(everyone, "viewer", nowMs = baseTime + StoryPolicy.HOUR_MS))
        assertTrue(StoryPolicy.canView(onlyMe, "author", nowMs = baseTime))
        assertFalse(StoryPolicy.canView(onlyMe, "viewer", nowMs = baseTime, contactIds = setOf("author"), closeFriendIds = setOf("author")))
        assertTrue(StoryPolicy.canView(everyone, "viewer", nowMs = baseTime))
        assertFalse(StoryPolicy.canView(contacts, "viewer", nowMs = baseTime))
        assertTrue(StoryPolicy.canView(contacts, "viewer", nowMs = baseTime, contactIds = setOf("author")))
        assertFalse(StoryPolicy.canView(closeFriends, "viewer", nowMs = baseTime, contactIds = setOf("author")))
        assertTrue(StoryPolicy.canView(closeFriends, "viewer", nowMs = baseTime, closeFriendIds = setOf("author")))
    }

    @Test
    fun `deleteStory and updatePrivacy require ownership and clean viewed ids`() {
        val story = Story(
            id = "s1",
            authorId = "u1",
            authorName = "Alice",
            text = "Hello",
            privacy = StoryPrivacy.CONTACTS,
            createdAtMs = baseTime,
            expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS,
        )
        val data = StoryPolicy.markViewed(StoryStoreData(stories = listOf(story)), "s1", baseTime)
        assertTrue("s1" in data.viewedStoryIds)

        assertEquals(
            StoryValidationError.NOT_FOUND,
            StoryPolicy.deleteStory(data, "missing", "u1", baseTime).error,
        )
        assertEquals(
            StoryValidationError.FORBIDDEN,
            StoryPolicy.deleteStory(data, "s1", "u2", baseTime).error,
        )
        assertEquals(
            StoryValidationError.FORBIDDEN,
            StoryPolicy.updatePrivacy(data, "s1", "u2", StoryPrivacy.ONLY_ME, baseTime).error,
        )

        val updated = StoryPolicy.updatePrivacy(data, "s1", "u1", StoryPrivacy.ONLY_ME, baseTime)
        assertTrue(updated.isSuccess)
        assertEquals(StoryPrivacy.ONLY_ME, updated.data.stories.single().privacy)

        val deleted = StoryPolicy.deleteStory(updated.data, "s1", "u1", baseTime)
        assertTrue(deleted.isSuccess)
        assertTrue(deleted.data.isEmpty)
    }

    @Test
    fun `buildRings orders own ring first, then unseen newest, then seen newest`() {
        val stories = listOf(
            Story("mine_1", "me", "Me", text = "m1", createdAtMs = baseTime + 1, expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS),
            Story("seen_new", "seen", "Seen", text = "sn", privacy = StoryPrivacy.EVERYONE, createdAtMs = baseTime + 90, expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS),
            Story("unseen_old", "unseenA", "Alpha", text = "uo", privacy = StoryPrivacy.EVERYONE, createdAtMs = baseTime + 20, expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS),
            Story("unseen_new_1", "unseenB", "Beta", text = "un1", privacy = StoryPrivacy.EVERYONE, createdAtMs = baseTime + 50, expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS),
            Story("unseen_new_2", "unseenB", "Beta", text = "un2", privacy = StoryPrivacy.EVERYONE, createdAtMs = baseTime + 60, expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS),
        )
        val data = StoryStoreData(
            stories = stories,
            viewedStoryIds = setOf("mine_1", "seen_new", "unseen_new_1"),
        )
        val rings = StoryPolicy.buildRings(data, viewerId = "me", nowMs = baseTime + 100)
        assertEquals(listOf("me", "unseenB", "unseenA", "seen"), rings.map { it.authorId })
        assertEquals(listOf("unseen_new_1", "unseen_new_2"), rings[1].stories.map { it.id })
        assertEquals(1, StoryPolicy.initialStoryIndex(rings[1], data.viewedStoryIds))
        assertEquals(0, StoryPolicy.initialStoryIndex(rings[0], data.viewedStoryIds))
    }

    @Test
    fun `viewer steps and progress fraction behave predictably across boundaries`() {
        val ringOne = StoryRing(
            authorId = "a",
            authorName = "A",
            authorAvatar = null,
            isMine = true,
            stories = listOf(
                Story("a1", "a", "A", text = "1", createdAtMs = 1L, expiresAtMs = 100L),
                Story("a2", "a", "A", text = "2", createdAtMs = 2L, expiresAtMs = 100L),
            ),
            hasUnseen = true,
            latestCreatedAtMs = 2L,
        )
        val ringTwo = ringOne.copy(
            authorId = "b",
            authorName = "B",
            isMine = false,
            stories = listOf(Story("b1", "b", "B", text = "3", createdAtMs = 3L, expiresAtMs = 100L)),
        )
        val rings = listOf(ringOne, ringTwo)

        assertEquals(StoryViewerStep(0, 1), StoryPolicy.nextStoryStep(rings, 0, 0))
        assertEquals(StoryViewerStep(1, 0), StoryPolicy.nextStoryStep(rings, 0, 1))
        assertNull(StoryPolicy.nextStoryStep(rings, 1, 0))
        assertEquals(StoryViewerStep(0, 0), StoryPolicy.previousStoryStep(rings, 0, 0))
        assertEquals(StoryViewerStep(0, 1), StoryPolicy.previousStoryStep(rings, 1, 0))
        assertNull(StoryPolicy.previousStoryStep(emptyList(), 0, 0))

        assertEquals(0f, StoryPolicy.progressFraction(-500L, 5_000L))
        assertEquals(0.5f, StoryPolicy.progressFraction(2_500L, 5_000L))
        assertEquals(1f, StoryPolicy.progressFraction(9_000L, 5_000L))
        assertEquals(1f, StoryPolicy.progressFraction(0L, 0L))
    }

    @Test
    fun `remaining duration helpers ceil positively and clamp expired stories`() {
        val story = Story("s1", "u1", "Alice", text = "hi", createdAtMs = baseTime, expiresAtMs = baseTime + 61L * StoryPolicy.MINUTE_MS)
        assertEquals(61, StoryPolicy.remainingMinutesCeil(story, baseTime))
        assertEquals(2, StoryPolicy.remainingHoursCeil(story, baseTime))
        assertEquals(0, StoryPolicy.remainingMinutesCeil(story, story.expiresAtMs))
        assertEquals(0, StoryPolicy.remainingHoursCeil(story, story.expiresAtMs + 1L))
    }

    @Test
    fun `StoryJsonPolicy roundtrips data, handles unknown enums, prunes expired, and rejects corruption`() {
        val active = Story(
            id = "s_active",
            authorId = "u1",
            authorName = "Alice",
            authorAvatar = "https://example.com/a.png",
            text = "Still live",
            caption = "Morning",
            backgroundPresetId = StoryBackgroundPreset.FOREST.id,
            privacy = StoryPrivacy.CLOSE_FRIENDS,
            createdAtMs = baseTime,
            expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS,
        )
        val expired = active.copy(id = "s_expired", expiresAtMs = baseTime - 1L)
        val encoded = StoryJsonPolicy.encode(
            StoryStoreData(stories = listOf(active, expired), viewedStoryIds = setOf("s_active", "s_expired")),
        )
        val decoded = StoryJsonPolicy.decode(encoded, nowMs = baseTime)
        assertEquals(listOf(active), decoded.stories)
        assertEquals(setOf("s_active"), decoded.viewedStoryIds)

        val fallbackJson = """
            {"stories":[{"id":"s2","authorId":"u2","text":"Fallback","backgroundPresetId":"nope","privacy":"UNKNOWN","createdAtMs":10,"expiresAtMs":9999}]}
        """.trimIndent()
        val fallbackDecoded = StoryJsonPolicy.decode(fallbackJson, nowMs = 50L)
        assertEquals(StoryBackgroundPreset.OCEAN.id, fallbackDecoded.stories.single().backgroundPresetId)
        assertEquals(StoryPrivacy.CONTACTS, fallbackDecoded.stories.single().privacy)
        assertEquals("u2", fallbackDecoded.stories.single().authorName)

        assertTrue(StoryJsonPolicy.decode("{corrupt", nowMs = baseTime).isEmpty)
    }

    @Test
    fun `supports server visibility mode, upsert, removal, draft validation, and viewCount roundtrip`() {
        val serverContactStory = Story(
            id = "s_contact",
            authorId = "bob",
            authorName = "Bob",
            text = "From server",
            privacy = StoryPrivacy.CONTACTS,
            createdAtMs = baseTime,
            expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS,
        )
        val serverOnlyMeLeak = serverContactStory.copy(id = "s_priv", privacy = StoryPrivacy.ONLY_ME)
        val data = StoryStoreData(stories = listOf(serverContactStory, serverOnlyMeLeak))

        assertTrue(StoryPolicy.buildRings(data, viewerId = "me", nowMs = baseTime).isEmpty())
        val serverRings = StoryPolicy.buildRings(
            data = data,
            viewerId = "me",
            nowMs = baseTime,
            trustServerVisibility = true,
        )
        assertEquals(listOf("s_contact"), serverRings.single().stories.map { it.id })

        val mine = serverContactStory.copy(id = "s_mine", authorId = "me", viewCount = 3)
        val upserted = StoryPolicy.upsertStory(data, mine, viewed = true, nowMs = baseTime)
        assertTrue("s_mine" in upserted.viewedStoryIds)
        assertEquals(3, StoryJsonPolicy.decode(StoryJsonPolicy.encode(upserted), nowMs = baseTime).stories.first { it.id == "s_mine" }.viewCount)

        val removed = StoryPolicy.removeStoryById(upserted, "s_mine", nowMs = baseTime)
        assertTrue(removed.stories.none { it.id == "s_mine" })
        assertTrue("s_mine" !in removed.viewedStoryIds)

        assertEquals(StoryValidationError.BLANK_TEXT, StoryPolicy.validateDraft("  ", "", 24))
        assertEquals(StoryValidationError.TEXT_TOO_LONG, StoryPolicy.validateDraft("x".repeat(StoryPolicy.MAX_TEXT_LENGTH + 1), "", 24))
        assertEquals(StoryValidationError.CAPTION_TOO_LONG, StoryPolicy.validateDraft("ok", "c".repeat(StoryPolicy.MAX_CAPTION_LENGTH + 1), 24))
        assertEquals(StoryValidationError.INVALID_EXPIRY, StoryPolicy.validateDraft("ok", "", 5))
        assertEquals(null, StoryPolicy.validateDraft("ok", "cap", 24))
    }

    @Test
    fun `supports image stories with optional text, url validation, and json roundtrip`() {
        val imageUrl = "https://api.example.com/api/files/story-image/story_u1_abcd1234.jpg"
        assertEquals(null, StoryPolicy.validateDraft("  ", "photo cap", 24, hasImage = true))
        assertEquals(StoryValidationError.TEXT_TOO_LONG, StoryPolicy.validateDraft("x".repeat(StoryPolicy.MAX_TEXT_LENGTH + 1), "", 24, hasImage = true))
        assertEquals(
            StoryValidationError.INVALID_IMAGE,
            StoryPolicy.publishStory(
                data = StoryStoreData(),
                authorId = "u1",
                authorName = "Alice",
                text = "",
                imageUrl = "file:///etc/passwd",
                nowMs = baseTime,
                idGenerator = { "bad_img" },
            ).error,
        )

        val createdResult = StoryPolicy.publishStory(
            data = StoryStoreData(),
            authorId = "u1",
            authorName = "Alice",
            text = "",
            caption = "Sunset photo",
            privacy = StoryPrivacy.CLOSE_FRIENDS,
            ttlHours = 12,
            nowMs = baseTime,
            idGenerator = { "img_1" },
            imageUrl = imageUrl,
            mediaWidth = 1080,
            mediaHeight = 1920,
        )
        assertTrue(createdResult.isSuccess)
        val created = createdResult.story!!
        assertTrue(created.hasImage)
        assertEquals(StoryMediaType.IMAGE, created.mediaType)
        assertEquals(imageUrl, created.imageUrl)
        assertEquals(1080, created.mediaWidth)
        assertEquals(1920, created.mediaHeight)

        val encoded = StoryJsonPolicy.encode(createdResult.data, nowMs = baseTime)
        val decoded = StoryJsonPolicy.decode(encoded, nowMs = baseTime)
        assertEquals(created, decoded.stories.single())

        val invalidJson = """
            {"stories":[
              {"id":"bad1","authorId":"u1","text":"","imageUrl":"javascript:alert(1)","createdAtMs":10,"expiresAtMs":9999},
              {"id":"ok1","authorId":"u1","text":"","imageUrl":"$imageUrl","mediaWidth":-5,"mediaHeight":100,"createdAtMs":10,"expiresAtMs":9999}
            ]}
        """.trimIndent()
        val decodedInvalid = StoryJsonPolicy.decode(invalidJson, nowMs = 50L)
        assertEquals(listOf("ok1"), decodedInvalid.stories.map { it.id })
        assertEquals(StoryMediaType.IMAGE, decodedInvalid.stories.single().mediaType)
        assertNull(decodedInvalid.stories.single().mediaWidth)
        assertNull(decodedInvalid.stories.single().mediaHeight)
    }

    @Test
    fun `validates emoji reactions, disallows self reaction, and roundtrips reaction fields`() {
        val story = Story(
            id = "s_react",
            authorId = "alice",
            authorName = "Alice",
            text = "Hello",
            privacy = StoryPrivacy.CONTACTS,
            createdAtMs = baseTime,
            expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS,
        )
        val data = StoryStoreData(stories = listOf(story))

        assertEquals("❤️", StoryPolicy.normalizeReaction(" ❤️ "))
        assertNull(StoryPolicy.normalizeReaction("not-an-emoji"))
        assertNull(StoryPolicy.normalizeReaction("🚀"))
        assertFalse(StoryPolicy.canReact(story, "alice", baseTime, contactIds = setOf("alice")))
        assertFalse(StoryPolicy.canReact(story, "bob", baseTime))
        assertTrue(StoryPolicy.canReact(story, "bob", baseTime, contactIds = setOf("alice")))
        assertFalse(StoryPolicy.canReact(story, "bob", story.expiresAtMs, contactIds = setOf("alice")))

        assertEquals(
            StoryValidationError.FORBIDDEN,
            StoryPolicy.updateMyReaction(data, "s_react", "alice", "❤️", baseTime).error,
        )
        assertEquals(
            StoryValidationError.INVALID_REACTION,
            StoryPolicy.updateMyReaction(data, "s_react", "bob", "bad", baseTime).error,
        )
        assertEquals(
            StoryValidationError.NOT_FOUND,
            StoryPolicy.updateMyReaction(data, "missing", "bob", "🔥", baseTime).error,
        )

        val reacted = StoryPolicy.updateMyReaction(data, "s_react", "bob", "🔥", baseTime)
        assertTrue(reacted.isSuccess)
        assertEquals("🔥", reacted.story?.myReaction)
        assertTrue("s_react" in reacted.data.viewedStoryIds)

        val encoded = StoryJsonPolicy.encode(
            reacted.data.copy(
                stories = listOf(reacted.data.stories.single().copy(reactionCount = 4)),
            ),
            nowMs = baseTime,
        )
        val decoded = StoryJsonPolicy.decode(encoded, nowMs = baseTime).stories.single()
        assertEquals("🔥", decoded.myReaction)
        assertEquals(4, decoded.reactionCount)

        val cleared = StoryPolicy.updateMyReaction(reacted.data, "s_react", "bob", null, baseTime)
        assertTrue(cleared.isSuccess)
        assertNull(cleared.story?.myReaction)
        assertTrue("s_react" in cleared.data.viewedStoryIds)

        val legacyDecoded = StoryJsonPolicy.decode(
            """{"stories":[{"id":"s_old","authorId":"alice","text":"hi","myReaction":"BAD","reactionCount":-2,"createdAtMs":10,"expiresAtMs":9999}]}""",
            nowMs = 50L,
        ).stories.single()
        assertNull(legacyDecoded.myReaction)
        assertNull(legacyDecoded.reactionCount)
    }

    @Test
    fun `supports voice stories with optional text, duration validation, exclusivity, and json roundtrip`() {
        val voiceUrl = "https://api.example.com/api/files/story-voice/story_voice_u1_abcd1234.m4a"
        val imageUrl = "https://api.example.com/api/files/story-image/story_u1_abcd1234.jpg"
        val empty = StoryStoreData()

        assertEquals(voiceUrl, StoryPolicy.normalizeVoiceUrl("  $voiceUrl  "))
        assertNull(StoryPolicy.normalizeVoiceUrl("file:///sdcard/voice.m4a"))
        assertNull(StoryPolicy.normalizeVoiceUrl("javascript:alert(1)"))
        assertEquals(StoryValidationError.VOICE_TOO_SHORT, StoryPolicy.validateDraft("", "", 24, hasVoice = true, voiceDurationMs = 200L))
        assertEquals(StoryValidationError.VOICE_TOO_LONG, StoryPolicy.validateDraft("", "", 24, hasVoice = true, voiceDurationMs = 31_000L))
        assertEquals(StoryValidationError.INVALID_VOICE, StoryPolicy.validateDraft("", "", 24, hasVoice = true, voiceDurationMs = null))
        assertEquals(StoryValidationError.INVALID_VOICE, StoryPolicy.validateDraft("", "", 24, hasImage = true, hasVoice = true, voiceDurationMs = 5_000L))
        assertNull(StoryValidationError.BLANK_TEXT.takeIf { StoryPolicy.validateDraft("", "", 24, hasVoice = true, voiceDurationMs = 5_000L) != null })

        assertEquals(
            StoryValidationError.INVALID_VOICE,
            StoryPolicy.publishStory(
                data = empty,
                authorId = "u1",
                authorName = "Alice",
                text = "",
                nowMs = baseTime,
                idGenerator = { "voice_bad_1" },
                voiceUrl = "ftp://evil.example/v.m4a",
                mediaDurationMs = 4_000L,
            ).error,
        )
        assertEquals(
            StoryValidationError.INVALID_VOICE,
            StoryPolicy.publishStory(
                data = empty,
                authorId = "u1",
                authorName = "Alice",
                text = "",
                nowMs = baseTime,
                idGenerator = { "voice_bad_2" },
                imageUrl = imageUrl,
                voiceUrl = voiceUrl,
                mediaDurationMs = 4_000L,
            ).error,
        )
        assertEquals(
            StoryValidationError.INVALID_VOICE,
            StoryPolicy.publishStory(
                data = empty,
                authorId = "u1",
                authorName = "Alice",
                text = "",
                nowMs = baseTime,
                idGenerator = { "voice_bad_3" },
                voiceUrl = voiceUrl,
                mediaDurationMs = 100L,
            ).error,
        )

        val createdResult = StoryPolicy.publishStory(
            data = empty,
            authorId = "u1",
            authorName = "Alice",
            text = "",
            caption = "Voice memo",
            backgroundPresetId = "sunset",
            privacy = StoryPrivacy.CLOSE_FRIENDS,
            nowMs = baseTime,
            idGenerator = { "voice_1" },
            voiceUrl = voiceUrl,
            mediaDurationMs = 8_500L,
        )
        assertTrue(createdResult.isSuccess)
        val created = createdResult.story!!
        assertTrue(created.hasVoice)
        assertTrue(created.hasMedia)
        assertFalse(created.hasImage)
        assertEquals(StoryMediaType.VOICE, created.mediaType)
        assertEquals(voiceUrl, created.voiceUrl)
        assertEquals(8_500L, created.mediaDurationMs)

        val encoded = StoryJsonPolicy.encode(createdResult.data, nowMs = baseTime)
        val decoded = StoryJsonPolicy.decode(encoded, nowMs = baseTime)
        assertEquals(created, decoded.stories.single())

        val malformedJson = """
            {"stories":[
              {"id":"bad_v","authorId":"u1","text":"","voiceUrl":"file:///tmp/a.m4a","mediaDurationMs":5000,"createdAtMs":10,"expiresAtMs":9999},
              {"id":"ok_v","authorId":"u1","text":"","voiceUrl":"$voiceUrl","mediaDurationMs":999999,"createdAtMs":10,"expiresAtMs":9999}
            ]}
        """.trimIndent()
        val decodedMalformed = StoryJsonPolicy.decode(malformedJson, nowMs = 50L)
        assertEquals(listOf("ok_v"), decodedMalformed.stories.map { it.id })
        assertEquals(StoryMediaType.VOICE, decodedMalformed.stories.single().mediaType)
        assertNull(decodedMalformed.stories.single().mediaDurationMs)
    }

    @Test
    fun `supports video stories with optional text, duration and dimension validation, exclusivity, and json roundtrip`() {
        val videoUrl = "https://api.example.com/api/files/story-video/story_video_u1_abcd1234.mp4"
        val voiceUrl = "https://api.example.com/api/files/story-voice/story_voice_u1_abcd1234.m4a"
        val imageUrl = "https://api.example.com/api/files/story-image/story_u1_abcd1234.jpg"
        val empty = StoryStoreData()

        assertEquals(videoUrl, StoryPolicy.normalizeVideoUrl("  $videoUrl  "))
        assertNull(StoryPolicy.normalizeVideoUrl("file:///sdcard/clip.mp4"))
        assertNull(StoryPolicy.normalizeVideoUrl("javascript:alert(1)"))
        assertEquals(StoryValidationError.VIDEO_TOO_SHORT, StoryPolicy.validateDraft("", "", 24, hasVideo = true, videoDurationMs = 200L))
        assertEquals(StoryValidationError.VIDEO_TOO_LONG, StoryPolicy.validateDraft("", "", 24, hasVideo = true, videoDurationMs = 31_000L))
        assertEquals(StoryValidationError.INVALID_VIDEO, StoryPolicy.validateDraft("", "", 24, hasVideo = true, videoDurationMs = null))
        assertEquals(StoryValidationError.INVALID_VIDEO, StoryPolicy.validateDraft("", "", 24, hasImage = true, hasVideo = true, videoDurationMs = 5_000L))
        assertEquals(StoryValidationError.INVALID_VIDEO, StoryPolicy.validateDraft("", "", 24, hasVoice = true, voiceDurationMs = 5_000L, hasVideo = true, videoDurationMs = 5_000L))
        assertNull(StoryPolicy.validateDraft("", "", 24, hasVideo = true, videoDurationMs = 5_000L))

        assertEquals(
            StoryValidationError.INVALID_VIDEO,
            StoryPolicy.publishStory(
                data = empty,
                authorId = "u1",
                authorName = "Alice",
                text = "",
                nowMs = baseTime,
                idGenerator = { "video_bad_1" },
                videoUrl = "ftp://evil.example/v.mp4",
                mediaDurationMs = 4_000L,
            ).error,
        )
        assertEquals(
            StoryValidationError.INVALID_VIDEO,
            StoryPolicy.publishStory(
                data = empty,
                authorId = "u1",
                authorName = "Alice",
                text = "",
                nowMs = baseTime,
                idGenerator = { "video_bad_2" },
                imageUrl = imageUrl,
                videoUrl = videoUrl,
                mediaDurationMs = 4_000L,
            ).error,
        )
        assertEquals(
            StoryValidationError.INVALID_VIDEO,
            StoryPolicy.publishStory(
                data = empty,
                authorId = "u1",
                authorName = "Alice",
                text = "",
                nowMs = baseTime,
                idGenerator = { "video_bad_3" },
                voiceUrl = voiceUrl,
                videoUrl = videoUrl,
                mediaDurationMs = 4_000L,
            ).error,
        )
        assertEquals(
            StoryValidationError.INVALID_VIDEO,
            StoryPolicy.publishStory(
                data = empty,
                authorId = "u1",
                authorName = "Alice",
                text = "",
                nowMs = baseTime,
                idGenerator = { "video_bad_4" },
                videoUrl = videoUrl,
                mediaDurationMs = 100L,
            ).error,
        )

        val createdResult = StoryPolicy.publishStory(
            data = empty,
            authorId = "u1",
            authorName = "Alice",
            text = "",
            caption = "Sunset clip",
            privacy = StoryPrivacy.CLOSE_FRIENDS,
            nowMs = baseTime,
            idGenerator = { "video_1" },
            mediaWidth = 720,
            mediaHeight = 1280,
            videoUrl = videoUrl,
            mediaDurationMs = 9_200L,
        )
        assertTrue(createdResult.isSuccess)
        val created = createdResult.story!!
        assertTrue(created.hasVideo)
        assertTrue(created.hasMedia)
        assertFalse(created.hasImage)
        assertFalse(created.hasVoice)
        assertEquals(StoryMediaType.VIDEO, created.mediaType)
        assertEquals(videoUrl, created.videoUrl)
        assertEquals(720, created.mediaWidth)
        assertEquals(1280, created.mediaHeight)
        assertEquals(9_200L, created.mediaDurationMs)

        val encoded = StoryJsonPolicy.encode(createdResult.data, nowMs = baseTime)
        val decoded = StoryJsonPolicy.decode(encoded, nowMs = baseTime)
        assertEquals(created, decoded.stories.single())

        val malformedJson = """
            {"stories":[
              {"id":"bad_vid","authorId":"u1","text":"","videoUrl":"file:///tmp/a.mp4","mediaDurationMs":5000,"createdAtMs":10,"expiresAtMs":9999},
              {"id":"ok_vid","authorId":"u1","text":"","videoUrl":"$videoUrl","mediaWidth":-1,"mediaHeight":720,"mediaDurationMs":999999,"createdAtMs":10,"expiresAtMs":9999}
            ]}
        """.trimIndent()
        val decodedMalformed = StoryJsonPolicy.decode(malformedJson, nowMs = 50L)
        assertEquals(listOf("ok_vid"), decodedMalformed.stories.map { it.id })
        assertEquals(StoryMediaType.VIDEO, decodedMalformed.stories.single().mediaType)
        assertNull(decodedMalformed.stories.single().mediaWidth)
        assertNull(decodedMalformed.stories.single().mediaHeight)
        assertNull(decodedMalformed.stories.single().mediaDurationMs)
    }
}
