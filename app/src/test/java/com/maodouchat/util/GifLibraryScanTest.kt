package com.maodouchat.util

import com.maodouchat.domain.messaging.LocalGifItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GifLibraryScanTest {
    private fun gif(id: String) = LocalGifItem(
        id = id,
        uriString = "content://media/external/images/media/$id",
        displayName = "gif_$id.gif",
    )

    @Test
    fun `a successful scan returns the local gifs and is not marked as denied`() {
        val result = GifLibrary.classifyScan { listOf(gif("1"), gif("2")) }
        assertFalse(result.denied)
        assertEquals(2, result.items.size)
    }

    @Test
    fun `a refused scan is reported as denied instead of an empty list`() {
        // 回归：以前 `runCatching` 把 SecurityException 一起吞了，调用方拿到的
        // 是「空列表」而不是「需要权限」，于是「授予权限」看起来像死按钮。
        val result = GifLibrary.classifyScan { throw SecurityException("permission denied") }
        assertTrue(result.denied)
        assertTrue(result.items.isEmpty())
    }

    @Test
    fun `granting the permission schedules a re-scan of the local gifs`() {
        assertEquals(GifRefreshAction.RESCAN, GifLibrary.refreshAction(granted = true))
    }

    @Test
    fun `without the permission the list is cleared instead of scanned`() {
        assertEquals(GifRefreshAction.CLEAR, GifLibrary.refreshAction(granted = false))
    }

    @Test
    fun `a permission grant flips the refresh into a re-scan`() {
        // 回归：授权之前 `granted` 不是可观察状态，系统权限弹窗关掉后没人通知
        // 弹窗「权限变了」，列表就一直停在授权前的样子（要关掉弹窗再打开才看得到 GIF）。
        // 这里钉住「拿到权限 → 重扫」这条路径。
        var granted = false
        // 弹窗里是 `LaunchedEffect(granted)`：key 不变就不重跑。
        var lastKey: Boolean? = null
        var scans = 0

        fun refresh() {
            if (lastKey == granted) return
            lastKey = granted
            if (GifLibrary.refreshAction(granted) == GifRefreshAction.RESCAN) {
                scans++
            }
        }

        refresh()
        assertEquals("没权限时不该去查 MediaStore", 0, scans)

        granted = true
        refresh()
        assertEquals("拿到权限后必须重扫一次", 1, scans)

        // 权限没再变化时不应反复重扫。
        refresh()
        assertEquals(1, scans)
    }

    @Test
    fun `a re-scan after the grant reports the gifs that are now visible`() {
        var visible = emptyList<LocalGifItem>()
        val before = GifLibrary.classifyScan { visible }
        assertFalse(before.denied)
        assertTrue(before.items.isEmpty())

        // 授权后本机 GIF 可见了，重扫应当拿到它们。
        visible = listOf(gif("7"))
        val after = GifLibrary.classifyScan { visible }
        assertFalse(after.denied)
        assertEquals(1, after.items.size)
        assertEquals("gif_7.gif", after.items.first().displayName)
    }
}
