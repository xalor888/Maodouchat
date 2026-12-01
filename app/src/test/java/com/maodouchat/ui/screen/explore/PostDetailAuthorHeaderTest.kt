package com.maodouchat.ui.screen.explore

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.PostDto
import com.maodouchat.core.model.UserDto
import org.junit.Assert.assertEquals
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import com.maodouchat.ui.theme.LightChatPalette
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouLightScheme
import com.maodouchat.ui.theme.MotionSettings
import ui.feice.mochi.theme.MochiMaterials
import ui.feice.mochi.theme.MochiShadows
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.theme.defaultMotionScheme
import ui.feice.mochi.theme.defaultShapes
import ui.feice.mochi.theme.defaultTextStyles
import ui.feice.mochi.theme.lightColorScheme as mochiLightColorScheme
import com.maodouchat.ui.theme.MaodouDesign

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PostDetailAuthorHeaderTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun onlineLabelIsInAuthorInformationColumnBesideName() {
        val post = onlinePost()
        compose.setContent {
            PostDetailAuthorHeaderTheme {
                Box(Modifier.fillMaxSize().padding(24.dp)) {
                    PostDetailAuthorHeader(
                        post = post,
                        currentUserId = null,
                        viewModel = NoopViewModelActions,
                        onOpenAuthor = {},
                    )
                }
            }
        }

        val nameNode = findByUnmergedTestTag(PostDetailAuthorHeaderTags.name)
        val onlineNode = findByUnmergedTestTag(PostDetailAuthorHeaderTags.online)
        val nameBounds = nameNode.boundsInRoot
        val onlineBounds = onlineNode.boundsInRoot
        val maxGapPx = with(compose.density) { 8.dp.toPx() }

        assertTrue(abs(nameBounds.top - onlineBounds.top) <= maxGapPx)
        assertTrue(onlineBounds.left >= nameBounds.left)
        assertTrue(onlineBounds.left - nameBounds.right <= maxGapPx)
    }

    private fun findByUnmergedTestTag(tag: String) = compose.onNode(
        SemanticsMatcher("has unmerged test tag '$tag'") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag) == tag
        },
        useUnmergedTree = true,
    ).fetchSemanticsNode()

    private fun onlinePost() = PostDto(
        id = "post-1",
        author = UserDto(id = "author-1", name = "Ada", isOnline = true),
        content = "",
        createdAt = 1L,
    )
}

private object NoopViewModelActions : PostDetailViewModelActions {
    override fun blockPostAuthor(userId: String) {}
    override fun reportPost(post: PostDto) {}
}

@androidx.compose.runtime.Composable
private fun PostDetailAuthorHeaderTheme(content: @androidx.compose.runtime.Composable () -> Unit) {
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
            ) {
                content()
            }
        }
    }
}
