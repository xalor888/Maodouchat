package com.maodouchat.ui.screen.call

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.maodouchat.R
import com.maodouchat.core.model.CallType
import com.maodouchat.domain.calls.CallLogEntry
import com.maodouchat.domain.calls.CallState
import com.maodouchat.domain.calls.Direction
import com.maodouchat.domain.calls.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class CallRatingCardTest {

    @get:Rule
    val compose = createComposeRule()

    private fun str(resId: Int): String =
        InstrumentationRegistry.getInstrumentation().targetContext.getString(resId)

    @Test
    fun `audio call rating hides video issue and submits sanitized selection`() {
        var interacted = 0
        var submittedStars = -1
        var submittedIssues: List<String> = emptyList()

        compose.setContent {
            MaterialTheme {
                CallRatingCard(
                    isVideo = false,
                    submitted = false,
                    onInteract = { interacted++ },
                    onSubmit = { stars, issues ->
                        submittedStars = stars
                        submittedIssues = issues
                    },
                    onSkip = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText(str(R.string.call_rating_title)).assertIsDisplayed()
        compose.onNodeWithText(str(R.string.call_rating_subtitle)).assertIsDisplayed()
        compose.onNodeWithTag(CallRatingSubmitTestTag).assertDoesNotExist()

        compose.onNodeWithTag("${CallRatingStarTestTagPrefix}3").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("${CallRatingIssueTestTagPrefix}video").assertDoesNotExist()
        compose.onNodeWithTag("${CallRatingIssueTestTagPrefix}network").performClick()
        compose.onNodeWithTag("${CallRatingIssueTestTagPrefix}audio").performClick()
        compose.onNodeWithTag(CallRatingSubmitTestTag).performClick()

        assertEquals(3, submittedStars)
        assertEquals(listOf("audio", "network"), submittedIssues)
        assertEquals(3, interacted)
    }

    @Test
    fun `video call rating shows video issue and clears issues on five stars`() {
        var submittedStars = -1
        var submittedIssues: List<String> = listOf("stale")

        compose.setContent {
            MaterialTheme {
                CallRatingCard(
                    isVideo = true,
                    submitted = false,
                    onInteract = {},
                    onSubmit = { stars, issues ->
                        submittedStars = stars
                        submittedIssues = issues
                    },
                    onSkip = {},
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("${CallRatingStarTestTagPrefix}2").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("${CallRatingIssueTestTagPrefix}video").assertIsDisplayed().performClick()
        compose.onNodeWithTag("${CallRatingStarTestTagPrefix}5").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(str(R.string.call_rating_praise)).assertIsDisplayed()
        compose.onNodeWithTag(CallRatingSubmitTestTag).performClick()

        assertEquals(5, submittedStars)
        assertTrue(submittedIssues.isEmpty())
    }

    @Test
    fun `submitted and skip states behave cleanly`() {
        var skipped = 0
        compose.setContent {
            MaterialTheme {
                CallRatingCard(
                    isVideo = false,
                    submitted = false,
                    onInteract = {},
                    onSubmit = { _, _ -> },
                    onSkip = { skipped++ },
                )
            }
        }
        compose.onNodeWithTag(CallRatingSkipTestTag).performClick()
        assertEquals(1, skipped)
    }

    @Test
    fun `saved confirmation replaces rating controls`() {
        compose.setContent {
            MaterialTheme {
                CallRatingCard(
                    isVideo = false,
                    submitted = true,
                    onInteract = {},
                    onSubmit = { _, _ -> },
                    onSkip = {},
                )
            }
        }
        compose.onNodeWithTag(CallRatingSavedTestTag).assertIsDisplayed()
        compose.onNodeWithTag("${CallRatingStarTestTagPrefix}1").assertDoesNotExist()
    }

    @Test
    fun `disconnected CallScreen shows rating card and dismiss button with clean semantics`() {
        var skipped = 0
        compose.setContent {
            MaterialTheme {
                CallScreen(
                    contactName = "Alice",
                    callType = CallType.VIDEO,
                    callState = CallState.DISCONNECTED,
                    duration = "01:15",
                    showCallRating = true,
                    onSkipCallRating = { skipped++ },
                    onHangUp = { skipped++ },
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag(CallRatingCardTestTag).assertIsDisplayed()
        compose.onNodeWithTag(CallDismissTestTag).assertIsDisplayed()
        compose.onNodeWithTag("${CallRatingStarTestTagPrefix}4").performClick()
        compose.waitForIdle()

        val roots = compose.onAllNodes(isRoot()).fetchSemanticsNodes()
        val unnamed = mutableListOf<String>()
        var clickables = 0

        fun nameOf(node: SemanticsNode): String {
            val config = node.config
            val desc = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("|").orEmpty()
            val text = config.getOrNull(SemanticsProperties.Text)?.joinToString("|") { it.text }.orEmpty()
            return desc.ifBlank { text }.trim()
        }

        fun visit(node: SemanticsNode) {
            val bounds = node.touchBoundsInRoot
            if (bounds.width > 0f && bounds.height > 0f && node.config.contains(SemanticsActions.OnClick)) {
                clickables += 1
                if (nameOf(node).isBlank()) {
                    val childNames = mutableListOf<String>()
                    fun collect(child: SemanticsNode) {
                        val childName = nameOf(child)
                        if (childName.isNotBlank()) childNames += childName
                        child.children.forEach(::collect)
                    }
                    collect(node)
                    if (childNames.isEmpty()) {
                        unnamed += "id=${node.id} bounds=$bounds"
                    }
                }
            }
            node.children.forEach(::visit)
        }
        roots.forEach(::visit)

        assertTrue("Expected rating + issue + action clickables, got $clickables", clickables >= 8)
        assertTrue("Found unnamed clickable nodes: $unnamed", unnamed.isEmpty())

        compose.onNodeWithTag(CallDismissTestTag).performClick()
        assertEquals(1, skipped)
    }

    @Test
    fun `rated CallHistoryRow shows inline star badge and keeps 56dp height`() {
        val entry = CallLogEntry(
            id = "call-1",
            peerId = "peer-1",
            peerName = "Alice",
            isVideo = false,
            direction = Direction.INCOMING,
            state = State.ANSWERED,
            startedAt = System.currentTimeMillis() - 60_000L,
            durationMs = 42_000L,
        )
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp).testTag("ratedRow")) {
                    CallHistoryRow(
                        entry = entry,
                        searchQuery = "",
                        ratingStars = 4,
                        onClick = {},
                        onLongClick = {},
                    )
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag(CallHistoryRowRatingTestTag, useUnmergedTree = true).assertIsDisplayed()
        val row = compose.onNodeWithTag("ratedRow").getUnclippedBoundsInRoot()
        assertEquals(56f, (row.bottom - row.top).value, 0.5f)
    }
}
