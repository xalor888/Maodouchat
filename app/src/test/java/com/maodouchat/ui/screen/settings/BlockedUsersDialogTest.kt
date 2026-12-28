package com.maodouchat.ui.screen.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.core.model.UserDto
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class BlockedUsersDialogTest {

    @get:Rule
    val compose = createComposeRule()

    private fun str(id: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test
    fun `filterBlockedDialogUsers matches name id and status case-insensitively`() {
        val users = listOf(
            UserDto(id = "u_1", name = "Alice", status = "busy"),
            UserDto(id = "u_2", name = "Bob", status = "Away"),
        )
        assertEquals(users, filterBlockedDialogUsers(users, "   "))
        assertEquals(listOf(users[0]), filterBlockedDialogUsers(users, "ali"))
        assertEquals(listOf(users[1]), filterBlockedDialogUsers(users, "U_2"))
        assertEquals(listOf(users[1]), filterBlockedDialogUsers(users, "away"))
        assertEquals(emptyList<UserDto>(), filterBlockedDialogUsers(users, "nomatch"))
    }

    @Test
    fun `error with empty list does not show fake empty state`() {
        compose.setContent {
            MaterialTheme {
                BlockedUsersDialog(
                    blockedUsers = emptyList(),
                    isLoading = false,
                    isUpdating = false,
                    errorMessage = "load failed",
                    onUnblock = {},
                    onRefresh = {},
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("load failed").assertIsDisplayed()
        compose.onAllNodesWithText(str(R.string.blocked_empty)).assertCountEquals(0)
    }

    @Test
    fun `search filters users and unblock forwards user id`() {
        var unblockedId: String? = null
        val alice = UserDto(id = "u_alice", name = "Alice", status = "focus")
        val bob = UserDto(id = "u_bob", name = "Bob", status = "away")
        compose.setContent {
            MaterialTheme {
                BlockedUsersDialog(
                    blockedUsers = listOf(alice, bob),
                    isLoading = false,
                    isUpdating = false,
                    errorMessage = null,
                    onUnblock = { unblockedId = it },
                    onRefresh = {},
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText(str(R.string.blocked_search_hint)).performTextInput("focus")
        compose.waitForIdle()
        compose.onNodeWithText("Alice").assertIsDisplayed()
        compose.onAllNodesWithText("Bob").assertCountEquals(0)

        compose.onNodeWithText(str(R.string.blocked_unblock)).performClick()
        assertEquals("u_alice", unblockedId)
    }

    @Test
    fun `search with no matches shows search empty message`() {
        compose.setContent {
            MaterialTheme {
                BlockedUsersDialog(
                    blockedUsers = listOf(UserDto(id = "u1", name = "Alice")),
                    isLoading = false,
                    isUpdating = false,
                    errorMessage = null,
                    onUnblock = {},
                    onRefresh = {},
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText(str(R.string.blocked_search_hint)).performTextInput("zzz")
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.blocked_search_empty)).assertIsDisplayed()
    }
}
