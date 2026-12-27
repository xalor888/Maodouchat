package com.maodouchat.slim

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.domain.messaging.RemotePack
import com.maodouchat.domain.messaging.RemoteSticker
import com.maodouchat.domain.messaging.StickerFilePolicy
import com.maodouchat.domain.messaging.StickerPackInstallState
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class OnDemandStickerStoreStateTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        File(context.filesDir, "stickers").deleteRecursively()
        OnDemandStickerStore.invalidateServerState()
    }

    @Test
    fun packLocalInfo_verifies_sha_without_creating_empty_dirs() = runTest {
        val firstBytes = "sticker-one".toByteArray()
        val secondBytes = "sticker-two".toByteArray()
        val tempOne = File(context.cacheDir, "s1.tmp").apply { writeBytes(firstBytes) }
        val tempTwo = File(context.cacheDir, "s2.tmp").apply { writeBytes(secondBytes) }
        val shaOne = StickerFilePolicy.sha256(tempOne)
        val shaTwo = StickerFilePolicy.sha256(tempTwo)
        tempOne.delete()
        tempTwo.delete()

        val pack = RemotePack(
            id = "cats",
            stickers = listOf(
                RemoteSticker("s1.webp", "https://example.com/s1.webp", shaOne),
                RemoteSticker("s2.webp", "https://example.com/s2.webp", shaTwo),
            ),
        )

        val before = OnDemandStickerStore.packLocalInfo(context, pack)
        assertEquals(StickerPackInstallState.NOT_INSTALLED, before.installState)
        assertFalse(File(context.filesDir, "stickers/cats").exists())

        val packDir = File(context.filesDir, "stickers/cats").apply { mkdirs() }
        File(packDir, "s1.webp").writeBytes(firstBytes)
        File(packDir, "s2.webp").writeBytes("corrupted".toByteArray())

        val partial = OnDemandStickerStore.packLocalInfo(context, pack)
        assertEquals(StickerPackInstallState.PARTIAL, partial.installState)
        assertEquals(1, partial.cachedFiles)
        assertEquals(firstBytes.size.toLong(), partial.sizeBytes)

        File(packDir, "s2.webp").writeBytes(secondBytes)
        val installed = OnDemandStickerStore.packLocalInfo(context, pack)
        assertEquals(StickerPackInstallState.INSTALLED, installed.installState)
        assertEquals(2, installed.cachedFiles)
        assertEquals((firstBytes.size + secondBytes.size).toLong(), installed.sizeBytes)
    }

    @Test
    fun cache_stats_remove_and_clear_manage_disk_directories_safely() = runTest {
        val catsDir = File(context.filesDir, "stickers/cats").apply { mkdirs() }
        File(catsDir, "a.webp").writeBytes(ByteArray(128) { 1 })
        val orphanDir = File(context.filesDir, "stickers/orphan").apply { mkdirs() }
        File(orphanDir, "b.webp").writeBytes(ByteArray(256) { 2 })

        val initial = OnDemandStickerStore.totalCacheStats(context)
        assertEquals(2, initial.installedPackCount)
        assertEquals(384L, initial.totalCachedBytes)

        assertFalse(OnDemandStickerStore.removePack(context, ".."))
        assertTrue(OnDemandStickerStore.removePack(context, "cats"))
        assertFalse(catsDir.exists())

        val afterRemove = OnDemandStickerStore.totalCacheStats(context)
        assertEquals(1, afterRemove.installedPackCount)
        assertEquals(256L, afterRemove.totalCachedBytes)

        assertTrue(OnDemandStickerStore.clearAllCachedPacks(context))
        val afterClear = OnDemandStickerStore.totalCacheStats(context)
        assertEquals(0, afterClear.installedPackCount)
        assertEquals(0L, afterClear.totalCachedBytes)
    }
}
