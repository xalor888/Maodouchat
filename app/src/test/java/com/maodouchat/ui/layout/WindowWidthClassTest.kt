package com.maodouchat.ui.layout

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 宽度分级（`ui/layout/WindowWidthClass.kt`）的单测。
 *
 * 覆盖三档断点的**每一个边界点**：599/600/839/840。
 * 纯宽度分级是唯一真源，这里把边界钉死，避免以后有人改断点时静默改变平板行为。
 */
class WindowWidthClassTest {

    @Test
    fun `compact covers everything below 600dp`() {
        assertEquals(WindowWidthClass.Compact, windowWidthClassFor(0))
        assertEquals(WindowWidthClass.Compact, windowWidthClassFor(320))
        assertEquals(WindowWidthClass.Compact, windowWidthClassFor(411))
        assertEquals(WindowWidthClass.Compact, windowWidthClassFor(599))
    }

    @Test
    fun `medium starts exactly at 600dp`() {
        assertEquals(WindowWidthClass.Medium, windowWidthClassFor(600))
        assertEquals(WindowWidthClass.Medium, windowWidthClassFor(720))
        assertEquals(WindowWidthClass.Medium, windowWidthClassFor(839))
    }

    @Test
    fun `expanded starts exactly at 840dp`() {
        assertEquals(WindowWidthClass.Expanded, windowWidthClassFor(840))
        assertEquals(WindowWidthClass.Expanded, windowWidthClassFor(1024))
        assertEquals(WindowWidthClass.Expanded, windowWidthClassFor(1600))
    }

    @Test
    fun `boundary points are exactly where the thresholds say`() {
        assertEquals(WindowWidthClass.Compact, windowWidthClassFor(599))
        assertEquals(WindowWidthClass.Medium, windowWidthClassFor(600))
        assertEquals(WindowWidthClass.Medium, windowWidthClassFor(839))
        assertEquals(WindowWidthClass.Expanded, windowWidthClassFor(840))
    }

    @Test
    fun `effective class keeps a tablet in its width bucket`() {
        // 平板竖屏 900×1280dp：宽度够 Expanded，高度也够 → 保持 Expanded。
        assertEquals(WindowWidthClass.Expanded, effectiveWindowWidthClass(900, 1280))
        // 平板横屏 1280×800dp → Expanded。
        assertEquals(WindowWidthClass.Expanded, effectiveWindowWidthClass(1280, 800))
        // 小平板竖屏 800×1280dp → Medium。
        assertEquals(WindowWidthClass.Medium, effectiveWindowWidthClass(800, 1280))
    }

    @Test
    fun `phone landscape is demoted back to compact`() {
        // 1080×2400 @420dpi → 竖屏 411×914dp，横屏 914×411dp。
        // 纯宽度分级会判成 Expanded，但手机横屏必须保持单栏。
        assertEquals(WindowWidthClass.Expanded, windowWidthClassFor(914))
        assertEquals(WindowWidthClass.Compact, effectiveWindowWidthClass(914, 411))
        // 更宽的手机横屏（1000×360dp）同样压回 Compact。
        assertEquals(WindowWidthClass.Compact, effectiveWindowWidthClass(1000, 360))
        // 中等宽度的手机横屏（800×360dp → 纯宽度是 Medium）也压回 Compact。
        assertEquals(WindowWidthClass.Medium, windowWidthClassFor(800))
        assertEquals(WindowWidthClass.Compact, effectiveWindowWidthClass(800, 360))
    }

    @Test
    fun `phone portrait stays compact`() {
        assertEquals(WindowWidthClass.Compact, effectiveWindowWidthClass(411, 914))
        assertEquals(WindowWidthClass.Compact, effectiveWindowWidthClass(360, 800))
    }

    @Test
    fun `only expanded uses the wide shell and the two pane`() {
        assertFalse(WindowWidthClass.Compact.usesWideShell)
        assertTrue(WindowWidthClass.Medium.usesWideShell)
        assertTrue(WindowWidthClass.Expanded.usesWideShell)

        assertFalse(WindowWidthClass.Compact.supportsTwoPane)
        assertFalse(WindowWidthClass.Medium.supportsTwoPane)
        assertTrue(WindowWidthClass.Expanded.supportsTwoPane)
    }
}
