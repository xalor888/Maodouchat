package com.maodouchat.perf

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil.Coil
import coil.ImageLoader
import coil.decode.DataSource
import coil.intercept.Interceptor
import coil.request.SuccessResult
import com.maodouchat.R
import com.maodouchat.domain.messaging.Preview
import com.maodouchat.session.CurrentSession
import com.maodouchat.domain.messaging.SessionSnapshot
import com.maodouchat.ui.component.LinkPreviewSlot
import com.maodouchat.util.LinkPreviewPreferences
import com.maodouchat.util.LinkPreviewRepository
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 链接预览的**整卡**渲染测试（第 12 轮补上第 11 轮欠的那一半）。
 *
 * 第 11 轮只测了谓词 `hasLinkPreviewCandidate`（「有没有 URL」），但「有 URL 时卡片真的
 * 画出来 / 没 URL 时不画」这条语义从没被断言过。这里用假登录态（`CurrentSession.override`，
 * 所以 `LinkPreviewPreferences` 的身份读取改为走 `CurrentSession`）、预置预览
 * （`LinkPreviewRepository.seedForTest`，不发网络）、
 * 假图片加载器（Coil `Interceptor` 发红色 drawable 并记录请求）把整张卡渲染出来。
 *
 * 断言：
 * - 有 URL：标题/描述/站点三个文本节点与图片节点都在，且假加载器收到了图片 URL；
 * - 无 URL：同样的消息内容没有 URL 时，卡片一个字都不出现；
 * - 用户关掉预览开关：有 URL 也不出现（账号级开关真的生效）。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class LinkPreviewSlotRenderTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val requestedImages = mutableListOf<String>()

    private val preview = Preview(
        url = LINK_URL,
        title = "一篇值得预览的文章",
        description = "这里是链接预览的描述文字。",
        imageUrl = IMAGE_URL,
        siteName = "Example Site",
    )

    @Before
    fun setUp() {
        val context = compose.activity.applicationContext
        CurrentSession.override = { SessionSnapshot(token = "test-token", userId = USER_ID) }
        LinkPreviewPreferences.setEnabled(context, true)
        LinkPreviewRepository.clear()
        LinkPreviewRepository.seedForTest(LINK_URL, preview)
        Coil.setImageLoader(fakeImageLoader())
    }

    @After
    fun tearDown() {
        CurrentSession.override = null
        LinkPreviewRepository.clear()
    }

    private fun fakeImageLoader(): ImageLoader {
        val context = compose.activity.applicationContext
        return ImageLoader.Builder(context)
            .components {
                add(
                    Interceptor { chain ->
                        requestedImages += chain.request.data.toString()
                        SuccessResult(
                            drawable = ColorDrawable(Color.RED),
                            request = chain.request,
                            dataSource = DataSource.MEMORY,
                        )
                    },
                )
            }
            .build()
    }

    private fun renderSlot(content: String) {
        compose.setContent {
            MaterialTheme {
                LinkPreviewSlot(messageContent = content, isOwnMessage = false)
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun messageWithUrlRendersTheWholePreviewCard() {
        renderSlot("看这个链接 $LINK_URL 挺有意思")

        compose.onNodeWithText("Example Site").assertIsDisplayed()
        compose.onNodeWithText("一篇值得预览的文章").assertIsDisplayed()
        compose.onNodeWithText("这里是链接预览的描述文字。").assertIsDisplayed()
        compose.onNodeWithContentDescription(
            compose.activity.getString(R.string.message_link_preview_open),
        ).assertIsDisplayed()

        compose.waitUntil(timeoutMillis = 5_000) { requestedImages.isNotEmpty() }
        assertTrue(
            "假图片加载器没有收到图片请求：$requestedImages",
            requestedImages.any { it == IMAGE_URL },
        )
    }

    @Test
    fun messageWithoutUrlRendersNoCard() {
        renderSlot("这条消息里没有任何链接，只是普通文字。")

        compose.onNodeWithText("Example Site").assertDoesNotExist()
        compose.onNodeWithText("一篇值得预览的文章").assertDoesNotExist()
        assertTrue("没有 URL 时不该发起图片请求：$requestedImages", requestedImages.isEmpty())
    }

    @Test
    fun disabledPreferenceRendersNoCardEvenWithUrl() {
        val context = compose.activity.applicationContext
        LinkPreviewPreferences.setEnabled(context, false)
        renderSlot("看这个链接 $LINK_URL 挺有意思")

        compose.onNodeWithText("一篇值得预览的文章").assertDoesNotExist()
        assertTrue("关掉预览后仍发起了图片请求：$requestedImages", requestedImages.isEmpty())
    }

    companion object {
        private const val USER_ID = "test-user-1"
        private const val LINK_URL = "https://example.com/articles/render-perf"
        private const val IMAGE_URL = "https://cdn.example.com/articles/render-perf.png"
    }
}
