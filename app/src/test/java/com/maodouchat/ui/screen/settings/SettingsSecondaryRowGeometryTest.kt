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

/**
 * 设置二级页行几何实测（第 19 轮 F 组）。
 *
 * 先量测再决定是否落地：本轮取得 MaodouListRow / SwitchRow 在
 * `w411dp-h891dp-xxhdpi` 下的实际高度，再与 TG TextSettingsCell 50dp、
 * TextCheckCell 64dp（带 value 第二行）对照。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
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

    @Test
    fun `account security info row is 50dp`() {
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

    @Test
    fun `subtitle and switch rows stay below the TG 64dp value-row ceiling`() {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(360.dp)) {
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
                }
            }
        }
        compose.waitForIdle()
        listOf("withSubtitle", "withSwitch").forEach { tag ->
            val bounds = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            val height = (bounds.bottom - bounds.top).value
            assertTrue("$tag 实际 ${height}dp，不应高于 TG TextCheckCell 64dp", height <= 64f)
        }
    }

    /**
     * 通知页三类行在 JVM 下的自然高度（第 20 轮）。
     *
     * 设备实测是 71.62dp / 91.81dp（1 行 / 2 行副标题），Robolectric 的字形盒更矮；
     * 两种口径都证明「两行副标题内容 + Mochi 15dp×2 纵向内边距 > TG 64dp」，
     * 所以通知页不强压 50/64dp。这里钉住 JVM 口径，改了行高（例如强压 64）就会红。
     */
    @Test
    fun `notification page keeps natural row heights`() {
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(360.dp)) {
                    SwitchRow(
                        title = "消息提示音",
                        subtitle = "为新消息播放声音",
                        checked = true,
                        onCheckedChange = {},
                        modifier = Modifier.testTag("switchOneLineSubtitle"),
                    )
                    MaodouListRow(
                        title = "发送测试通知",
                        subtitle = "验证当前铃声和振动设置",
                        leadingIcon = Icons.Outlined.Notifications,
                        onClick = {},
                        modifier = Modifier.testTag("iconRow"),
                    )
                }
            }
        }
        compose.waitForIdle()
        val heights = listOf("switchOneLineSubtitle", "iconRow").associateWith { tag ->
            val bounds = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            (bounds.bottom - bounds.top).value
        }
        println("notification row heights = $heights")
        assertEquals("带副标题的开关行（Mochi 自然高）", 57.33f, heights.getValue("switchOneLineSubtitle"), 0.5f)
        assertEquals("32dp 图标行保持 62dp，不被强压", 62.0f, heights.getValue("iconRow"), 0.5f)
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
