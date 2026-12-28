package com.maodouchat.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.conversation.StoryPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StoryVoiceCacheTest {

    private lateinit var context: Context
    private val voiceUrl = "https://api.example.com/api/files/story-voice/story_voice_u1_abcd1234.m4a"
    private val staleUrl = "https://api.example.com/api/files/story-voice/story_voice_u1_deadbeef.m4a"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.cacheDir, "story_voice_cache").deleteRecursively()
    }

    @After
    fun tearDown() {
        File(context.cacheDir, "story_voice_cache").deleteRecursively()
    }

    @Test
    fun `cachedFile and targetFile enforce user url and size bounds`() {
        assertNull(StoryVoiceCache.targetFile(context, "  ", voiceUrl))
        assertNull(StoryVoiceCache.targetFile(context, "u1", "file:///sdcard/a.m4a"))

        val target = StoryVoiceCache.targetFile(context, " u1 ", voiceUrl)!!
        target.parentFile!!.mkdirs()

        target.writeBytes(ByteArray(0))
        assertNull(StoryVoiceCache.cachedFile(context, "u1", voiceUrl))

        target.writeBytes(ByteArray(1) { 1 })
        assertNotNull(StoryVoiceCache.cachedFile(context, "u1", voiceUrl))

        target.writeBytes(ByteArray(StoryPolicy.MAX_VOICE_BYTES))
        assertNotNull(StoryVoiceCache.cachedFile(context, "u1", voiceUrl))

        target.writeBytes(ByteArray(StoryPolicy.MAX_VOICE_BYTES + 1))
        assertNull(StoryVoiceCache.cachedFile(context, "u1", voiceUrl))
    }

    @Test
    fun `loadOrDownload handles hit failure invalid output and cancellation`() = runTest {
        assertTrue(
            StoryVoiceCache.loadOrDownload(context, "u1", "ftp://bad/a.m4a") {
                Result.success(Unit)
            }.isFailure,
        )

        var calls = 0
        val downloaded = StoryVoiceCache.loadOrDownload(context, "u1", voiceUrl) { target ->
            calls += 1
            target.parentFile?.mkdirs()
            target.writeText("audio")
            Result.success(Unit)
        }.getOrThrow()
        assertEquals("audio", downloaded.readText())
        assertEquals(1, calls)

        val hit = StoryVoiceCache.loadOrDownload(context, "u1", voiceUrl) {
            calls += 1
            Result.failure(IllegalStateException("should not download"))
        }.getOrThrow()
        assertEquals(downloaded, hit)
        assertEquals(1, calls)

        StoryVoiceCache.clearForUser(context, "u1")
        val target = StoryVoiceCache.targetFile(context, "u1", voiceUrl)!!

        val failed = StoryVoiceCache.loadOrDownload(context, "u1", voiceUrl) { file ->
            file.parentFile?.mkdirs()
            file.writeText("partial")
            Result.failure(IllegalStateException("boom"))
        }
        assertEquals("boom", failed.exceptionOrNull()?.message)
        assertFalse(target.exists())

        val empty = StoryVoiceCache.loadOrDownload(context, "u1", voiceUrl) { file ->
            file.parentFile?.mkdirs()
            file.writeBytes(ByteArray(0))
            Result.success(Unit)
        }
        assertTrue(empty.isFailure)
        assertFalse(target.exists())

        var cancelled = false
        try {
            StoryVoiceCache.loadOrDownload(context, "u1", voiceUrl) { file ->
                file.parentFile?.mkdirs()
                file.writeText("half")
                throw CancellationException("stop")
            }
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertFalse(target.exists())
    }

    @Test
    fun `pruneForUser removes orphan tmp files stale clips and empty dirs per user`() {
        val active = StoryVoiceCache.targetFile(context, "u1", voiceUrl)!!
        val stale = StoryVoiceCache.targetFile(context, "u1", staleUrl)!!
        val orphanTmp = File(active.parentFile, "dl_orphan.tmp")
        val otherUser = StoryVoiceCache.targetFile(context, "u2", voiceUrl)!!

        active.parentFile!!.mkdirs()
        active.writeText("active")
        stale.writeText("stale")
        orphanTmp.writeText("tmp")
        otherUser.parentFile!!.mkdirs()
        otherUser.writeText("other")

        StoryVoiceCache.pruneForUser(context, "u1", setOf(voiceUrl))
        assertTrue(active.isFile)
        assertFalse(stale.exists())
        assertFalse(orphanTmp.exists())
        assertTrue(otherUser.isFile)

        StoryVoiceCache.pruneForUser(context, "u1", emptySet())
        assertFalse(active.exists())
        assertFalse(active.parentFile!!.exists())
        assertTrue(otherUser.isFile)
    }

    @Test
    fun `deleteTempRecording only deletes regular files inside cacheDir`() {
        val inside = File(context.cacheDir, "voice_rec.m4a").apply { writeText("temp") }
        val siblingDir = File(context.cacheDir.parentFile, "${context.cacheDir.name}_evil").apply { mkdirs() }
        val outside = File(siblingDir, "keep.m4a").apply { writeText("keep") }
        try {
            StoryVoiceCache.deleteTempRecording(context, null)
            StoryVoiceCache.deleteTempRecording(context, "   ")
            StoryVoiceCache.deleteTempRecording(context, outside.absolutePath)
            StoryVoiceCache.deleteTempRecording(context, "${context.cacheDir.absolutePath}/../${siblingDir.name}/keep.m4a")
            assertTrue(outside.isFile)

            StoryVoiceCache.deleteTempRecording(context, inside.absolutePath)
            assertFalse(inside.exists())
        } finally {
            siblingDir.deleteRecursively()
        }
    }
}
