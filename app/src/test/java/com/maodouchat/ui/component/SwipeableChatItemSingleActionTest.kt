package com.maodouchat.ui.component

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.util.ChatListLeftSwipeAction
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 单动作左滑守卫：配置「归档」后只露出归档块，静音块不再出现，点击执行归档。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SwipeableChatItemSingleActionTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `configured single action is the only block revealed`() {
        var archives = 0
        val archiveLabel = context.getString(R.string.swipe_archive)
        val muteLabel = context.getString(R.string.swipe_mute)
        compose.setContent {
            SwipeableChatItem(
                leftSwipeAction = ChatListLeftSwipeAction.ARCHIVE,
                onArchive = { archives++ },
                modifier = Modifier.testTag("swipeRow"),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(72.dp)
                )
            }
        }

        compose.onNodeWithTag("swipeRow").performTouchInput { swipeLeft() }
        compose.waitForIdle()

        compose.onNodeWithText(archiveLabel).assertIsDisplayed()
        compose.onNodeWithText(muteLabel).assertDoesNotExist()
        compose.onNodeWithText(archiveLabel).performClick()
        assertEquals(1, archives)
    }


}
