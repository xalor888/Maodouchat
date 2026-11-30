package com.maodouchat.ui.navigation

import androidx.compose.material3.Text
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.navigation.Routes
import com.maodouchat.ui.layout.WindowWidthClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 宽屏外壳（`ui/navigation/AdaptiveShell.kt`）+ 双栏详情宿主
 * （`ui/navigation/TwoPaneDetailHost.kt`）的行为回归测试。
 *
 * 三条要钉死的行为：
 * 1. Compact 只画列表栏（左栏），不画右栏详情；
 * 2. Expanded 同时画左右两栏；
 * 3. **宽度分级切换不重建详情宿主**——右栏打开的会话在
 *    Compact → Expanded 来回切之后仍然停在原处（旋转屏幕不丢聊天位置）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AdaptiveShellLayoutTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `compact renders the list pane only`() {
        compose.setContent {
            AdaptiveShell(
                widthClass = WindowWidthClass.Compact,
                selectedTab = 0,
                onTabSelected = {},
                listPane = { Text("LIST_PANE") },
                detailPane = { Text("DETAIL_PANE") },
            )
        }
        compose.onNodeWithText("LIST_PANE").assertIsDisplayed()
        compose.onNodeWithText("DETAIL_PANE").assertDoesNotExist()
    }

    @Test
    fun `medium renders the rail and the list pane but no detail pane`() {
        compose.setContent {
            AdaptiveShell(
                widthClass = WindowWidthClass.Medium,
                selectedTab = 0,
                onTabSelected = {},
                listPane = { Text("LIST_PANE") },
                detailPane = { Text("DETAIL_PANE") },
            )
        }
        compose.onNodeWithText("LIST_PANE").assertIsDisplayed()
        compose.onNodeWithText("DETAIL_PANE").assertDoesNotExist()
    }

    @Test
    fun `expanded renders both panes`() {
        compose.setContent {
            AdaptiveShell(
                widthClass = WindowWidthClass.Expanded,
                selectedTab = 0,
                onTabSelected = {},
                listPane = { Text("LIST_PANE") },
                detailPane = { Text("DETAIL_PANE") },
            )
        }
        compose.onNodeWithText("LIST_PANE").assertIsDisplayed()
        compose.onNodeWithText("DETAIL_PANE").assertIsDisplayed()
    }

    @Test
    fun `the right pane shows the empty state until a chat is picked`() {
        compose.setContent {
            val detailController = rememberNavController()
            val parentController = rememberNavController()
            AdaptiveShell(
                widthClass = WindowWidthClass.Expanded,
                selectedTab = 0,
                onTabSelected = {},
                listPane = { Text("LIST_PANE") },
                detailPane = {
                    TwoPaneDetailHost(
                        detailNavController = detailController,
                        parentNavController = parentController,
                        chatPane = { chatId -> Text("CHAT_$chatId") },
                    )
                },
            )
        }
        val emptyTitle = ApplicationProvider.getApplicationContext<android.content.Context>()
            .getString(R.string.two_pane_empty_title)
        compose.onNodeWithText(emptyTitle).assertIsDisplayed()
    }

    @Test
    fun `switching the width class keeps the chat open in the right pane`() {
        lateinit var widthClass: MutableState<WindowWidthClass>
        lateinit var detailController: NavHostController
        compose.setContent {
            // 与 MainContainerRoute 同构：详情控制器在**宽度分级分支之外**创建，
            // 这样分级切换 / 旋转屏幕都不会重建它。
            val controller = rememberNavController()
            detailController = controller
            val state = remember { mutableStateOf(WindowWidthClass.Expanded) }
            widthClass = state
            val parentController = rememberNavController()
            AdaptiveShell(
                widthClass = state.value,
                selectedTab = 0,
                onTabSelected = {},
                listPane = { Text("LIST_PANE") },
                detailPane = {
                    TwoPaneDetailHost(
                        detailNavController = controller,
                        parentNavController = parentController,
                        chatPane = { chatId -> Text("CHAT_$chatId") },
                    )
                },
            )
        }

        // 右栏打开一个会话
        compose.runOnIdle {
            detailController.navigate(Routes.chatDetailTwoPane("c1")) { launchSingleTop = true }
        }
        compose.onNodeWithText("CHAT_c1").assertIsDisplayed()
        val originalController = detailController

        // 切到 Compact：右栏不画了，但控制器目的地不变（没重建）
        compose.runOnIdle { widthClass.value = WindowWidthClass.Compact }
        compose.onNodeWithText("DETAIL_PANE").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(Routes.CHAT_DETAIL_TWO_PANE, detailController.currentDestination?.route)
        }

        // 切回 Expanded：会话仍在右栏原位（旋转屏幕不丢聊天位置）
        compose.runOnIdle { widthClass.value = WindowWidthClass.Expanded }
        compose.onNodeWithText("CHAT_c1").assertIsDisplayed()
        compose.runOnIdle {
            // 同一个控制器实例：宽度分级切换没有重建详情宿主
            assertSame(originalController, detailController)
            assertEquals(Routes.CHAT_DETAIL_TWO_PANE, detailController.currentDestination?.route)
        }
    }
}
