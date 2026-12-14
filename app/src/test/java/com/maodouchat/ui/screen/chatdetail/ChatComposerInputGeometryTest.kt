package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.theme.MaodouDesign
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 输入框高度守卫：TG `ui/Components/ChatActivityEnterView.java` 的 `DEFAULT_HEIGHT = 44`。
 *
 * 改前外壳最小高写的是 `capsuleHeight`（42dp）；当时视觉高度已是 44dp（正文行高 24 + 上下
 * 各 10dp 内边距），但下限比 TG 低 2dp，字号或内边距一收紧就会塌。现在下限显式钉在 44dp。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class ChatComposerInputGeometryTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `composer input is at least 44dp tall`() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(320.dp)) {
                    ChatDetailComposerInput(
                        value = "",
                        onValueChange = {},
                        isSending = false,
                        onSend = {},
                        modifier = Modifier.testTag(TAG)
                    )
                }
            }
        }

        val bounds = compose.onNodeWithTag(TAG).getUnclippedBoundsInRoot()
        assertEquals(44f, (bounds.bottom - bounds.top).value, 0.5f)
        // 下限也必须 ≥44dp：回退成旧的 capsuleHeight(42dp) 时这条会先红。
        assertEquals(44f, MaodouDesign.Size.composerInputMinHeight.value, 0.01f)
    }

    private companion object {
        const val TAG = "composerInputParity"
    }
}
