package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.theme.MaodouDesign
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 群管理几何守卫（对标 Murexide `ui/components/SettingsCard.kt`）。
 *
 * 分段设置表面是「同组共享、组间分段」的圆角：组外角 24dp、组内角 4dp；
 * 相邻表面之间只留 1dp 竖缝，左右内边距 16dp。分组标题 titleSmall + primary、
 * 左内边距 32dp。成员行 20dp 横向 / 10dp 纵向内边距、40dp 头像。
 * 这里逐项断言圆角、内边距与 token 值，防止回归到裸 dp。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class GroupManagementGeometryTest {

    @get:Rule
    val compose = createComposeRule()

    private fun CornerSize.px(): Float = toPx(Size(100f, 100f), Density(1f))

    // ─── 分段表面圆角 ───

    @Test
    fun `group settings shape rounds outer corners 24dp and inner corners 4dp`() {
        val top = groupSettingsShape(isTop = true, isBottom = false) as RoundedCornerShape
        assertEquals("顶部项上角 24dp", 24f, top.topStart.px(), 0.01f)
        assertEquals("顶部项上角 24dp", 24f, top.topEnd.px(), 0.01f)
        assertEquals("顶部项下角收内角 4dp", 4f, top.bottomStart.px(), 0.01f)
        assertEquals("顶部项下角收内角 4dp", 4f, top.bottomEnd.px(), 0.01f)

        val bottom = groupSettingsShape(isTop = false, isBottom = true) as RoundedCornerShape
        assertEquals("底部项上角收内角 4dp", 4f, bottom.topStart.px(), 0.01f)
        assertEquals("底部项上角收内角 4dp", 4f, bottom.topEnd.px(), 0.01f)
        assertEquals("底部项下角 24dp", 24f, bottom.bottomStart.px(), 0.01f)
        assertEquals("底部项下角 24dp", 24f, bottom.bottomEnd.px(), 0.01f)

        val middle = groupSettingsShape(isTop = false, isBottom = false) as RoundedCornerShape
        assertEquals("中间项四角都收内角 4dp", 4f, middle.topStart.px(), 0.01f)
        assertEquals("中间项四角都收内角 4dp", 4f, middle.bottomEnd.px(), 0.01f)

        val solo = groupSettingsShape(isTop = true, isBottom = true) as RoundedCornerShape
        assertEquals("单行四角全圆 24dp", 24f, solo.topStart.px(), 0.01f)
        assertEquals("单行四角全圆 24dp", 24f, solo.bottomEnd.px(), 0.01f)
    }

    // ─── 分段表面内边距 ───

    @Test
    fun `group settings surface has 16dp horizontal and 1dp vertical padding`() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxWidth().testTag(SURFACE_TAG)) {
                    Box(
                        Modifier
                            .groupSettingsSurface(isTop = true, isBottom = true)
                            .testTag(SURFACE_INNER_TAG),
                    )
                }
            }
        }
        compose.waitForIdle()
        val inner = compose.onNodeWithTag(SURFACE_INNER_TAG).getUnclippedBoundsInRoot()
        assertEquals("表面左内边距 16dp", 16f, inner.left.value, 0.5f)
        assertEquals("表面右内边距 16dp", 16f, 411f - inner.right.value, 0.5f)
    }

    // ─── 分组标题 ───

    @Test
    fun `group settings header pads 32dp start 16dp top 8dp bottom`() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxWidth().testTag(HEADER_TAG)) {
                    GroupSettingsHeader("群聊设置")
                }
            }
        }
        compose.waitForIdle()
        val header = compose.onNodeWithText("群聊设置").getUnclippedBoundsInRoot()
        assertEquals("标题左内边距 32dp", 32f, header.left.value, 0.5f)
        assertEquals("标题上内边距 16dp", 16f, header.top.value, 0.5f)
    }

    // ─── 成员行几何 ───

    @Test
    fun `group member row uses 20dp horizontal and 10dp vertical padding`() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxWidth().testTag(MEMBER_TAG)) {
                    Column(
                        modifier = Modifier
                            .groupSettingsSurface(isTop = true, isBottom = true)
                            .padding(
                                horizontal = MaodouDesign.Group.memberHorizontal,
                                vertical = MaodouDesign.Group.memberVertical,
                            )
                            .testTag(MEMBER_INNER_TAG),
                    ) {
                        Text("Alice")
                    }
                }
            }
        }
        compose.waitForIdle()
        val inner = compose.onNodeWithTag(MEMBER_INNER_TAG).getUnclippedBoundsInRoot()
        // 成员行自身的内边距叠在分段表面的 16dp 横向 / 1dp 纵向之上：
        // 左缘 = 16(表面) + 20(成员行) = 36dp；上缘 = 1(表面) + 10(成员行) = 11dp。
        assertEquals("成员行左缘 = 表面 16 + 行 20", 36f, inner.left.value, 0.5f)
        assertEquals("成员行上缘 = 表面 1 + 行 10", 11f, inner.top.value, 0.5f)
    }

    // ─── token 值守卫 ───

    @Test
    fun `group geometry tokens match the Murexide reference values`() {
        assertEquals("表面外圆角 24dp", 24f, MaodouDesign.Group.surfaceCorner.value, 0.01f)
        assertEquals("表面内圆角 4dp", 4f, MaodouDesign.Group.surfaceInnerCorner.value, 0.01f)
        assertEquals("标题左内边距 32dp", 32f, MaodouDesign.Group.headerStart.value, 0.01f)
        assertEquals("标题上内边距 16dp", 16f, MaodouDesign.Group.headerTop.value, 0.01f)
        assertEquals("标题下内边距 8dp", 8f, MaodouDesign.Group.headerBottom.value, 0.01f)
        assertEquals("表面横向内边距 16dp", 16f, MaodouDesign.Group.surfaceHorizontal.value, 0.01f)
        assertEquals("表面纵向缝隙 1dp", 1f, MaodouDesign.Group.surfaceVertical.value, 0.01f)
        assertEquals("设置项横向内边距 16dp", 16f, MaodouDesign.Group.itemHorizontal.value, 0.01f)
        assertEquals("设置项纵向内边距 12dp", 12f, MaodouDesign.Group.itemVertical.value, 0.01f)
        assertEquals("成员行横向内边距 20dp", 20f, MaodouDesign.Group.memberHorizontal.value, 0.01f)
        assertEquals("成员行纵向内边距 10dp", 10f, MaodouDesign.Group.memberVertical.value, 0.01f)
        assertEquals("成员头像 40dp", 40f, MaodouDesign.Group.memberAvatar.value, 0.01f)
        assertEquals("群头像 88dp", 88f, MaodouDesign.Group.avatar.value, 0.01f)
        assertEquals("设置项图标 24dp", 24f, MaodouDesign.Group.itemIcon.value, 0.01f)
        assertEquals("设置项尾箭头 20dp", 20f, MaodouDesign.Group.itemEndIcon.value, 0.01f)
    }

    private companion object {
        const val SURFACE_TAG = "groupSurface"
        const val SURFACE_INNER_TAG = "groupSurfaceInner"
        const val HEADER_TAG = "groupHeader"
        const val MEMBER_TAG = "groupMember"
        const val MEMBER_INNER_TAG = "groupMemberInner"
    }
}
