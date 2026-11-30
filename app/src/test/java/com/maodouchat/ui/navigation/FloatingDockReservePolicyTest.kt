package com.maodouchat.ui.navigation

import com.maodouchat.ui.layout.WindowWidthClass
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingDockReservePolicyTest {

    @Test
    fun `landscape phone reserves a layout strip for the floating dock`() {
        assertTrue(
            reserveFloatingDockSpace(
                widthClass = WindowWidthClass.Compact,
                windowHeightDp = 411,
                floatingDock = true,
            )
        )
    }

    @Test
    fun `portrait and tablet landscape keep the floating overlay`() {
        assertFalse(
            reserveFloatingDockSpace(
                widthClass = WindowWidthClass.Compact,
                windowHeightDp = 924,
                floatingDock = true,
            )
        )
        assertFalse(
            reserveFloatingDockSpace(
                widthClass = WindowWidthClass.Expanded,
                windowHeightDp = 700,
                floatingDock = true,
            )
        )
    }

    @Test
    fun `pinned dock without floating glass keeps the old overlay`() {
        assertFalse(
            reserveFloatingDockSpace(
                widthClass = WindowWidthClass.Compact,
                windowHeightDp = 411,
                floatingDock = false,
            )
        )
    }
}
