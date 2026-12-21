package com.maodouchat.ui.screen.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.core.model.PresenceExceptionsDto
import com.maodouchat.core.model.UserDto
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class PresenceExceptionsTest {

    @get:Rule
    val compose = createComposeRule()

    private fun str(id: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test
    fun `buildPresenceExceptionModes trims skips blanks and gives deny precedence`() {
        val modes = buildPresenceExceptionModes(
            allow = listOf(" u1 ", "u2", "", "u1"),
            deny = listOf("u2", " u3 ", "   "),
        )
        assertEquals(
            mapOf(
                "u1" to PresenceExceptionMode.ALLOW,
                "u2" to PresenceExceptionMode.DENY,
                "u3" to PresenceExceptionMode.DENY,
            ),
            modes,
        )
        assertEquals(PresenceExceptionMode.ALLOW, presenceExceptionModeFor(" u1 ", modes))
        assertEquals(PresenceExceptionMode.DENY, presenceExceptionModeFor("u2", modes))
        assertEquals(PresenceExceptionMode.DEFAULT, presenceExceptionModeFor("u9", modes))
    }

    @Test
    fun `withPresenceExceptionMode removes key on default and ignores blank id`() {
        val initial = mapOf("u1" to PresenceExceptionMode.ALLOW)
        val updated = withPresenceExceptionMode(initial, "u2", PresenceExceptionMode.DENY)
        assertEquals(
            mapOf(
                "u1" to PresenceExceptionMode.ALLOW,
                "u2" to PresenceExceptionMode.DENY,
            ),
            updated,
        )
        val cleared = withPresenceExceptionMode(updated, " u1 ", PresenceExceptionMode.DEFAULT)
        assertEquals(mapOf("u2" to PresenceExceptionMode.DENY), cleared)
        assertEquals(cleared, withPresenceExceptionMode(cleared, "   ", PresenceExceptionMode.ALLOW))
    }

    @Test
    fun `buildPresenceExceptionsPayload preserves non-friend entries and enforces deny over allow`() {
        val modes = mapOf(
            "u1" to PresenceExceptionMode.ALLOW,
            "u2" to PresenceExceptionMode.DEFAULT,
            "u3" to PresenceExceptionMode.DENY,
            "non_friend" to PresenceExceptionMode.ALLOW,
            "  " to PresenceExceptionMode.DENY,
        )
        val payload = buildPresenceExceptionsPayload(modes)
        assertEquals(listOf("u1", "non_friend"), payload.allow)
        assertEquals(listOf("u3"), payload.deny)
    }

    @Test
    fun `dialog shows loading indicator while waiting for data`() {
        val pending = CompletableDeferred<Result<PresenceExceptionsLoadData>>()
        compose.setContent {
            MaterialTheme {
                PresenceExceptionsDialog(
                    onDismiss = {},
                    loadData = { pending.await() },
                    saveData = { Result.success(PresenceExceptionsDto(ok = true)) },
                )
            }
        }
        compose.onNodeWithText(str(R.string.settings_state_loading)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.common_save)).assertIsNotEnabled()
    }

    @Test
    fun `dialog shows error and retry reloads successfully`() {
        var attempts = 0
        val friend = UserDto(id = "u1", name = "Alice")
        compose.setContent {
            MaterialTheme {
                PresenceExceptionsDialog(
                    onDismiss = {},
                    loadData = {
                        attempts += 1
                        if (attempts == 1) {
                            Result.failure(RuntimeException("boom"))
                        } else {
                            Result.success(
                                PresenceExceptionsLoadData(
                                    friends = listOf(friend),
                                    exceptions = PresenceExceptionsDto(ok = true, allow = listOf("u1")),
                                ),
                            )
                        }
                    },
                    saveData = { Result.success(PresenceExceptionsDto(ok = true)) },
                )
            }
        }
        compose.waitForIdle()
        // Short single-word token "boom" is sanitized to the localized fallback copy.
        compose.onNodeWithText(str(R.string.privacy_presence_exceptions_load_failed)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.settings_state_retry)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Alice").assertIsDisplayed()
        assertEquals(2, attempts)
    }

    @Test
    fun `dialog shows empty state when no friends and disables save`() {
        compose.setContent {
            MaterialTheme {
                PresenceExceptionsDialog(
                    onDismiss = {},
                    loadData = {
                        Result.success(
                            PresenceExceptionsLoadData(
                                friends = emptyList(),
                                exceptions = PresenceExceptionsDto(ok = true),
                            ),
                        )
                    },
                    saveData = { Result.success(PresenceExceptionsDto(ok = true)) },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.privacy_presence_exceptions_empty)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.common_save)).assertIsNotEnabled()
    }

    @Test
    fun `dialog toggles friend modes and saves payload preserving non-friend ids`() {
        val alice = UserDto(id = "u1", name = "Alice", username = "alice")
        val bob = UserDto(id = "u2", name = "Bob")
        var saved: PresenceExceptionsPayload? = null
        var dismissed = false

        compose.setContent {
            MaterialTheme {
                PresenceExceptionsDialog(
                    onDismiss = { dismissed = true },
                    loadData = {
                        Result.success(
                            PresenceExceptionsLoadData(
                                friends = listOf(alice, bob),
                                exceptions = PresenceExceptionsDto(
                                    ok = true,
                                    allow = listOf("u1", "ex_friend"),
                                    deny = listOf("u2"),
                                ),
                            ),
                        )
                    },
                    saveData = { payload ->
                        saved = payload
                        Result.success(PresenceExceptionsDto(ok = true, allow = payload.allow, deny = payload.deny))
                    },
                )
            }
        }
        compose.waitForIdle()

        compose.onNode(
            hasText(str(R.string.privacy_presence_exceptions_mode_allow)) and
                hasAnyAncestor(hasTestTag("presence_exception_row_u1")),
        ).assertIsSelected()
        compose.onNode(
            hasText(str(R.string.privacy_presence_exceptions_mode_deny)) and
                hasAnyAncestor(hasTestTag("presence_exception_row_u2")),
        ).assertIsSelected()

        // Switch Alice to DENY, Bob back to DEFAULT
        compose.onNode(
            hasText(str(R.string.privacy_presence_exceptions_mode_deny)) and
                hasAnyAncestor(hasTestTag("presence_exception_row_u1")),
        ).performClick()
        compose.onNode(
            hasText(str(R.string.privacy_presence_exceptions_mode_default)) and
                hasAnyAncestor(hasTestTag("presence_exception_row_u2")),
        ).performClick()

        compose.onNodeWithText(str(R.string.common_save)).performClick()
        compose.waitForIdle()

        assertEquals(
            PresenceExceptionsPayload(
                allow = listOf("ex_friend"),
                deny = listOf("u1"),
            ),
            saved,
        )
        assertTrue(dismissed)
    }

    @Test
    fun `dialog shows save error without dismissing and keeps edited state`() {
        val alice = UserDto(id = "u1", name = "Alice")
        var dismissed = false

        compose.setContent {
            MaterialTheme {
                PresenceExceptionsDialog(
                    onDismiss = { dismissed = true },
                    loadData = {
                        Result.success(
                            PresenceExceptionsLoadData(
                                friends = listOf(alice),
                                exceptions = PresenceExceptionsDto(ok = true),
                            ),
                        )
                    },
                    saveData = { Result.failure(RuntimeException("save failed")) },
                )
            }
        }
        compose.waitForIdle()
        compose.onNode(
            hasText(str(R.string.privacy_presence_exceptions_mode_allow)) and
                hasAnyAncestor(hasTestTag("presence_exception_row_u1")),
        ).performClick()
        compose.onNodeWithText(str(R.string.common_save)).performClick()
        compose.waitForIdle()

        assertFalse(dismissed)
        compose.onNodeWithText("save failed").assertIsDisplayed()
        compose.onNode(
            hasText(str(R.string.privacy_presence_exceptions_mode_allow)) and
                hasAnyAncestor(hasTestTag("presence_exception_row_u1")),
        ).assertIsSelected()
    }

    @Test
    fun `cancel closes dialog without saving`() {
        var saveCalls = 0
        var dismissed = false
        compose.setContent {
            MaterialTheme {
                PresenceExceptionsDialog(
                    onDismiss = { dismissed = true },
                    loadData = {
                        Result.success(
                            PresenceExceptionsLoadData(
                                friends = listOf(UserDto(id = "u1", name = "Alice")),
                                exceptions = PresenceExceptionsDto(ok = true),
                            ),
                        )
                    },
                    saveData = {
                        saveCalls += 1
                        Result.success(PresenceExceptionsDto(ok = true))
                    },
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.common_cancel)).performClick()
        assertEquals(0, saveCalls)
        assertTrue(dismissed)
    }

    @Test
    fun `privacy dialog opens presence exceptions entry without dismissing parent`() {
        var parentDismissed = false
        compose.setContent {
            MaterialTheme {
                PrivacyDialog(
                    showOnline = true,
                    onlineVisibility = "everyone",
                    showStatus = true,
                    searchable = true,
                    defaultPostVisibility = "PUBLIC",
                    visibilityOptions = listOf("PUBLIC" to "Public", "CONTACTS" to "Contacts", "PRIVATE" to "Private"),
                    isSaving = false,
                    onShowOnlineChange = {},
                    onOnlineVisibilityChange = {},
                    onShowStatusChange = {},
                    onSearchableChange = {},
                    onDefaultVisibilityChange = {},
                    onDismiss = { parentDismissed = true },
                    onSave = {},
                )
            }
        }
        compose.onNodeWithText(str(R.string.privacy_presence_exceptions_title))
            .assertIsDisplayed()
            .performClick()
        compose.waitForIdle()
        assertFalse(parentDismissed)
        // Parent PrivacyDialog title remains in composition while secondary dialog is open.
        compose.onNodeWithText(str(R.string.settings_privacy)).assertIsDisplayed()
    }
}
