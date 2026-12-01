package com.maodouchat.ui.screen.explore

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.PostDto
import com.maodouchat.core.model.UserDto
import com.maodouchat.core.realtime.DefaultRealtimeEventDispatcher
import com.maodouchat.core.realtime.RealtimeDomainEvent
import com.maodouchat.domain.messaging.SessionSnapshot
import com.maodouchat.session.CurrentSession
import com.maodouchat.ui.theme.LightChatPalette
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.MaodouLightScheme
import com.maodouchat.ui.theme.MotionSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import ui.feice.mochi.theme.MochiMaterials
import ui.feice.mochi.theme.MochiShadows
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.theme.defaultMotionScheme
import ui.feice.mochi.theme.defaultShapes
import ui.feice.mochi.theme.defaultTextStyles
import ui.feice.mochi.theme.lightColorScheme as mochiLightColorScheme

/**
 * 真实渲染 [AuthorProfileScreen]，让**生产里的** `AuthorProfileRefreshEffect` 自己去订阅事件流。
 *
 * 这是对上一轮的整改：只直接调 `viewModel.refreshOnForeground` 的测试删掉整个 Effect 也照样绿，
 * 等于没打到生产调用点。这里从 `RealtimeEventDispatcher.socialEvents` 上派发事件，
 * 断言的却是屏幕真的渲染出来的评论数。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AuthorProfileEffectRenderTest {

    @get:Rule
    val compose = createComposeRule()

    private val author = UserDto(id = "author-1", name = "Ada")

    @After
    fun tearDown() {
        CurrentSession.override = null
    }

    private fun post(commentCount: Int) = PostDto(
        id = "post-1",
        author = author,
        content = "hello",
        createdAt = 1L,
        commentCount = commentCount,
    )

    @Test
    fun commentEventForVisiblePostRewritesRenderedCommentCount() {
        val count = arrayOf(1)
        val dispatcher = DefaultRealtimeEventDispatcher()
        val viewModel = buildViewModel(dispatcher, count = { count[0] })

        compose.setContent {
            ScreenTheme { AuthorProfileScreen(authorId = author.id, viewModel = viewModel) }
        }
        compose.waitForIdle()
        assertEquals("1", renderedCommentCount())

        count[0] = 0
        dispatcher.dispatch(
            RealtimeDomainEvent.SocialUpdate(kind = "post_comments_changed", targetId = "post-1")
        )
        // 事件 → Effect → 刷新 → 重组：全链路走真实的 effect，而不是直接调 VM。
        compose.waitUntil(timeoutMillis = 5_000L) { renderedCommentCount() == "0" }
        assertEquals("0", renderedCommentCount())
    }

    @Test
    fun commentEventForPostNotOnThisPageDoesNotReload() {
        val postsCalls = intArrayOf(0)
        val dispatcher = DefaultRealtimeEventDispatcher()
        val viewModel = buildViewModel(dispatcher, count = { 1 }, onPostsCall = { postsCalls[0]++ })

        compose.setContent {
            ScreenTheme { AuthorProfileScreen(authorId = author.id, viewModel = viewModel) }
        }
        compose.waitForIdle()
        assertEquals("1", renderedCommentCount())
        val callsAfterFirstPage = postsCalls[0]

        dispatcher.dispatch(
            RealtimeDomainEvent.SocialUpdate(kind = "post_comments_changed", targetId = "post-other")
        )
        compose.waitForIdle()

        assertEquals("与本页无关的动态不得触发重拉", callsAfterFirstPage, postsCalls[0])
        assertEquals("1", renderedCommentCount())
    }

    /** 读屏幕上**真正渲染出来**的评论数（点赞数是另一个节点，不会被误读）。 */
    private fun renderedCommentCount(): String =
        compose.onNodeWithTag(AuthorProfileTags.commentCount, useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsProperties.Text]
            .joinToString("")

    private fun buildViewModel(
        dispatcher: DefaultRealtimeEventDispatcher,
        count: () -> Int,
        onPostsCall: () -> Unit = {},
    ): AuthorProfileViewModel {
        CurrentSession.override = { SessionSnapshot("owner-token", "owner-1") }
        val application = ApplicationProvider.getApplicationContext<Application>()
        return AuthorProfileViewModel(
            application = application,
            loadAuthor = { Result.success(author) },
            loadBlockedUserIds = { Result.success(emptyList()) },
            loadPosts = { _, _, _, _ ->
                onPostsCall()
                Result.success(listOf(post(count())))
            },
            socialEventsProvider = { dispatcher.socialEvents },
        )
    }
}

@androidx.compose.runtime.Composable
private fun ScreenTheme(content: @androidx.compose.runtime.Composable () -> Unit) {
    MochiTheme(
        colors = mochiLightColorScheme(),
        textStyles = defaultTextStyles(),
        shapes = defaultShapes(),
        motionScheme = defaultMotionScheme(),
        materials = MochiMaterials(),
        shadows = MochiShadows(),
        systemBarAppearance = false,
    ) {
        MaterialTheme(
            colorScheme = MaodouLightScheme,
            typography = MaodouDesign.Typography,
            shapes = MaodouDesign.Shapes,
        ) {
            CompositionLocalProvider(
                LocalChatPalette provides LightChatPalette,
                LocalMotionSettings provides MotionSettings(animationsEnabled = false, durationScale = 0f),
            ) { content() }
        }
    }
}
