package com.maodouchat.ui.theme

import androidx.compose.foundation.background
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy

/**
 * `true` 表示当前子树正处在某个 `Modifier.layerBackdrop(...)` 的采样层**内部**。
 *
 * kyant 的 `layerBackdrop` 会在绘制时把子树录进一个 `GraphicsLayer`，而 `drawBackdrop`
 * 又会去 `drawLayer` 那个同一层。层内再对同一层采样 = 自引用，`RenderNode` 树会被无限展开
 * （实测冷启动 3 秒内 `libhwui.so RenderNode::prepareTreeImpl` 512 帧栈溢出 → SIGSEGV）。
 *
 * 所以采样层内的玻璃控件一律降级成不透明/半透明表面，只有层外的控件才真的做 backdrop 采样。
 */
val LocalBackdropLayerScope = staticCompositionLocalOf { false }

/**
 * 玻璃表面：层外走 [drawBackdrop]（vibrancy + blur），层内或没有 backdrop 时退回纯色表面。
 * 两种分支的 tint 完全一致，视觉只差模糊，不会闪。
 */
@androidx.compose.runtime.Composable
fun Modifier.glassSurface(
    backdrop: Backdrop?,
    shape: Shape,
    tint: Color,
    blurRadius: Dp = 6.dp,
    fallbackTint: Color = tint,
): Modifier {
    val insideLayer = LocalBackdropLayerScope.current
    if (backdrop == null || insideLayer) {
        return this.clip(shape).background(fallbackTint)
    }
    return this.drawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            vibrancy()
            blur(blurRadius.toPx())
        },
        onDrawSurface = { drawRect(tint) },
    )
}
