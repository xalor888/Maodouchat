package com.maodouchat.perf

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.theme.MaodouDesign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * `MaodouButton` 的结构与像素守卫（第 12 轮）。
 *
 * 1. `buttonAddsAtMostFourScopesOverBareText`：M3 `TextButton` → `Button` → `Surface` 两层包装
 *    + 两层 `CompositionLocalProvider`，一个按钮在卡片里要付 10 个额外 scope（§15.6）。
 *    这里把上限钉在 4：按钮自己 1 + 一次 `CompositionLocalProvider` 1 + `Box` 1 + `Row` 1。
 * 2. `allStylesDrawIdenticalPixelsToMaterial3Buttons`：自绘 `Box` 必须与 M3 的 `Button` /
 *    `FilledTonalButton` / `OutlinedButton` / `TextButton` **逐像素一致**。参考实现是旧的
 *    M3 调用链，原样留在测试里作为像素契约。
 * 3. `localTextStyleIsMergedNotOverwritten`：M3 的 `ProvideContentColorTextStyle` 是
 *    `LocalTextStyle.current.merge(labelLarge)`；直接 provide `labelLarge` 会把调用方设的
 *    文字颜色丢掉。用红色 `bodyLarge` 包一层，再逐像素比对两种实现的按钮。
 *
 * 绘制方式与 [ChatDetailRowDecorationPixelTest] 相同：Robolectric NATIVE 图形模式下把
 * `ComposeView` 直接画进 Bitmap（`captureToImage()` 在 Robolectric 下会超时）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MaodouButtonRenderTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    // ── 1. scope 计数 ──

    @Test
    fun buttonAddsAtMostFourScopesOverBareText() {
        var mode by mutableIntStateOf(0)
        compose.setContent {
            MaterialTheme {
                key(mode) {
                    if (mode == 0) {
                        Text(BUTTON_LABEL)
                    } else {
                        MaodouButton(onClick = {}, style = MaodouButtonStyle.Text) { Text(BUTTON_LABEL) }
                    }
                }
            }
        }
        compose.waitForIdle()
        val counter = RecompositionCounter()
        counter.attach(compose)

        // 必须交替切换：同一个值再写一次不会让任何 scope 重进（读数为 0）。
        val text = mutableListOf<Int>()
        val button = mutableListOf<Int>()
        repeat(3) {
            counter.reset()
            mode = 1
            compose.waitForIdle()
            button += counter.scopeEnters
            counter.reset()
            mode = 0
            compose.waitForIdle()
            text += counter.scopeEnters
        }
        counter.close()
        val overhead = button.min() - text.min()
        RenderReport.record(
            "maodou_button_scope_overhead",
            overhead,
            "scope_enters",
            "jvm-robolectric",
            "MaodouButton(Text) cold composition minus bare Text: ${button.min()} - ${text.min()}",
        )
        assertTrue(
            "MaodouButton(Text) 比裸 Text 多 $overhead 个 scope（Text=$text，Button=$button），上限 $BUTTON_SCOPE_OVERHEAD_CAP",
            overhead <= BUTTON_SCOPE_OVERHEAD_CAP,
        )
    }

    // ── 2/3. 像素 ──

    private data class Case(val id: String, val style: MaodouButtonStyle, val enabled: Boolean)

    private val cases = listOf(
        Case("filled", MaodouButtonStyle.Filled, enabled = true),
        Case("tonal", MaodouButtonStyle.Tonal, enabled = true),
        Case("outlined", MaodouButtonStyle.Outlined, enabled = true),
        Case("text", MaodouButtonStyle.Text, enabled = true),
        Case("destructive", MaodouButtonStyle.Destructive, enabled = true),
        Case("filled_disabled", MaodouButtonStyle.Filled, enabled = false),
        Case("text_disabled", MaodouButtonStyle.Text, enabled = false),
    )

    /** 旧实现：M3 按钮 + 胶囊形状 + MaodouButton 的默认参数一字不改。 */
    @Composable
    private fun ReferenceButton(style: MaodouButtonStyle, enabled: Boolean, content: @Composable RowScope.() -> Unit) {
        val shape = MaodouDesign.DesignShapes.capsule
        val modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.compactButtonHeight)
        when (style) {
            MaodouButtonStyle.Filled -> Button(
                onClick = {},
                modifier = modifier,
                enabled = enabled,
                shape = shape,
                contentPadding = ButtonDefaults.ContentPadding,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                content = content,
            )
            MaodouButtonStyle.Tonal -> FilledTonalButton(
                onClick = {},
                modifier = modifier,
                enabled = enabled,
                shape = shape,
                contentPadding = ButtonDefaults.ContentPadding,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
                content = content,
            )
            MaodouButtonStyle.Outlined -> OutlinedButton(
                onClick = {},
                modifier = modifier,
                enabled = enabled,
                shape = shape,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                contentPadding = ButtonDefaults.ContentPadding,
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                content = content,
            )
            MaodouButtonStyle.Text -> TextButton(
                onClick = {},
                modifier = modifier,
                enabled = enabled,
                shape = shape,
                contentPadding = ButtonDefaults.ContentPadding,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.primary,
                ),
                content = content,
            )
            MaodouButtonStyle.Destructive -> Button(
                onClick = {},
                modifier = modifier,
                enabled = enabled,
                shape = shape,
                contentPadding = ButtonDefaults.ContentPadding,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                content = content,
            )
        }
    }

    @Composable
    private fun CaseContent() {
        Icon(
            Icons.Outlined.ChatBubbleOutline,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(BUTTON_LABEL, maxLines = 1)
    }

    @Composable
    private fun ButtonUnderTest(case: Case, useReference: Boolean) {
        if (useReference) {
            ReferenceButton(case.style, case.enabled) { CaseContent() }
        } else {
            MaodouButton(onClick = {}, enabled = case.enabled, style = case.style) { CaseContent() }
        }
    }

    private fun capture(): Bitmap {
        compose.waitForIdle()
        var shot: Bitmap? = null
        compose.activityRule.scenario.onActivity { activity ->
            val root = activity.findViewById<android.view.ViewGroup>(android.R.id.content)
            val composeView = root.getChildAt(0) as ComposeView
            val bitmap = Bitmap.createBitmap(composeView.width, composeView.height, Bitmap.Config.ARGB_8888)
            composeView.draw(Canvas(bitmap))
            shot = bitmap
        }
        return requireNotNull(shot) { "ComposeView 没有画出来" }
    }

    /**
     * 同一个 `Box` 原点、同一份内容、逐帧切换「旧实现 / 新实现」，两次都画在完全相同的
     * 亚像素位置——这样抗锯齿不会有 1 LSB 的差异，剩下的差异才是实现差异。
     */
    private fun assertIdenticalRendering(cases: List<Case>, wrap: (@Composable (@Composable () -> Unit) -> Unit)? = null) {
        var index by mutableIntStateOf(0)
        var useReference by mutableIntStateOf(1)
        compose.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize().background(Color.White)) {
                    val body: @Composable () -> Unit = {
                        ButtonUnderTest(cases[index], useReference == 1)
                    }
                    if (wrap != null) wrap(body) else body()
                }
            }
        }
        compose.waitForIdle()

        cases.forEachIndexed { i, case ->
            index = i
            useReference = 1
            compose.waitForIdle()
            val ref = capture()
            useReference = 0
            compose.waitForIdle()
            val new = capture()
            assertEquals("${case.id}: 尺寸不一致", ref.width to ref.height, new.width to new.height)
            var diff = 0
            var first = -1
            for (y in 0 until ref.height) {
                for (x in 0 until ref.width) {
                    if (ref.getPixel(x, y) != new.getPixel(x, y)) {
                        diff++
                        if (first < 0) first = y * ref.width + x
                    }
                }
            }
            val detail = if (first >= 0) {
                val x = first % ref.width
                val y = first / ref.width
                "首个差异 ($x,$y) ref=#${ref.getPixel(x, y).toUInt().toString(16)} new=#${new.getPixel(x, y).toUInt().toString(16)}"
            } else {
                ""
            }
            assertEquals("${case.id}: 与 M3 参考像素不一致，共 $diff 个像素。$detail", 0, diff)
            val painted = (0 until ref.height).sumOf { y ->
                (0 until ref.width).count { x -> ref.getPixel(x, y) != android.graphics.Color.WHITE }
            }
            assertTrue("${case.id}: 画面上没有任何非白像素，像素比较没有意义", painted > 100)
        }
    }

    @Test
    fun allStylesDrawIdenticalPixelsToMaterial3Buttons() {
        assertIdenticalRendering(cases)
    }

    @Test
    fun localTextStyleIsMergedNotOverwritten() {
        assertIdenticalRendering(cases.filter { it.style == MaodouButtonStyle.Text }) { content ->
            ProvideTextStyle(
                MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.error),
            ) { content() }
        }
    }

    companion object {
        private const val BUTTON_LABEL = "评论 128"

        /**
         * 旧实现（M3 `TextButton`）比裸 `Text` 多 10 个 scope；本轮压到 4 后钉死（只许降）。
         * 注意：这个上限只覆盖 `MaodouButton` 自己的机制，调用方内容（`Text`）不计入。
         */
        const val BUTTON_SCOPE_OVERHEAD_CAP = 4
    }
}
