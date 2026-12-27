package com.maodouchat.ui.screen.settings

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.domain.conversation.ChatListLayoutMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ChatListLayoutModeRowTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `layout row displays options and emits selected mode`() {
        var selected = ChatListLayoutMode.TWO_LINE
        compose.setContent {
            MaterialTheme {
                ChatListLayoutModeRow(
                    current = selected,
                    onChange = { selected = it },
                )
            }
        }

        compose.onNodeWithText(context.getString(R.string.general_chat_list_layout_title)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.general_chat_list_layout_two_line)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.general_chat_list_layout_three_line)).performClick()
        assertEquals(ChatListLayoutMode.THREE_LINE, selected)
    }
}
