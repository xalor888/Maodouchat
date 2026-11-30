package com.maodouchat.ui.screen.chatdetail

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 拍照结果判定的覆盖（纯逻辑，不碰平台 API）。
 *
 * 重点覆盖**三条路径都要有明确表现**（W18 的教训：权限/失败路径如果没测过，
 * 实机上就是「按钮点了没反应」）：
 * - 拍成了 → CAPTURED；
 * - 用户按返回键 → CANCELLED（静默，不提示）；
 * - 相机没写进去 / 相机不可用 → FAILED（提示 + 删掉空文件）。
 */
class ChatDetailCameraCapturePolicyTest {

    @Test
    fun capturedWhenSuccessAndFileHasBytes() {
        assertEquals(
            ChatDetailCameraOutcome.CAPTURED,
            ChatDetailCameraCapturePolicy.outcome(success = true, fileExists = true, fileSizeBytes = 2048L),
        )
    }

    @Test
    fun cancelledWhenUserBacksOut() {
        assertEquals(
            ChatDetailCameraOutcome.CANCELLED,
            ChatDetailCameraCapturePolicy.outcome(success = false, fileExists = true, fileSizeBytes = 0L),
        )
        // 取消时文件可能压根没建出来。
        assertEquals(
            ChatDetailCameraOutcome.CANCELLED,
            ChatDetailCameraCapturePolicy.outcome(success = false, fileExists = false, fileSizeBytes = -1L),
        )
    }

    @Test
    fun failedWhenFileMissingOrEmpty() {
        assertEquals(
            ChatDetailCameraOutcome.FAILED,
            ChatDetailCameraCapturePolicy.outcome(success = true, fileExists = false, fileSizeBytes = -1L),
        )
        assertEquals(
            ChatDetailCameraOutcome.FAILED,
            ChatDetailCameraCapturePolicy.outcome(success = true, fileExists = true, fileSizeBytes = 0L),
        )
    }

    @Test
    fun unknownSizeIsNotTreatedAsFailure() {
        // 大小读不到（-1）不能判失败——否则相机明明拍好了却被当失败丢掉。
        assertEquals(
            ChatDetailCameraOutcome.CAPTURED,
            ChatDetailCameraCapturePolicy.outcome(success = true, fileExists = true, fileSizeBytes = -1L),
        )
    }

    @Test
    fun outputFileNameIsUniquePerTimestamp() {
        val first = ChatDetailCameraCapturePolicy.outputFileName(1_700_000_000_000L)
        val second = ChatDetailCameraCapturePolicy.outputFileName(1_700_000_000_001L)
        assertTrue(first.endsWith(".jpg"))
        assertTrue(first != second)
    }
}
