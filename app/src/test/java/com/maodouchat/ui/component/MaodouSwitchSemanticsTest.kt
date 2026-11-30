package com.maodouchat.ui.component

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.ui.component.mochi.MaodouSwitch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 钉死 [MaodouSwitch] 真的把 `contentDescription` 挂到语义树上。
 *
 * 背景：封装层曾经把带名字/不带名字两个分支写成同一个 `Modifier`（形参被静默丢弃），
 * 传了无障碍名称的调用点等于没传——TalkBack 只会念「开关，已关闭」。这类 bug 不会编译失败、
 * 不会崩、语义审计也只看到「有个开关」，只有断言名字才抓得到。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class MaodouSwitchSemanticsTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun contentDescriptionIsAttachedToSemanticsTree() {
        compose.setContent {
            MaodouSwitch(
                checked = false,
                onCheckedChange = {},
                contentDescription = "消息预览",
            )
        }
        compose.onNodeWithContentDescription("消息预览").assertIsDisplayed()
    }

    @Test
    fun namedSwitchStillToggles() {
        var changes = 0
        compose.setContent {
            MaodouSwitch(
                checked = false,
                onCheckedChange = { changes++ },
                contentDescription = "消息预览",
            )
        }
        compose.onNodeWithContentDescription("消息预览").performClick()
        assertEquals("挂了名字之后开关仍然要能点", 1, changes)
    }

    @Test
    fun blankContentDescriptionAddsNoNode() {
        compose.setContent {
            MaodouSwitch(checked = true, onCheckedChange = {}, contentDescription = "  ")
        }
        val config = compose.onRoot().fetchSemanticsNode().config
        val descriptions = if (config.contains(SemanticsProperties.ContentDescription)) {
            config[SemanticsProperties.ContentDescription]
        } else {
            emptyList()
        }
        assertEquals("空白名字不应该挂上去（否则 TalkBack 会念一段空白）", 0, descriptions.size)
    }
}
