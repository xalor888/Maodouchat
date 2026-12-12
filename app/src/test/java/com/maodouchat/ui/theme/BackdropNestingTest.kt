package com.maodouchat.ui.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.vibrancy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 回归：嵌套 Backdrop 采样层导致 `StackOverflowError`。
 *
 * 真实拓扑：`MainContainerRoute` 把整个 pager 录进 `liquidBackdrop` 采样层，设置页
 * `GlassScaffold` 又在里面建了**第二层** `contentBackdrop`。页内玻璃控件从
 * `LocalLiquidGlassBackdrop` 拿到的仍是**外层 pager 的** backdrop，而它自己已经画在
 * 内层 `contentBackdrop` 的 GraphicsLayer 里——内层采样外层祖先 = 绘制链自引用，
 * `RenderNode::prepareTreeImpl` 一路递归到栈溢出。
 *
 * 旧修法只有一个 boolean（`LocalBackdropLayerScope`）：内层标 true 就全部降级（丢玻璃），
 * 不标就全部放行（栈溢出）。本测试钉住按层判断的新契约。
 *
 * 注：Robolectric 的 AGSL 解析器不认 kyant 的 `layout(color)` highlight shader，
 * 所以绘制级用例用 `highlight = null / shadow = null` 的 shader-free `drawBackdrop`，
 * 递归点（`LayerBackdrop.drawBackdrop` → `drawLayer`）与生产路径完全相同。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackdropNestingTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** 与 `glassSurface` 同一判据、同一递归点，但去掉 Robolectric 不支持的 highlight/shadow。 */
    @Composable
    private fun Modifier.testGlassSurface(backdrop: Backdrop?, tint: Color): Modifier {
        if (shouldSkipBackdropSampling(backdrop)) {
            return this.clip(RectangleShape).background(tint)
        }
        return this.drawBackdrop(
            backdrop = backdrop!!,
            shape = { RectangleShape },
            effects = { vibrancy() },
            highlight = null,
            shadow = null,
            innerShadow = null,
            onDrawSurface = { drawRect(tint) },
        )
    }

    private fun drawRoot(): Throwable? {
        val view = compose.activity.findViewById<View>(android.R.id.content)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        return runCatching { view.draw(Canvas(bitmap)) }.exceptionOrNull()
    }

    private fun Throwable.isStackOverflow(): Boolean {
        var t: Throwable? = this
        var guard = 0
        while (t != null && guard < 64) {
            if (t is StackOverflowError) return true
            t = t.cause
            guard++
        }
        return false
    }

    @Test
    fun pageLayerWithNestedGlassScaffoldDoesNotOverflow() {
        compose.setContent {
            val pageBackdrop = rememberLayerBackdrop()
            CompositionLocalProvider(
                LocalLiquidGlassEnabled provides true,
                LocalLiquidGlassBackdrop provides pageBackdrop,
            ) {
                Box(Modifier.fillMaxSize().layerBackdrop(pageBackdrop)) {
                    ProvideSampledBackdropScope(pageBackdrop) {
                        // 内层 = 设置页 GlassScaffold 自己的 contentBackdrop
                        GlassScaffold(
                            topBar = { Text("settings-top") },
                            bottomBar = { Text("settings-bottom") },
                        ) {
                            Box(
                                Modifier
                                    .size(120.dp)
                                    .testGlassSurface(pageBackdrop, Color(0xFF336699))
                            ) {
                                Text("nested-glass")
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("nested-glass").assertIsDisplayed()

        val failure = drawRoot()
        assertFalse(
            "嵌套采样层绘制时抛了 StackOverflowError（内层采样外层祖先）: $failure",
            failure != null && failure.isStackOverflow(),
        )
        if (failure != null && !failure.isStackOverflow()) throw failure
    }

    @Test
    fun threeNestedLayersRenderWithoutOverflow() {
        compose.setContent {
            val outer = rememberLayerBackdrop()
            CompositionLocalProvider(
                LocalLiquidGlassEnabled provides true,
                LocalLiquidGlassBackdrop provides outer,
            ) {
                BackdropSampleLayer(backdrop = outer, modifier = Modifier.fillMaxSize()) {
                    BackdropSampleLayer(backdrop = rememberLayerBackdrop()) {
                        BackdropSampleLayer(backdrop = rememberLayerBackdrop()) {
                            Box(Modifier.size(80.dp).testGlassSurface(outer, Color.Red)) {
                                Text("deep")
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        val failure = drawRoot()
        assertFalse(
            "三层嵌套绘制时抛了 StackOverflowError: $failure",
            failure != null && failure.isStackOverflow(),
        )
        if (failure != null && !failure.isStackOverflow()) throw failure
    }

    @Test
    fun siblingLayerStillSamplesSoGlassIsNotLost() {
        var skipForAncestor = false
        var skipForSibling = true
        var skipForNull = false
        var sibling: Backdrop? = null
        compose.setContent {
            val pageLayer = rememberLayerBackdrop()
            val siblingLayer = rememberLayerBackdrop()
            sibling = siblingLayer
            BackdropSampleLayer(backdrop = pageLayer) {
                BackdropSampleLayer(backdrop = rememberLayerBackdrop()) {
                    skipForAncestor = shouldSkipBackdropSampling(pageLayer)
                    skipForSibling = shouldSkipBackdropSampling(siblingLayer)
                    skipForNull = shouldSkipBackdropSampling(null)
                    Text("probe")
                }
            }
        }
        compose.waitForIdle()
        assertTrue("祖先层必须跳过采样，否则自引用递归", skipForAncestor)
        assertFalse("兄弟层不是祖先，应该允许采样（保留玻璃）", skipForSibling)
        assertTrue("没有 backdrop 必须降级", skipForNull)
    }

    @Test
    fun ancestorDepthIsTrackedPerLayer() {
        var depthOuter = -1
        var depthInner = -1
        var depthInnerInner = -1
        compose.setContent {
            val outer = rememberLayerBackdrop()
            BackdropSampleLayer(backdrop = outer) {
                depthOuter = LocalSampledBackdropAncestors.current.size
                BackdropSampleLayer(backdrop = rememberLayerBackdrop()) {
                    depthInner = LocalSampledBackdropAncestors.current.size
                    BackdropSampleLayer(backdrop = rememberLayerBackdrop()) {
                        depthInnerInner = LocalSampledBackdropAncestors.current.size
                        Text("depth")
                    }
                }
            }
        }
        compose.waitForIdle()
        assertEquals(1, depthOuter)
        assertEquals(2, depthInner)
        assertEquals(3, depthInnerInner)
    }

    @Test
    fun explicitLayerScopeFlagStillForcesFallback() {
        var skip = false
        compose.setContent {
            CompositionLocalProvider(LocalBackdropLayerScope provides true) {
                skip = shouldSkipBackdropSampling(rememberLayerBackdrop())
                Text("flag")
            }
        }
        compose.waitForIdle()
        assertTrue("旧 boolean 标记仍然必须生效", skip)
    }
}
