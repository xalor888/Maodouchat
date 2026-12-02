package com.maodouchat.ui.component

import android.content.Context
import android.content.ContextWrapper
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LightChatPalette
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MediaLocationStickerBubblesTest {

    @get:Rule
    val compose = createComposeRule()

    private val message = Message(
        id = "m1",
        chatId = "c1",
        senderId = "u1",
        content = "",
        type = MessageType.LOCATION,
        timestamp = 1L,
        status = MessageStatus.SENT,
    )

    private fun presentation(): MessagePresentation = MessagePresentation(
        id = "m1",
        chatId = "c1",
        senderId = "u1",
        type = MessageType.LOCATION,
        body = "",
        timestamp = 1L,
        status = MessageStatus.SENT,
        editedAt = null,
        starred = false,
        expiresAt = null,
        meta = MessageMetaPresentation(
            mentions = emptyList(),
            forwardedFrom = null,
            voiceTranscript = null,
            voiceDurationMs = null,
            markdown = false,
            aiAssisted = false,
            silent = false,
            inlineKeyboard = emptyList(),
        ),
        reactions = emptyList(),
        location = LocationPresentation(
            latitude = 31.2304,
            longitude = 121.4737,
            accuracyMeters = 12f,
            label = "Test location",
            capturedAt = 1L,
            live = false,
            liveUntil = null,
            sessionId = null,
        ),
        attachment = null,
        file = null,
        requiresDecryptPlaceholder = false,
    )

    @Test
    fun tappingLocationWithoutMapHandlerShowsFailureToast() {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        val throwingContext = object : ContextWrapper(app) {
            override fun startActivity(intent: Intent?) {
                throw ActivityNotFoundException("no map app installed")
            }
        }
        compose.setContent {
            androidx.compose.material3.MaterialTheme {
                CompositionLocalProvider(
                    LocalChatPalette provides LightChatPalette,
                    LocalContext provides throwingContext,
                ) {
                    LocationBubble(
                        message = message,
                        presentation = presentation(),
                        isOwnMessage = false,
                        modifier = androidx.compose.ui.Modifier,
                        showAvatar = false,
                        senderName = null,
                        onBoundsMeasured = null,
                        currentUserId = "u1",
                    )
                }
            }
        }
        compose.onNodeWithText("31.23040, 121.47370").assertIsDisplayed()
        compose.onNode(hasClickAction()).performClick()
        val expected = app.getString(com.maodouchat.R.string.message_location_open_map_failed)
        assertTrue(
            "tapping a location without a map app must tell the user, got ${ShadowToast.getTextOfLatestToast()}",
            ShadowToast.getTextOfLatestToast() == expected,
        )
    }
}
