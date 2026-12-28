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
class StoryVideoCacheTest {

    private lateinit var context: Context
    private val videoUrl = "https://api.example.com/api/files/story-video/story_video_u1_abcd1234.mp4"
    private val staleUrl = "https://api.example.com/api/files/story-video/story_video_u1_11112222.mp4"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        StoryVideoCache.clearForUser(context, "u1")
        StoryVideoCache.clearForUser(context, "u2")
    }

    @After
    fun tearDown() {
        StoryVideoCache.clearForUser(context, "u1")
        StoryVideoCache.clearForUser(context, "u2")
    }

    @Test
    fun `cachedFile and targetFile enforce user url and size bounds`() {
        assertNull(StoryVideoCache.targetFile(context, "  ", videoUrl))
        assertNull(StoryVideoCache.targetFile(context, "u1", "file:///sdcard/a.mp4"))

        val target = StoryVideoCache.targetFile(context, " u1 ", videoUrl)!!
        target.parentFile!!.mkdirs()

        target.writeBytes(ByteArray(0))
        assertNull(StoryVideoCache.cachedFile(context, "u1", videoUrl))

        target.writeBytes(ByteArray(1) { 1 })
        assertNotNull(StoryVideoCache.cachedFile(context, "u1", videoUrl))

        target.writeBytes(ByteArray(StoryPolicy.MAX_VIDEO_BYTES))
        assertNotNull(StoryVideoCache.cachedFile(context, "u1", videoUrl))

        target.writeBytes(ByteArray(StoryPolicy.MAX_VIDEO_BYTES + 1))
        assertNull(StoryVideoCache.cachedFile(context, "u1", videoUrl))
    }

    @Test
    fun `loadOrDownload handles hit failure invalid output and cancellation`() = runTest {
        assertTrue(
            StoryVideoCache.loadOrDownload(context, "u1", "ftp://bad/a.mp4") {
                Result.success(Unit)
            }.isFailure,
        )

        var calls = 0
        val downloaded = StoryVideoCache.loadOrDownload(context, "u1", videoUrl) { target ->
            calls += 1
            target.parentFile?.mkdirs()
            target.writeText("video")
            Result.success(Unit)
        }.getOrThrow()
        assertEquals("video", downloaded.readText())
        assertEquals(1, calls)

        val hit = StoryVideoCache.loadOrDownload(context, "u1", videoUrl) {
            calls += 1
            Result.failure(IllegalStateException("should not download"))
        }.getOrThrow()
        assertEquals(downloaded, hit)
        assertEquals(1, calls)

        StoryVideoCache.clearForUser(context, "u1")
        val target = StoryVideoCache.targetFile(context, "u1", videoUrl)!!

        val failed = StoryVideoCache.loadOrDownload(context, "u1", videoUrl) { file ->
            file.parentFile?.mkdirs()
            file.writeText("partial")
            Result.failure(IllegalStateException("boom"))
        }
        assertEquals("boom", failed.exceptionOrNull()?.message)
        assertFalse(target.exists())

        val empty = StoryVideoCache.loadOrDownload(context, "u1", videoUrl) { file ->
            file.parentFile?.mkdirs()
            file.writeBytes(ByteArray(0))
            Result.success(Unit)
        }
        assertTrue(empty.isFailure)
        assertFalse(target.exists())

        var cancelled = false
        try {
            StoryVideoCache.loadOrDownload(context, "u1", videoUrl) { file ->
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
        val active = StoryVideoCache.targetFile(context, "u1", videoUrl)!!
        val stale = StoryVideoCache.targetFile(context, "u1", staleUrl)!!
        val orphanTmp = File(active.parentFile, "dl_orphan.tmp")
        val otherUser = StoryVideoCache.targetFile(context, "u2", videoUrl)!!

        active.parentFile!!.mkdirs()
        active.writeText("active")
        stale.writeText("stale")
        orphanTmp.writeText("tmp")
        otherUser.parentFile!!.mkdirs()
        otherUser.writeText("other")

        StoryVideoCache.pruneForUser(context, "u1", setOf(videoUrl))
        assertTrue(active.isFile)
        assertFalse(stale.exists())
        assertFalse(orphanTmp.exists())
        assertTrue(otherUser.isFile)

        StoryVideoCache.pruneForUser(context, "u1", emptySet())
        assertFalse(active.exists())
        assertFalse(active.parentFile!!.exists())
        assertTrue(otherUser.isFile)
    }

    @Test
    fun `deleteTempFile refuses paths outside cacheDir`() {
        val inside = File(context.cacheDir, "story_video_upload_test.mp4").apply { writeText("ok") }
        val siblingDir = File(context.cacheDir.parentFile, "${context.cacheDir.name}_evil").apply { mkdirs() }
        val outside = File(siblingDir, "keep.mp4").apply { writeText("keep") }
        try {
            StoryVideoCache.deleteTempFile(context, null)
            StoryVideoCache.deleteTempFile(context, outside)
            StoryVideoCache.deleteTempFile(context, File("${context.cacheDir.absolutePath}/../${siblingDir.name}/keep.mp4"))
            assertTrue(outside.isFile)

            StoryVideoCache.deleteTempFile(context, inside)
            assertFalse(inside.exists())
        } finally {
            siblingDir.deleteRecursively()
        }
    }
}
