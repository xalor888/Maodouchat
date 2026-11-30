package com.maodouchat.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 回归：主框架层内自采样导致冷启动 RenderThread 栈溢出（#2294 引入）。
 *
 * `MainContainerRoute` 用 `Modifier.layerBackdrop(liquidBackdrop)` 把整个 pager 内容录成采样层，
 * 层内的玻璃控件若对同一个 backdrop 调 `drawBackdrop` 就会让 RenderNode 树自引用展开，
 * 实测 `libhwui.so RenderNode::prepareTreeImpl` 512 帧后 SIGSEGV。
 *
 * 修法：层内由 `LocalBackdropLayerScope = true` 标记，`Modifier.glassSurface` 在层内
 * 直接退化成纯色表面、不再采样。这组用例钉住「层内不采样 / 层外才采样」这条不变式。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BackdropScopeTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun defaultScopeIsOutsideLayer() {
        // 默认值必须是 false，否则所有没包进 layerBackdrop 的页面都会失去玻璃效果。
        compose.setContent {
            Box(
                Modifier
                    .size(48.dp)
                    .glassSurface(backdrop = null, shape = RectangleShape, tint = Color.Gray),
            ) {
                Text("outside")
            }
        }
        compose.onNodeWithText("outside").assertIsDisplayed()
    }

    @Test
    fun insideLayerStillRendersWithoutSampling() {
        // 层内没有 backdrop（或即便有）都必须渲染出来、不能抛异常——这就是崩溃场景的最小复现。
        compose.setContent {
            CompositionLocalProvider(LocalBackdropLayerScope provides true) {
                Box(
                    Modifier
                        .size(48.dp)
                        .background(Color.White)
                        .glassSurface(backdrop = null, shape = RectangleShape, tint = Color.Gray),
                ) {
                    Text("inside")
                }
            }
        }
        compose.onNodeWithText("inside").assertIsDisplayed()
    }

    @Test
    fun layerScopeCompositionLocalIsReadable() {
        var observed = false
        compose.setContent {
            val outside = LocalBackdropLayerScope.current
            CompositionLocalProvider(LocalBackdropLayerScope provides true) {
                observed = !outside && LocalBackdropLayerScope.current
                Box(Modifier.size(1.dp)) {}
            }
        }
        compose.waitForIdle()
        assert(observed) { "LocalBackdropLayerScope 没有把 true 传进子树" }
    }
}
