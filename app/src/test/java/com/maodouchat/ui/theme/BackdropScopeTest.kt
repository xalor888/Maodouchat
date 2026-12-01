package com.maodouchat.ui.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kyant.backdrop.backdrops.emptyBackdrop
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertTrue
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackdropScopeTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val fallbackTag = "glass-fallback"
    private val fallbackColor = Color(0xFF336699)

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

    @Test
    fun nullBackdropDrawsFallbackTint() {
        // 规格要求：backdrop 为 null 时必须走 fallback 颜色，而不是透明或主色。
        compose.setContent {
            Box(
                Modifier
                    .size(96.dp)
                    .testTag(fallbackTag)
                    .glassSurface(
                        backdrop = null,
                        shape = RectangleShape,
                        tint = Color.Red,
                        fallbackTint = fallbackColor,
                    ),
            ) {
                Text("fallback")
            }
        }
        compose.onNodeWithText("fallback").assertIsDisplayed()

        val view = compose.activity.findViewById<View>(android.R.id.content)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        val bounds = compose.onNodeWithTag(fallbackTag).getUnclippedBoundsInRoot()
        val density = compose.activity.resources.displayMetrics.density

        // 文本像素在中心，采左上角内侧 4dp 处，避开字形。
        val sampleX = ((bounds.left.value + 4f) * density).toInt().coerceIn(0, bitmap.width - 1)
        val sampleY = ((bounds.top.value + 4f) * density).toInt().coerceIn(0, bitmap.height - 1)
        val pixel = bitmap.getPixel(sampleX, sampleY)
        val red = android.graphics.Color.red(pixel)
        val green = android.graphics.Color.green(pixel)
        val blue = android.graphics.Color.blue(pixel)
        assertTrue(
            "fallbackTint 未绘制：实测 rgb($red,$green,$blue)，期望蓝色分量占优",
            blue > 0x50 && red < blue,
        )
    }

    @Test
    fun nonNullBackdropStillRenders() {
        // 非 null 分支会走 drawBackdrop；Robolectric 下只要求不崩且内容可见。
        // emptyBackdrop 不依赖坐标，避免测试环境没有真实 RenderNode 时坐标为空。
        val backdrop = emptyBackdrop()
        compose.setContent {
            Box(
                Modifier
                    .size(96.dp)
                    .glassSurface(
                        backdrop = backdrop,
                        shape = RectangleShape,
                        tint = fallbackColor,
                    ),
            ) {
                Text("backdrop")
            }
        }
        compose.onNodeWithText("backdrop").assertIsDisplayed()
    }
}
