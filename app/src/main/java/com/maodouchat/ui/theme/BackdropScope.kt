package com.maodouchat.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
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
 * 这是粗粒度标记：只知道「在某层里」，不知道「是哪一层」。需要按层判断时用
 * [LocalSampledBackdropAncestors]，所有采样层都通过 [BackdropSampleLayer] /
 * [ProvideSampledBackdropScope] 自动维护。
 */
val LocalBackdropLayerScope = staticCompositionLocalOf { false }

/**
 * 当前子树外层所有 `layerBackdrop` 采样层的 backdrop，由近到远。
 *
 * 采样层可以嵌套（页面层里再套 `GlassScaffold` 的内容层），而「能否采样」取决于
 * **被采样的那一层是不是自己的祖先**：
 * - 采样祖先层 = 绘制链自引用，`RenderNode` 无限展开 → `StackOverflowError`；
 * - 采样非祖先层（兄弟层、外层页面之外的层）= 合法，应保留玻璃效果。
 *
 * 只有一个 boolean 时，嵌套第二层要么全部降级（丢玻璃），要么全部放行（栈溢出）。
 */
val LocalSampledBackdropAncestors = staticCompositionLocalOf<Set<Backdrop>> { emptySet() }

/** 两个 backdrop 是否指向同一个 `GraphicsLayer`（`rememberCombinedBackdrop` 包过的也能认出来）。 */
private fun Backdrop.samplesSameLayerAs(other: Backdrop): Boolean =
    this === other ||
        (this is LayerBackdrop && other is LayerBackdrop && graphicsLayer === other.graphicsLayer)

/**
 * 当前这层玻璃是否必须降级成纯色（不能再对 [backdrop] 采样）。
 *
 * 判据：没有 backdrop、显式层内标记、或 backdrop 是当前子树的祖先采样层。
 */
@Composable
internal fun shouldSkipBackdropSampling(backdrop: Backdrop?): Boolean {
    if (backdrop == null) return true
    if (LocalBackdropLayerScope.current) return true
    val ancestors = LocalSampledBackdropAncestors.current
    if (ancestors.isEmpty()) return false
    return ancestors.any { ancestor -> ancestor.samplesSameLayerAs(backdrop) }
}

/**
 * 把「这一层是子树的祖先采样层」提供给 [content]，不改变任何布局/修饰符顺序。
 *
 * 调用点仍需自己挂 `Modifier.layerBackdrop(backdrop)`；本函数只负责登记祖先集合，
 * 让嵌套子层能判断该不该采样。传 `null` 表示这一层没建（例如玻璃关闭），直接透传。
 */
@Composable
fun ProvideSampledBackdropScope(
    backdrop: LayerBackdrop?,
    content: @Composable () -> Unit,
) {
    val ancestors = LocalSampledBackdropAncestors.current
    val nextAncestors = remember(ancestors, backdrop) { backdrop?.let { ancestors + it } ?: ancestors }
    CompositionLocalProvider(LocalSampledBackdropAncestors provides nextAncestors) {
        content()
    }
}

/** [ProvideSampledBackdropScope] 的 Box 版本：建层 + 登记祖先一次完成。 */
@Composable
fun BackdropSampleLayer(
    backdrop: LayerBackdrop,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier = modifier.layerBackdrop(backdrop)) {
        ProvideSampledBackdropScope(backdrop) {
            content()
        }
    }
}


/**
 * 玻璃表面：层外走 [drawBackdrop]（vibrancy + blur），层内或没有 backdrop 时退回纯色表面。
 * 两种分支的 tint 完全一致，视觉只差模糊，不会闪。
 */
@Composable
fun Modifier.glassSurface(
    backdrop: Backdrop?,
    shape: Shape,
    tint: Color,
    blurRadius: Dp = 6.dp,
    fallbackTint: Color = tint,
): Modifier {
    if (shouldSkipBackdropSampling(backdrop)) {
        return this.clip(shape).background(fallbackTint)
    }
    return this.drawBackdrop(
        backdrop = backdrop!!,
        shape = { shape },
        effects = {
            vibrancy()
            blur(blurRadius.toPx())
        },
        onDrawSurface = { drawRect(tint) },
    )
}
