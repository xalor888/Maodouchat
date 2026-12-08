package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.component.mochi.MaodouLeadingIconTile
import com.maodouchat.ui.component.mochi.MaodouListRow
import com.maodouchat.ui.component.mochi.MaodouListSection
import com.maodouchat.ui.component.mochi.MaodouSwitchVisualOnly
import com.maodouchat.ui.theme.MaodouDesign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 设置二级页行几何实测（第 19 轮 F 组）。
 *
 * 先量测再决定是否落地：本轮取得 MaodouListRow / SwitchRow 在
 * 设备同密度 `w411dp-h891dp-420dpi`（NATIVE 图形模式）下的实际高度，再与 TG TextSettingsCell 50dp、
 * TextCheckCell 64dp（带 value 第二行）对照。
 *
 * 第 22 轮修正：原来的 `xxhdpi`（3.0）+ 默认 LEGACY 图形模式**量不了文本行高**——
 * Robolectric LEGACY 的 `Paint` 不做字体度量（`fontMetrics` 全 0、`measureText` 与字号无关），
 * 任意文本节点都退化成 35px 高。NATIVE + 设备 dpi（2.625）才能复现设备值
 * （英文通知行 71.61905dp，设备 71.62dp）。详见 `SettingsRowTextMetricsDiagnosticTest`。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class SettingsSecondaryRowGeometryTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `measure settings secondary row variants`() {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(360.dp)) {
                    MaodouListRow(
                        title = "通知",
                        onClick = {},
                        modifier = Modifier.testTag("singleLine"),
                    )
                    MaodouListRow(
                        title = "声音",
                        subtitle = "消息提示音",
                        onClick = {},
                        modifier = Modifier.testTag("withSubtitle"),
                    )
                    SwitchRow(
                        title = "新消息",
                        subtitle = "接收新消息通知",
                        checked = true,
                        onCheckedChange = {},
                        modifier = Modifier.testTag("withSwitch"),
                    )
                    MaodouListRow(
                        title = "账号",
                        value = "123456",
                        chevron = false,
                        modifier = Modifier.testTag("valueOnly"),
                    )
                }
            }
        }
        compose.waitForIdle()
        listOf("singleLine", "withSubtitle", "withSwitch", "valueOnly").forEach { tag ->
            val bounds = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            println("$tag height = ${(bounds.bottom - bounds.top).value}dp")
        }
    }

    @Test
    fun `measure leading icon tile and title inset`() {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(360.dp)) {
                    MaodouListRow(
                        title = "同步",
                        leadingIcon = Icons.Outlined.Notifications,
                        onClick = {},
                        modifier = Modifier.testTag("withIcon"),
                    )
                    MaodouListRow(
                        title = "无图标",
                        onClick = {},
                        modifier = Modifier.testTag("plainRow"),
                    )
                    MaodouLeadingIconTile(
                        icon = Icons.Outlined.Notifications,
                        modifier = Modifier.testTag("iconTile"),
                    )
                }
            }
        }
        compose.waitForIdle()
        val row = compose.onNodeWithTag("withIcon").getUnclippedBoundsInRoot()
        val tile = compose.onNodeWithTag("iconTile").getUnclippedBoundsInRoot()
        val title = compose.onNodeWithText("同步", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val plainTitle = compose.onNodeWithText("无图标", useUnmergedTree = true).getUnclippedBoundsInRoot()
        println("withIcon height = ${(row.bottom - row.top).value}dp")
        println("iconTile = ${(tile.right - tile.left).value}dp")
        println("title left = ${title.left.value}dp")
        println("plain title left = ${plainTitle.left.value}dp")
    }

    @Test
    fun `measure section header geometry`() {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(360.dp)) {
                    MaodouListSection(
                        header = "分组标题",
                        modifier = Modifier
                            .padding(horizontal = MaodouDesign.Spacing.screenHorizontal)
                            .testTag("section"),
                    ) {
                        MaodouListRow(title = "一行", value = "值", chevron = false)
                    }
                }
            }
        }
        compose.waitForIdle()
        val section = compose.onNodeWithTag("section").getUnclippedBoundsInRoot()
        val header = compose.onNodeWithText("分组标题").getUnclippedBoundsInRoot()
        val rowText = compose.onNodeWithText("一行", useUnmergedTree = true).getUnclippedBoundsInRoot()
        println("section height = ${(section.bottom - section.top).value}dp")
        println("header top = ${header.top.value}dp height = ${(header.bottom - header.top).value}dp left = ${header.left.value}dp")
        println("first row title top = ${rowText.top.value}dp left = ${rowText.left.value}dp")
    }

    @Test
    fun `measure switch geometry`() {
        compose.setContent {
            MaterialTheme {
                androidx.compose.foundation.layout.Box(Modifier.testTag("switch")) {
                    MaodouSwitchVisualOnly(checked = true)
                }
            }
        }
        compose.waitForIdle()
        val bounds = compose.onNodeWithTag("switch").getUnclippedBoundsInRoot()
        println("switch = ${(bounds.right - bounds.left).value}dp x ${(bounds.bottom - bounds.top).value}dp")
    }

    /**
     * `jvm-anchor`：账号安全 `InfoRow` 的 50dp 只有 JVM 锚点，**尚未设备复核**
     * （第 22 轮 `emulator-5556` 因 AVD 单实例锁无法启动，`emulator-5558` 上装的是
     * 第 19 轮 50dp 提交之前的旧 APK）。这里断言的是「代码里确实是 50dp」，
     * 不是「设备上量到 50dp」。设备复核完成后才能升级为设备一致。
     */
    @Test
    fun `jvm-anchor account security info row is 50dp`() {
        compose.setContent {
            MaterialTheme {
                androidx.compose.foundation.layout.Box(
                    Modifier
                        .width(360.dp)
                        .testTag("infoRow")
                ) {
                    InfoRow(label = "账号", value = "123456")
                }
            }
        }
        compose.waitForIdle()
        val row = compose.onNodeWithTag("infoRow").getUnclippedBoundsInRoot()
        assertEquals("账号安全信息行高", 50f, (row.bottom - row.top).value, 0.5f)
    }

    /**
     * 第 22 轮修正：这条守卫原来的「≤64dp」上限与设备实测冲突，而且比它更松。
     *
     * 设备 emulator-5556（420dpi）上带单行副标题的行是 188px = **71.62dp**，
     * 双行副标题是 241px = **91.81dp**；NATIVE/420dpi 下英文文案逐项复现。
     * TG `TextCheckCell` 的 64dp 是 `MEASURE_SPEC.EXACTLY` 硬压的 value 行，
     * Maodou 的 title+subtitle 自然高本来就高于它，继续断言「≤64」只会逼人裁切内容。
     * 这里改成**钉死设备实测值**（±0.2dp），比原来的「≤64」范围更窄、更严格。
     */
    @Test
    fun `subtitle and switch rows match the device 71_62 and 91_81 dp`() {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(360.dp)) {
                    MaodouListRow(
                        title = "Message sounds",
                        subtitle = "Play a sound for new messages",
                        onClick = {},
                        modifier = Modifier.testTag("withSubtitle"),
                    )
                    SwitchRow(
                        title = "Allow message notifications",
                        subtitle = "When off, banners and sounds are disabled",
                        checked = true,
                        onCheckedChange = {},
                        modifier = Modifier.testTag("withSwitch"),
                    )
                }
            }
        }
        compose.waitForIdle()
        listOf("withSubtitle" to 71.619f, "withSwitch" to 91.810f).forEach { (tag, expected) ->
            val bounds = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            val height = (bounds.bottom - bounds.top).value
            assertEquals("$tag 设备口径行高", expected, height, 0.2f)
        }
    }

    /**
     * 通知页三类行在设备口径下的自然高度（第 22 轮重锚）。
     *
     * 设备（emulator 420dpi）实测：带开关+单行副标题 188px=71.62dp、
     * 带开关+双行副标题 241px=91.81dp、32dp 图标+单行副标题 188px=71.62dp。
     * NATIVE 图形模式 + 420dpi + 英文文案逐项复现（71.61905 / 91.8095 / 71.619）。
     * 两行副标题内容 + Mochi 15dp×2 纵向内边距 > TG 64dp，所以通知页不强压 50/64dp。
     * 若有人把行压到 50/64，测试立刻变红。
     */
    @Test
    fun `notification page keeps natural row heights`() {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(360.dp)) {
                    SwitchRow(
                        title = "Message sounds",
                        subtitle = "Play a sound for new messages",
                        checked = true,
                        onCheckedChange = {},
                        modifier = Modifier.testTag("switchOneLineSubtitle"),
                    )
                    SwitchRow(
                        title = "Allow message notifications",
                        subtitle = "When off, banners and sounds are disabled",
                        checked = true,
                        onCheckedChange = {},
                        modifier = Modifier.testTag("switchTwoLineSubtitle"),
                    )
                    MaodouListRow(
                        title = "Silent notifications",
                        subtitle = "Show messages without sound",
                        leadingIcon = Icons.Outlined.Notifications,
                        onClick = {},
                        modifier = Modifier.testTag("iconRow"),
                    )
                }
            }
        }
        compose.waitForIdle()
        val heights = listOf("switchOneLineSubtitle", "switchTwoLineSubtitle", "iconRow").associateWith { tag ->
            val bounds = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            (bounds.bottom - bounds.top).value
        }
        println("notification row heights = $heights")
        assertEquals("单行副标题开关行（设备 71.62dp）", 71.619f, heights.getValue("switchOneLineSubtitle"), 0.2f)
        assertEquals("双行副标题开关行（设备 91.81dp）", 91.810f, heights.getValue("switchTwoLineSubtitle"), 0.2f)
        assertEquals("32dp 图标单行副标题行（设备 71.62dp）", 71.619f, heights.getValue("iconRow"), 0.2f)
    }

    /**
     * 通知页不给行强压 50/64dp：两行内容 + Mochi 15dp×2 纵向内边距在设备上是 71.9dp，
     * 强压 64dp 会裁掉 7.9dp。这条源码守卫让「回退到强压」立刻变红。
     */
    @Test
    fun `notification page rows are not forced to a fixed height`() {
        val file = listOf(
            java.io.File("src/main/java/com/maodouchat/ui/screen/settings/SettingsNotification.kt"),
            java.io.File("app/src/main/java/com/maodouchat/ui/screen/settings/SettingsNotification.kt"),
        ).firstOrNull { it.exists() } ?: error("找不到 SettingsNotification.kt")
        val source = file.readText()
        assertTrue(
            "通知页不应给行加固定高度（50/64dp 会裁切两行内容）",
            !source.contains("Modifier.height(") && !source.contains("heightIn("),
        )
    }
}
