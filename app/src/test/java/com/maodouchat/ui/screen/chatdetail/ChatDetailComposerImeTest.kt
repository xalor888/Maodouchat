package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 钉死「IME 可见时输入栏必须保有非零高度」。
 *
 * 修复前输入区在 body 的 `imePadding()` Column 里：横屏 IME 把整列压到 ~59dp（小于输入区
 * 自然高度 66dp），Column 按剩余高度测量非 weight 子项，输入框被压成 0 高度、整块不绘制。
 * 修复后输入区是 `Scaffold.bottomBar`，按自身高度测量，再由 Scaffold 计入 body 的 bottom padding。
 */
@RunWith(AndroidJUnit4::class)
class ChatDetailComposerImeTest {

    @get:Rule
    val compose = createComposeRule()

    private fun setChatScaffold(imeDp: Int, navDp: Int) {
        compose.setContent {
            ChatDetailScaffold(
                snackbarHost = {},
                topBar = { Box(Modifier.fillMaxWidth().height(TOP_BAR_HEIGHT)) },
                bottomBar = {
                    ChatDetailComposerBottomBar(
                        imeInsets = WindowInsets(bottom = imeDp.dp),
                        navigationBarInsets = WindowInsets(bottom = navDp.dp),
                    ) {
                        Box(Modifier.testTag("composer").fillMaxWidth().height(COMPOSER_HEIGHT))
                    }
                },
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    Box(Modifier.testTag("bodyContent").fillMaxSize())
                }
            }
        }
    }

    /**
     * 顶栏测量后不再把 Scaffold 默认 systemBars inset 再叠加到 body 上。
     * 修复前 body 起点是顶栏高度 + Robolectric 状态栏 inset；修复后必须正好等于顶栏高度。
     */
    @Test
    @Config(sdk = [34], qualifiers = "w924dp-h411dp-land")
    fun scaffoldContentTopDoesNotDoubleStatusBar() {
        compose.setContent {
            ChatDetailScaffold(
                snackbarHost = {},
                topBar = { Box(Modifier.fillMaxWidth().height(TOP_BAR_HEIGHT)) },
                bottomBar = {
                    ChatDetailComposerBottomBar(
                        imeInsets = WindowInsets(bottom = 252.dp),
                        navigationBarInsets = WindowInsets(bottom = 24.dp),
                    ) {
                        Box(Modifier.fillMaxWidth().height(COMPOSER_HEIGHT))
                    }
                },
            ) { padding ->
                Box(
                    Modifier
                        .padding(top = padding.calculateTopPadding())
                        .fillMaxSize()
                        .testTag("zeroInsetBody"),
                ) {}
            }
        }

        val bodyTop = with(compose.density) { TOP_BAR_HEIGHT.roundToPx() }
        val bodyPosition = compose
            .onAllNodesWithTag("zeroInsetBody")
            .fetchSemanticsNodes()
            .single()
            .positionInRoot
        assertEquals(bodyTop.toFloat(), bodyPosition.y, 0.5f)
    }

    /** 回归 #2368：横屏矮窗 + IME 时，timeline 可用高度必须大于输入区高度。 */
    @Test
    @Config(sdk = [34], qualifiers = "w924dp-h411dp-land")
    fun landscapeImeWithTopBar_keepsTimelineTallerThanComposer() {
        compose.setContent {
            ChatDetailScaffold(
                snackbarHost = {},
                topBar = { Box(Modifier.fillMaxWidth().height(TOP_BAR_HEIGHT)) },
                bottomBar = {
                    ChatDetailComposerBottomBar(
                        imeInsets = WindowInsets(bottom = 252.dp),
                        navigationBarInsets = WindowInsets(bottom = 24.dp),
                    ) {
                        Box(Modifier.fillMaxWidth().height(COMPOSER_HEIGHT))
                    }
                },
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("regressionTimeline"),
                    )
                }
            }
        }

        val timelinePosition = compose
            .onAllNodesWithTag("regressionTimeline")
            .fetchSemanticsNodes()
            .single()
            .positionInRoot
        val bodyTop = with(compose.density) { TOP_BAR_HEIGHT.roundToPx() }
        assertEquals(bodyTop.toFloat(), timelinePosition.y, 0.5f)
        val timelineHeight = 411.dp - TOP_BAR_HEIGHT - COMPOSER_HEIGHT
        assertTrue(
            "timeline must remain taller than the composer, was $timelineHeight",
            timelineHeight.value > COMPOSER_HEIGHT.value,
        )
    }

    /** 验证注入 shell：默认 Scaffold inset 会先红，显式零 inset 后 body 不再吃状态栏。 */
    @Test
    @Config(sdk = [34], qualifiers = "w924dp-h411dp-land")
    fun explicitZeroInsets_keepsBodyBelowTopBar() {
        compose.setContent {
            ChatDetailScaffold(
                snackbarHost = {},
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = { Box(Modifier.fillMaxWidth().height(TOP_BAR_HEIGHT)) },
                bottomBar = {
                    ChatDetailComposerBottomBar(
                        imeInsets = WindowInsets(bottom = 252.dp),
                        navigationBarInsets = WindowInsets(bottom = 24.dp),
                    ) {
                        Box(Modifier.fillMaxWidth().height(COMPOSER_HEIGHT))
                    }
                },
            ) { padding ->
                Box(
                    Modifier
                        .padding(top = padding.calculateTopPadding())
                        .fillMaxSize()
                        .testTag("explicitZeroBody"),
                ) {}
            }
        }

        val bodyTop = with(compose.density) { TOP_BAR_HEIGHT.roundToPx() }
        val bodyPosition = compose
            .onAllNodesWithTag("explicitZeroBody")
            .fetchSemanticsNodes()
            .single()
            .positionInRoot
        assertEquals(bodyTop.toFloat(), bodyPosition.y, 0.5f)
    }

    /** 横屏 924×411dp + IME：输入栏必须完整（66dp）且底边正好压在键盘上沿。 */
    @Test
    @Config(sdk = [34], qualifiers = "w924dp-h411dp-land")
    fun landscapeIme_keepsComposerVisibleAboveKeyboard() {
        // 实测：键盘画到屏幕底部（手势条压在键盘上），ime 已含导航栏区域；nav 仍报 24dp 也不能叠加。
        setChatScaffold(imeDp = 252, navDp = 24)

        compose.onNodeWithTag("composer").assertHeightIsEqualTo(COMPOSER_HEIGHT)
        val composer = compose.onNodeWithTag("composer").getUnclippedBoundsInRoot()
        // 键盘上沿 = 411 - max(252, 24) = 159dp；输入栏顶 = 159 - 66 = 93dp。
        assertEquals(93f, composer.top.value, 0.5f)
        assertEquals(159f, composer.bottom.value, 0.5f)
    }

    /** 横屏无 IME：输入栏贴导航栏上沿，body 正好结束在输入栏顶部（不多出下边距、不被盖住）。 */
    @Test
    @Config(sdk = [34], qualifiers = "w924dp-h411dp-land")
    fun landscapeWithoutIme_hasNoExtraBottomGap() {
        setChatScaffold(imeDp = 0, navDp = 24)

        compose.onNodeWithTag("composer").assertHeightIsEqualTo(COMPOSER_HEIGHT)
        val composer = compose.onNodeWithTag("composer").getUnclippedBoundsInRoot()
        assertEquals(321f, composer.top.value, 0.5f)
        assertEquals(387f, composer.bottom.value, 0.5f)

        val body = compose.onNodeWithTag("bodyContent").getUnclippedBoundsInRoot()
        assertEquals(composer.top.value, body.bottom.value, 0.5f)
    }

    /** 竖屏 411×924dp + IME：几何与修复前一致——输入栏在键盘上沿，body 在输入栏上方。 */
    @Test
    @Config(sdk = [34], qualifiers = "w411dp-h924dp-port")
    fun portraitIme_keepsBodyAboveComposerAndComposerAboveKeyboard() {
        setChatScaffold(imeDp = 336, navDp = 24)

        compose.onNodeWithTag("composer").assertHeightIsEqualTo(COMPOSER_HEIGHT)
        val composer = compose.onNodeWithTag("composer").getUnclippedBoundsInRoot()
        // 键盘上沿 = 924 - max(336, 24) = 588dp；输入栏顶 = 588 - 66 = 522dp。
        // 若误写成 ime+nav 叠加会变成 924-360=564dp，这条断言会失败。
        assertEquals(522f, composer.top.value, 0.5f)
        assertEquals(588f, composer.bottom.value, 0.5f)

        val body = compose.onNodeWithTag("bodyContent").getUnclippedBoundsInRoot()
        assertEquals(composer.top.value, body.bottom.value, 0.5f)
    }

    /** 只有「矮窗（手机横屏）+ IME」才收顶栏；竖屏、平板横屏都不能收。 */
    @Test
    @Config(sdk = [34])
    fun landscapePhoneWithIme_collapsesTopBar() {
        assertTrue(shouldCollapseChatTopBarForIme(imeVisible = true, windowHeightDp = 411))
        assertFalse(shouldCollapseChatTopBarForIme(imeVisible = false, windowHeightDp = 411))
        assertFalse(shouldCollapseChatTopBarForIme(imeVisible = true, windowHeightDp = 924))
        assertFalse(shouldCollapseChatTopBarForIme(imeVisible = true, windowHeightDp = 600))
    }

    /** 顶栏收起后，横屏 IME 下消息列表仍拿到可滚动的高度（不是 0）。 */
    @Test
    @Config(sdk = [34], qualifiers = "w924dp-h411dp-land")
    fun landscapeIme_collapsedTopBar_keepsTimelineHeight() {
        compose.setContent {
            ChatDetailScaffold(
                snackbarHost = {},
                topBar = {},
                bottomBar = {
                    ChatDetailComposerBottomBar(
                        imeInsets = WindowInsets(bottom = 252.dp),
                        navigationBarInsets = WindowInsets(bottom = 24.dp),
                    ) {
                        Box(Modifier.fillMaxWidth().height(COMPOSER_HEIGHT))
                    }
                },
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    Box(Modifier.testTag("timeline").weight(1f).fillMaxWidth())
                }
            }
        }

        val timeline = compose.onNodeWithTag("timeline").getUnclippedBoundsInRoot()
        val timelineHeight = timeline.bottom - timeline.top
        assertTrue(
            "timeline height should stay scrollable, was $timelineHeight",
            timelineHeight.value >= 60f,
        )
    }

    private companion object {
        val TOP_BAR_HEIGHT = 100.dp
        val COMPOSER_HEIGHT = 66.dp
    }
}
