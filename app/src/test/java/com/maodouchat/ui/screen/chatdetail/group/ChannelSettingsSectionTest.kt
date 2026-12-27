package com.maodouchat.ui.screen.chatdetail.group

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.domain.groups.ChannelDiscussionCandidate
import com.maodouchat.domain.groups.ChannelDiscussionErrorKind
import com.maodouchat.domain.groups.ChannelUsernameErrorKind
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChannelSettingsSectionTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `invalid username draft disables save and displays inline error`() {
        compose.setContent {
            ChannelUsernameCard(
                draft = "ab",
                savedUsername = null,
                publicLink = null,
                enabled = true,
                saving = false,
                statusMessage = null,
                errorMessage = null,
                onDraftChange = {},
                onSave = {},
                onClear = {},
                onCopyLink = {},
                onShareLink = {},
                onPreview = {},
            )
        }

        compose.onNodeWithText(context.getString(R.string.channel_username_invalid)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.common_save)).assertIsNotEnabled()
    }

    @Test
    fun `saved username shows public link and wires copy share preview clear`() {
        var copies = 0
        var shares = 0
        var previews = 0
        var clears = 0
        compose.setContent {
            ChannelUsernameCard(
                draft = "maodou_news",
                savedUsername = "maodou_news",
                publicLink = "https://chat.mdou.me/ch/maodou_news",
                enabled = true,
                saving = false,
                statusMessage = null,
                errorMessage = null,
                onDraftChange = {},
                onSave = {},
                onClear = { clears++ },
                onCopyLink = { copies++ },
                onShareLink = { shares++ },
                onPreview = { previews++ },
            )
        }

        compose.onNodeWithText("https://chat.mdou.me/ch/maodou_news").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.common_save)).assertIsNotEnabled()
        compose.onNodeWithText(context.getString(R.string.public_channel_copy_link)).performClick()
        compose.onNodeWithText(context.getString(R.string.public_channel_share)).performClick()
        compose.onNodeWithText(context.getString(R.string.channel_username_preview_action)).performClick()
        compose.onNodeWithText(context.getString(R.string.channel_username_clear_action)).performClick()
        assertEquals(1, copies)
        assertEquals(1, shares)
        assertEquals(1, previews)
        assertEquals(1, clears)
    }

    @Test
    fun `valid changed username draft enables save`() {
        var saves = 0
        compose.setContent {
            ChannelUsernameCard(
                draft = "new_channel",
                savedUsername = "old_channel",
                publicLink = "https://chat.mdou.me/ch/old_channel",
                enabled = true,
                saving = false,
                statusMessage = null,
                errorMessage = null,
                onDraftChange = {},
                onSave = { saves++ },
                onClear = {},
                onCopyLink = {},
                onShareLink = {},
                onPreview = {},
            )
        }

        compose.onNodeWithText(context.getString(R.string.common_save)).assertIsEnabled().performClick()
        assertEquals(1, saves)
    }

    @Test
    fun `discussion card reflects owner bound and read-only states`() {
        var opens = 0
        var unbinds = 0
        compose.setContent {
            ChannelDiscussionGroupCard(
                loading = false,
                boundGroupLabel = "Product Chat",
                isOwner = true,
                enabled = true,
                statusMessage = null,
                errorMessage = null,
                onOpenPicker = { opens++ },
                onRequestUnbind = { unbinds++ },
            )
        }

        compose.onNodeWithText(context.getString(R.string.channel_discussion_bound_subtitle, "Product Chat")).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.channel_discussion_change_action)).performClick()
        compose.onNodeWithText(context.getString(R.string.channel_discussion_unlink_action)).performClick()
        assertEquals(1, opens)
        assertEquals(1, unbinds)
    }

    @Test
    fun `discussion card hides mutation buttons for non-owner`() {
        compose.setContent {
            ChannelDiscussionGroupCard(
                loading = false,
                boundGroupLabel = null,
                isOwner = false,
                enabled = true,
                statusMessage = null,
                errorMessage = null,
                onOpenPicker = {},
                onRequestUnbind = {},
            )
        }

        compose.onNodeWithText(context.getString(R.string.channel_discussion_unbound)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.channel_discussion_owner_only_hint)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.channel_discussion_link_action)).assertDoesNotExist()
    }

    @Test
    fun `picker dialog marks current group and selects candidate`() {
        var picked: ChannelDiscussionCandidate? = null
        compose.setContent {
            ChannelDiscussionPickerDialog(
                candidates = listOf(
                    ChannelDiscussionCandidate("grp_1", "Alpha"),
                    ChannelDiscussionCandidate("grp_2", "Beta"),
                ),
                loading = false,
                errorMessage = null,
                boundGroupId = "grp_1",
                saving = false,
                onDismiss = {},
                onSelect = { picked = it },
            )
        }

        compose.onNodeWithText("✓").assertIsDisplayed()
        compose.onNodeWithText("Alpha").assertIsSelected()
        compose.onNodeWithText("Beta").assertIsNotSelected()
        compose.onNodeWithText("Beta").performClick()
        assertEquals(ChannelDiscussionCandidate("grp_2", "Beta"), picked)
    }

    @Test
    fun `unbind dialog invokes confirm and dismiss`() {
        var confirms = 0
        var dismisses = 0
        compose.setContent {
            ChannelDiscussionUnbindDialog(
                saving = false,
                onDismiss = { dismisses++ },
                onConfirm = { confirms++ },
            )
        }

        compose.onNodeWithText(context.getString(R.string.channel_discussion_unlink_action)).performClick()
        compose.onNodeWithText(context.getString(R.string.common_cancel)).performClick()
        assertEquals(1, confirms)
        assertEquals(1, dismisses)
    }

    @Test
    fun `status and error feedback expose polite live region semantics`() {
        compose.setContent {
            ChannelSettingsStatusFeedback(
                statusMessage = "Saved",
                errorMessage = "Failed",
            )
        }

        val isPoliteLiveRegion = SemanticsMatcher.expectValue(
            SemanticsProperties.LiveRegion,
            LiveRegionMode.Polite,
        )
        compose.onNodeWithText("Saved").assert(isPoliteLiveRegion)
        compose.onNodeWithText("Failed").assert(isPoliteLiveRegion)
    }

    @Test
    fun `action state prevents duplicate launch clears messages and handles success`() = runTest {
        val gate = CompletableDeferred<Result<String>>()
        val actionState = ChannelSettingsActionState().apply {
            showError("old error")
        }
        var invocations = 0
        var confirmed: String? = null
        var failure: Throwable? = null

        actionState.launch(
            scope = this,
            block = {
                invocations++
                gate.await()
            },
            onSuccess = {
                confirmed = it
                actionState.showStatus("done")
            },
            onFailure = { failure = it },
        )

        assertTrue(actionState.isBusy)
        assertNull(actionState.errorMessage)
        runCurrent()
        assertEquals(1, invocations)

        actionState.launch(
            scope = this,
            block = {
                invocations++
                Result.success("ignored")
            },
            onSuccess = { confirmed = it },
            onFailure = { failure = it },
        )
        runCurrent()
        assertEquals(1, invocations)

        gate.complete(Result.success("maodou_news"))
        runCurrent()

        assertFalse(actionState.isBusy)
        assertEquals("maodou_news", confirmed)
        assertEquals("done", actionState.statusMessage)
        assertNull(failure)
    }

    @Test
    fun `action state routes failures and unexpected exceptions and resets busy`() = runTest {
        val actionState = ChannelSettingsActionState()
        val failures = mutableListOf<String?>()

        actionState.launch(
            scope = this,
            block = { Result.failure<Unit>(IllegalStateException("result failure")) },
            onSuccess = {},
            onFailure = { failures += it.message },
        )
        runCurrent()
        assertFalse(actionState.isBusy)

        actionState.launch<Unit>(
            scope = this,
            block = { throw IllegalArgumentException("thrown failure") },
            onSuccess = {},
            onFailure = { failures += it.message },
        )
        runCurrent()
        assertFalse(actionState.isBusy)
        assertEquals(listOf("result failure", "thrown failure"), failures)
    }

    @Test
    fun `runCancellableResult rethrows cancellation exception`() = runTest {
        var threwCancellation = false
        try {
            runCancellableResult<Unit> { throw CancellationException("cancelled") }
        } catch (_: CancellationException) {
            threwCancellation = true
        }
        assertTrue(threwCancellation)
    }

    @Test
    fun `all username and discussion error kinds resolve to distinct non-blank strings`() {
        val usernameResIds = ChannelUsernameErrorKind.entries.map { it.messageRes() }
        assertEquals(ChannelUsernameErrorKind.entries.size, usernameResIds.toSet().size)
        usernameResIds.forEach { resId ->
            assertTrue(context.getString(resId).isNotBlank())
        }

        val discussionResIds = ChannelDiscussionErrorKind.entries.map { it.messageRes() }
        assertEquals(ChannelDiscussionErrorKind.entries.size, discussionResIds.toSet().size)
        discussionResIds.forEach { resId ->
            assertTrue(context.getString(resId).isNotBlank())
        }
    }

    @Test
    fun `channel settings section stays split into focused files`() {
        val repoRoot = generateSequence(File("").absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile }
            ?: error("Repository root with settings.gradle.kts not found")
        val groupDir = File(repoRoot, "app/src/main/java/com/maodouchat/ui/screen/chatdetail/group")
        val splitFiles = listOf(
            "ChannelSettingsSection.kt",
            "ChannelUsernameSection.kt",
            "ChannelDiscussionGroupSection.kt",
        )
        splitFiles.forEach { fileName ->
            val file = File(groupDir, fileName)
            assertTrue("Expected $fileName to exist", file.isFile)
            val lineCount = file.readLines().size
            assertTrue("$fileName should stay under 400 lines, got $lineCount", lineCount < 400)
        }
    }
}
