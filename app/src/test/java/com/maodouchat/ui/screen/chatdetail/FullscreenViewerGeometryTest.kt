package com.maodouchat.ui.screen.chatdetail

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 全屏查看器底栏几何（第 23 轮，TG 实值对照）。
 *
 * TG 的全屏底栏没有单一固定高：`bottomLayout` 是 48dp 的**背景条**
 * （`ui/PhotoViewer.java:6075` 的 `createFrame(MATCH_PARENT, 48, ...)`），
 * 它之上叠 caption 编辑行（高度随行数/键盘变化）与视频控制条
 * （`ui/PhotoViewer.java:9657` 的 48dp）。MD 的底栏 = 提示行 + 保存/分享；
 * 能一一对应的是操作键的触摸高：TG caption 发送键是 48×48
 * （`ui/Components/PhotoViewerCaptionEnterView.java:384` 的 `createLinear(48, 48, ...)`）。
 *
 * 守卫只钉「最小触摸高 ≥ 48dp」，不钉底栏总高——底栏高度是内容自然高，
 * 与 TG 一样不固定，硬钉会裁掉 caption/提示。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class FullscreenViewerGeometryTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `image viewer save and share buttons are at least 48dp tall`() {
        compose.setContent {
            MaterialTheme {
                FullscreenImageActionBar(onSave = {}, onShare = {})
            }
        }
        compose.waitForIdle()

        val save = compose.onNodeWithTag(FULLSCREEN_SAVE_BUTTON_TAG).getUnclippedBoundsInRoot()
        val share = compose.onNodeWithTag(FULLSCREEN_SHARE_BUTTON_TAG).getUnclippedBoundsInRoot()
        assertEquals("保存键最小触摸高", 48f, (save.bottom - save.top).value, 0.2f)
        assertEquals("分享键最小触摸高", 48f, (share.bottom - share.top).value, 0.2f)
    }

    @Test
    fun `video viewer save button is at least 48dp tall`() {
        compose.setContent {
            MaterialTheme {
                FullscreenVideoActionBar(onSave = {})
            }
        }
        compose.waitForIdle()

        val save = compose.onNodeWithTag(FULLSCREEN_VIDEO_SAVE_BUTTON_TAG).getUnclippedBoundsInRoot()
        assertEquals("视频保存键最小触摸高", 48f, (save.bottom - save.top).value, 0.2f)
    }
}
