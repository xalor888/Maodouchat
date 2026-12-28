package com.maodouchat.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryMediaType
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryStoreData
import com.maodouchat.network.TokenManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StoryPreferencesTest {

    private lateinit var context: Context
    private lateinit var tokenManager: TokenManager
    private var activeUserId: String? = null
    private val baseTime = 1_700_000_000_000L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        activeUserId = null
        tokenManager = mockk(relaxed = true)
        every { tokenManager.getUserId() } answers { activeUserId }
        mockkObject(TokenManager.Companion)
        every { TokenManager.getInstance(any()) } returns tokenManager
        context.getSharedPreferences("story_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        unmockkObject(TokenManager.Companion)
        context.getSharedPreferences("story_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun sampleStory(id: String, authorId: String, expiresAtMs: Long = baseTime + StoryPolicy.DEFAULT_TTL_MS) =
        Story(
            id = id,
            authorId = authorId,
            authorName = "User $authorId",
            text = "Hello $id",
            privacy = StoryPrivacy.CONTACTS,
            createdAtMs = baseTime,
            expiresAtMs = expiresAtMs,
        )

    @Test
    fun `unauthenticated reads empty and ignores writes`() {
        StoryPreferences.save(context, StoryStoreData(stories = listOf(sampleStory("s1", "u1"))), nowMs = baseTime)
        assertTrue(StoryPreferences.load(context, nowMs = baseTime).isEmpty)
    }

    @Test
    fun `stories are isolated across accounts and pruned on load and save`() {
        activeUserId = "user_a"
        StoryPreferences.save(
            context,
            StoryStoreData(
                stories = listOf(
                    sampleStory("active_a", "user_a"),
                    sampleStory("expired_a", "user_a", expiresAtMs = baseTime - 1L),
                ),
                viewedStoryIds = setOf("active_a", "expired_a"),
            ),
            nowMs = baseTime,
        )

        activeUserId = "user_b"
        StoryPreferences.save(
            context,
            StoryStoreData(stories = listOf(sampleStory("active_b", "user_b"))),
            nowMs = baseTime,
        )

        activeUserId = "user_a"
        val loadedA = StoryPreferences.load(context, nowMs = baseTime)
        assertEquals(listOf("active_a"), loadedA.stories.map { it.id })
        assertEquals(setOf("active_a"), loadedA.viewedStoryIds)
        assertTrue(StoryPreferences.load(context, nowMs = baseTime + StoryPolicy.DEFAULT_TTL_MS).isEmpty)

        activeUserId = "user_b"
        assertEquals(listOf("active_b"), StoryPreferences.load(context, nowMs = baseTime).stories.map { it.id })
    }

    @Test
    fun `clearForUser only removes target account and saving empty removes key`() {
        activeUserId = "u1"
        StoryPreferences.save(context, StoryStoreData(stories = listOf(sampleStory("s1", "u1"))), nowMs = baseTime)
        activeUserId = "u2"
        StoryPreferences.save(context, StoryStoreData(stories = listOf(sampleStory("s2", "u2"))), nowMs = baseTime)

        StoryPreferences.clearForUser(context, "u1")
        activeUserId = "u1"
        assertTrue(StoryPreferences.load(context, nowMs = baseTime).isEmpty)
        activeUserId = "u2"
        assertEquals(listOf("s2"), StoryPreferences.load(context, nowMs = baseTime).stories.map { it.id })

        StoryPreferences.save(context, StoryStoreData(), nowMs = baseTime)
        assertTrue(StoryPreferences.load(context, nowMs = baseTime).isEmpty)
    }

    @Test
    fun `persists and restores image story metadata per account`() {
        activeUserId = "u1"
        val imageStory = Story(
            id = "img_1",
            authorId = "u1",
            authorName = "Alice",
            text = "",
            caption = "Evening",
            privacy = StoryPrivacy.CLOSE_FRIENDS,
            createdAtMs = baseTime,
            expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS,
            mediaType = StoryMediaType.IMAGE,
            imageUrl = "https://api.example.com/api/files/story-image/story_u1_abcd1234.jpg",
            mediaWidth = 1080,
            mediaHeight = 1350,
        )
        StoryPreferences.save(context, StoryStoreData(stories = listOf(imageStory)), nowMs = baseTime)
        val loaded = StoryPreferences.load(context, nowMs = baseTime).stories.single()
        assertEquals(imageStory, loaded)
        assertTrue(loaded.hasImage)
    }

    @Test
    fun `persists and restores story reaction fields per account`() {
        activeUserId = "u1"
        val mine = sampleStory("s_mine", "u1").copy(viewCount = 4, reactionCount = 2)
        val other = sampleStory("s_other", "u2").copy(myReaction = "🔥")
        StoryPreferences.save(
            context,
            StoryStoreData(stories = listOf(mine, other), viewedStoryIds = setOf("s_other")),
            nowMs = baseTime,
        )
        val loaded = StoryPreferences.load(context, nowMs = baseTime).stories.associateBy { it.id }
        assertEquals(2, loaded.getValue("s_mine").reactionCount)
        assertEquals("🔥", loaded.getValue("s_other").myReaction)
    }

    @Test
    fun `persists voice story metadata and clears voice cache per account`() {
        activeUserId = "u1"
        val voiceUrl = "https://api.example.com/api/files/story-voice/story_voice_u1_abcd1234.m4a"
        val staleUrl = "https://api.example.com/api/files/story-voice/story_voice_u1_deadbeef.m4a"
        val voiceStory = Story(
            id = "voice_1",
            authorId = "u1",
            authorName = "Alice",
            text = "",
            caption = "Morning clip",
            privacy = StoryPrivacy.CLOSE_FRIENDS,
            createdAtMs = baseTime,
            expiresAtMs = baseTime + StoryPolicy.DEFAULT_TTL_MS,
            mediaType = StoryMediaType.VOICE,
            voiceUrl = voiceUrl,
            mediaDurationMs = 4_200L,
        )
        StoryPreferences.save(context, StoryStoreData(stories = listOf(voiceStory)), nowMs = baseTime)
        val loaded = StoryPreferences.load(context, nowMs = baseTime).stories.single()
        assertEquals(voiceStory, loaded)
        assertTrue(loaded.hasVoice)

        val activeCache = StoryVoiceCache.targetFile(context, "u1", voiceUrl)!!
        val staleCache = StoryVoiceCache.targetFile(context, "u1", staleUrl)!!
        val otherUserCache = StoryVoiceCache.targetFile(context, "u2", voiceUrl)!!
        activeCache.parentFile?.mkdirs()
        activeCache.writeBytes(byteArrayOf(1, 2, 3))
        staleCache.writeBytes(byteArrayOf(4, 5, 6))
        otherUserCache.parentFile?.mkdirs()
        otherUserCache.writeBytes(byteArrayOf(7, 8, 9))

        StoryVoiceCache.pruneForUser(context, "u1", setOf(voiceUrl))
        assertTrue(activeCache.isFile)
        assertTrue(!staleCache.exists())
        assertTrue(otherUserCache.isFile)

        StoryVoiceCache.clearForUser(context, "u1")
        assertTrue(!activeCache.exists())
        assertTrue(otherUserCache.isFile)
    }
}
