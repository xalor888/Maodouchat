package com.maodouchat.ui.navigation

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.navigation.Routes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * P0-23：双栏切会话、单聊转密聊都必须创建新的 NavBackStackEntry（新 SavedStateHandle/VM），
 * 不能复用旧 chatId。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TwoPaneChatDetailNavigationTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun switchingTwoPaneChatsReplacesEntryAndCarriesMessageId() {
        lateinit var detailController: NavHostController
        compose.setContent {
            val controller = rememberNavController()
            detailController = controller
            TwoPaneDetailHost(
                detailNavController = controller,
                parentNavController = rememberNavController(),
                chatPane = { chatId -> Text("CHAT_$chatId") },
            )
        }

        compose.runOnIdle { detailController.navigateToTwoPaneChat("c1") }
        compose.onNodeWithText("CHAT_c1").assertIsDisplayed()

        compose.runOnIdle { detailController.navigateToTwoPaneChat("c2", "m2") }
        compose.onNodeWithText("CHAT_c2").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("c2", detailController.currentBackStackEntry?.arguments?.getString("chatId"))
            assertEquals("m2", detailController.currentBackStackEntry?.arguments?.getString("messageId"))
            assertEquals(
                "旧 chatId 的详情 entry 必须被替换掉（不能留在返回栈里复用 VM）",
                TwoPaneDetailRoute.EMPTY,
                detailController.previousBackStackEntry?.destination?.route,
            )
        }
    }

    @Test
    fun openingSecretChatReplacesTheNormalChatEntry() {
        lateinit var navController: NavHostController
        compose.setContent {
            val controller = rememberNavController()
            navController = controller
            NavHost(navController = controller, startDestination = "root") {
                composable("root") {
                    Button(onClick = { controller.navigateToChatDetailReplacing("normal") }) {
                        Text("OPEN_NORMAL")
                    }
                }
                composable(
                    route = Routes.CHAT_DETAIL,
                    arguments = listOf(
                        navArgument("chatId") { type = NavType.StringType },
                        navArgument("messageId") { type = NavType.StringType; nullable = true; defaultValue = null },
                    ),
                ) { entry ->
                    Text("CHAT_${entry.arguments?.getString("chatId")}")
                    Button(onClick = { controller.navigateToChatDetailReplacing("secret") }) {
                        Text("OPEN_SECRET")
                    }
                }
            }
        }

        compose.onNodeWithText("OPEN_NORMAL").performClick()
        compose.onNodeWithText("CHAT_normal").assertIsDisplayed()
        compose.onNodeWithText("OPEN_SECRET").performClick()
        compose.onNodeWithText("CHAT_secret").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals("secret", navController.currentBackStackEntry?.arguments?.getString("chatId"))
            assertEquals(
                "单聊 entry 必须被密聊 entry 替换，不能复用普通单聊 VM",
                "root",
                navController.previousBackStackEntry?.destination?.route,
            )
        }
    }
}
