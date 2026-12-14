package com.maodouchat.ui.screen.ai

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 工具卡只会在 ToolFinished 后出现（ToolStarted 不入 messages）；英文文案不能再写
 * "Running tool"，否则已完成的步骤看起来仍在运行。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "en")
class AgentToolCopyTest {

    @Test
    fun `finished tool card is not labelled as running`() {
        val label = ApplicationProvider.getApplicationContext<android.content.Context>()
            .getString(R.string.ai_tool_running, "search_messages", "2 results")

        assertFalse(label.contains("running", ignoreCase = true), label)
        assertTrue(label.contains("search_messages"), label)
    }
}
