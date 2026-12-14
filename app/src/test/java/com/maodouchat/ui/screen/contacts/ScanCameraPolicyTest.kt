package com.maodouchat.ui.screen.contacts

import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanCameraPolicyTest {

    @Test
    fun `shouldPause is only true for ON_PAUSE and ON_STOP`() {
        val pauseEvents = setOf(Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP)
        for (event in Lifecycle.Event.values()) {
            assertEquals(
                "shouldPause($event)",
                event in pauseEvents,
                ScanCameraPolicy.shouldPause(event),
            )
        }
        assertTrue(ScanCameraPolicy.shouldPause(Lifecycle.Event.ON_PAUSE))
        assertTrue(ScanCameraPolicy.shouldPause(Lifecycle.Event.ON_STOP))
    }

    @Test
    fun `shouldResume full truth table over events camera permission scanConsumed and dialog`() {
        var checked = 0
        for (event in Lifecycle.Event.values()) {
            for (cameraGranted in booleanArrayOf(false, true)) {
                for (scanConsumed in booleanArrayOf(false, true)) {
                    for (dialogVisible in booleanArrayOf(false, true)) {
                        val expected =
                            (event == Lifecycle.Event.ON_START || event == Lifecycle.Event.ON_RESUME) &&
                                cameraGranted &&
                                !scanConsumed &&
                                !dialogVisible
                        val label =
                            "event=$event cameraGranted=$cameraGranted " +
                                "scanConsumed=$scanConsumed dialogVisible=$dialogVisible"
                        assertEquals(
                            label,
                            expected,
                            ScanCameraPolicy.shouldResume(event, cameraGranted, scanConsumed, dialogVisible),
                        )
                        checked++
                    }
                }
            }
        }
        assertEquals(Lifecycle.Event.values().size * 8, checked)
    }

    @Test
    fun `ON_START and ON_RESUME resume only when granted and neither consumed nor covered by dialog`() {
        assertTrue(
            ScanCameraPolicy.shouldResume(
                Lifecycle.Event.ON_START,
                cameraGranted = true,
                scanConsumed = false,
                dialogVisible = false,
            )
        )
        assertTrue(
            ScanCameraPolicy.shouldResume(
                Lifecycle.Event.ON_RESUME,
                cameraGranted = true,
                scanConsumed = false,
                dialogVisible = false,
            )
        )
    }

    @Test
    fun `non foreground events never resume even when idle and granted`() {
        val nonResumeEvents = listOf(
            Lifecycle.Event.ON_CREATE,
            Lifecycle.Event.ON_PAUSE,
            Lifecycle.Event.ON_STOP,
            Lifecycle.Event.ON_DESTROY,
            Lifecycle.Event.ON_ANY,
        )
        for (event in nonResumeEvents) {
            assertFalse(
                "shouldResume($event) must be false",
                ScanCameraPolicy.shouldResume(
                    event,
                    cameraGranted = true,
                    scanConsumed = false,
                    dialogVisible = false,
                ),
            )
        }
    }

    @Test
    fun `missing camera permission blocks resume on both foreground events`() {
        assertFalse(
            ScanCameraPolicy.shouldResume(
                Lifecycle.Event.ON_START,
                cameraGranted = false,
                scanConsumed = false,
                dialogVisible = false,
            )
        )
        assertFalse(
            ScanCameraPolicy.shouldResume(
                Lifecycle.Event.ON_RESUME,
                cameraGranted = false,
                scanConsumed = false,
                dialogVisible = false,
            )
        )
    }

    @Test
    fun `scanConsumed and dialogVisible are independent blockers for resume`() {
        // 互斥：只有「未消费结果」且「无弹窗」同时成立才允许 resume；
        // 任一为 true 都不得恢复，二者同时为 true 同样不得恢复。
        for (event in listOf(Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME)) {
            assertFalse(
                "$event with scanConsumed=true",
                ScanCameraPolicy.shouldResume(event, true, scanConsumed = true, dialogVisible = false),
            )
            assertFalse(
                "$event with dialogVisible=true",
                ScanCameraPolicy.shouldResume(event, true, scanConsumed = false, dialogVisible = true),
            )
            assertFalse(
                "$event with scanConsumed=true and dialogVisible=true",
                ScanCameraPolicy.shouldResume(event, true, scanConsumed = true, dialogVisible = true),
            )
            assertTrue(
                "$event with scanConsumed=false and dialogVisible=false",
                ScanCameraPolicy.shouldResume(event, true, scanConsumed = false, dialogVisible = false),
            )
        }
    }

    @Test
    fun `resume requires both scan not consumed and no dialog for every event`() {
        for (event in Lifecycle.Event.values()) {
            for (scanConsumed in booleanArrayOf(false, true)) {
                for (dialogVisible in booleanArrayOf(false, true)) {
                    val foreground = event == Lifecycle.Event.ON_START || event == Lifecycle.Event.ON_RESUME
                    val expected = foreground && !scanConsumed && !dialogVisible
                    assertEquals(
                        "event=$event scanConsumed=$scanConsumed dialogVisible=$dialogVisible",
                        expected,
                        ScanCameraPolicy.shouldResume(event, true, scanConsumed, dialogVisible),
                    )
                }
            }
        }
    }
}
