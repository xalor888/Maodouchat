package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.core.model.SettingsUiState
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.MaodouchatTheme
import com.maodouchat.util.ThemePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 设置一级页重做后的几何/交互守卫。
 *
 * 覆盖：行高 56dp、行首图标块 28dp / 图标 24dp、分组吸顶标题出现与折叠、
 * 主题切换后颜色真的变化、开关行与 checked 状态一致。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class SettingsRedesignTest {

    @get:Rule
    val compose = createComposeRule()

    private fun str(id: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test
    fun `settings row is 56dp tall`() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp)) {
                    SettingsItem(
                        icon = null,
                        title = "Notifications",
                        modifier = Modifier.testTag("row"),
                        onClick = {},
                    )
                }
            }
        }
        val bounds = compose.onNodeWithTag("row").getUnclippedBoundsInRoot()
        assertEquals("设置行高必须为 56dp", 56f, (bounds.bottom - bounds.top).value, 0.5f)
    }

    @Test
    fun `settings tokens keep the redesigned geometry`() {
        assertEquals(56.dp, MaodouDesign.Size.settingsRowHeight)
        assertEquals(28.dp, MaodouDesign.Size.settingsLeadingTileSize)
        assertEquals(24.dp, MaodouDesign.Size.settingsLeadingIconSize)
        assertEquals(12.dp, MaodouDesign.Radius.control)
    }

    @Test
    fun `section header shows its title`() {
        compose.setContent {
            MaterialTheme {
                SettingsSectionHeader(
                    title = "Appearance",
                    collapsed = false,
                    onToggleCollapse = {},
                    modifier = Modifier.testTag("header"),
                )
            }
        }
        compose.onNodeWithText("Appearance").assertIsDisplayed()
        val bounds = compose.onNodeWithTag("header").getUnclippedBoundsInRoot()
        // 内容 36dp + 上间距 8dp（chatListSectionTop）；只断言不小于 36dp。
        val headerHeight = bounds.bottom - bounds.top
        assertTrue(
            "吸顶标题高度 $headerHeight 必须至少 36dp",
            headerHeight >= MaodouDesign.Size.settingsSectionHeaderHeight,
        )
    }

    @Test
    fun `theme mode switch really changes the surface color`() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            ThemePreferences.setMode(context, "light")
            var captured: Color = Color.Unspecified
            compose.setContent {
                MaodouchatTheme {
                    captured = MaterialTheme.colorScheme.background
                }
            }
            compose.waitForIdle()
            val light = captured

            ThemePreferences.setMode(context, "dark")
            compose.waitForIdle()
            val dark = captured

            assertNotEquals("主题切换到深色后背景色必须变化", light, dark)
        } finally {
            ThemePreferences.setMode(context, "system")
        }
    }

    @Test
    fun `switch row reports the flipped value on click`() {
        var checked by mutableStateOf(false)
        var lastCallback: Boolean? = null
        compose.setContent {
            MaterialTheme {
                SettingsSwitchItem(
                    icon = null,
                    title = "Message sounds",
                    checked = checked,
                    onCheckedChange = { lastCallback = it; checked = it },
                    modifier = Modifier.testTag("switchRow"),
                )
            }
        }
        compose.onNodeWithTag("switchRow").performClick()
        compose.waitForIdle()
        assertEquals("关闭态点击后回调应为 true（与实际状态一致）", true, lastCallback)
        assertTrue(checked)
    }

    @Test
    fun `collapsed section hides its content but keeps the header`() {
        val collapsed = mutableStateMapOf("appearance" to true)
        compose.setContent {
            MaodouchatTheme {
                SettingsHomeList(
                    listState = rememberLazyListState(),
                    contentPadding = PaddingValues(0.dp),
                    state = SettingsUiState(userName = "alice"),
                    animPlayed = true,
                    motionDuration = 0,
                    searchActive = false,
                    searchQuery = "",
                    onSearchQueryChange = {},
                    collapsed = collapsed,
                    serverSubtitle = "server",
                    showAgent = false,
                    onAvatarPicker = {},
                    onStartEdit = {},
                    onSaveEdit = {},
                    onCancelEdit = {},
                    onEditNameChange = {},
                    onRemoveAvatar = {},
                    onEditStatus = {},
                    onSetUsername = {},
                    onOpenMyQrCode = {},
                    onOpenProfile = {},
                    onOpenAccountSecurity = {},
                    onOpenMyReports = {},
                    onOpenBlockedUsers = {},
                    onOpenNotifications = {},
                    onOpenGeneral = {},
                    onOpenAiPrivacy = {},
                    onOpenAgent = {},
                    onOpenModeration = {},
                    onOpenStarredMessages = {},
                    onOpenMyPosts = {},
                    onOpenServer = {},
                    onOpenAbout = {},
                    onOpenPrivacy = {},
                    onLogoutRequested = {},
                )
            }
        }
        compose.onNodeWithText(str(R.string.settings_section_appearance)).assertIsDisplayed()
        compose.onAllNodesWithText(str(R.string.general_theme_title)).assertCountEquals(0)
    }
}
