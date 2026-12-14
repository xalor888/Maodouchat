package com.maodouchat.ui.screen.explore

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.PostDto
import com.maodouchat.core.model.UserDto
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 发现页重做几何守卫：
 * 正文 15sp/21sp、单图按比例、九宫格 2dp 间距 / 12dp 圆角、作者头像 40dp、操作栏计数与点击。
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class ExploreRedesignTest {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `post body typography is 15sp over 21sp`() {
        assertEquals(15f, ExplorePostBodyStyle.fontSize.value, 0.01f)
        assertEquals(21f, ExplorePostBodyStyle.lineHeight.value, 0.01f)
    }

    @Test
    fun `image tokens use 12dp radius and 2dp gap`() {
        assertEquals("图片圆角", 12f, ExploreImageCornerRadius.value, 0.01f)
        assertEquals("图片间距", 2f, ExploreImageGap.value, 0.01f)
    }

    @Test
    fun `single image keeps a proportional aspect ratio and the shared corner radius`() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp)) {
                    ImageGrid(listOf("https://example.com/one.jpg"))
                }
            }
        }
        compose.waitForIdle()

        val bounds = compose.onNodeWithTag(exploreImageTestTag(0)).getUnclippedBoundsInRoot()
        val width = (bounds.right - bounds.left).value
        val height = (bounds.bottom - bounds.top).value
        assertEquals("单图宽度占比", 360f * 0.82f, width, 1.5f)
        assertEquals("单图宽高比", ExploreImageSingleAspectRatio, width / height, 0.06f)
    }

    @Test
    fun `nine image grid uses 2dp horizontal and vertical gaps`() {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.width(360.dp)) {
                    ImageGrid(List(9) { "https://example.com/$it.jpg" })
                }
            }
        }
        compose.waitForIdle()

        val first = compose.onNodeWithTag(exploreImageTestTag(0)).getUnclippedBoundsInRoot()
        val second = compose.onNodeWithTag(exploreImageTestTag(1)).getUnclippedBoundsInRoot()
        val below = compose.onNodeWithTag(exploreImageTestTag(3)).getUnclippedBoundsInRoot()
        assertEquals("横向间距", 2f, (second.left - first.right).value, 0.5f)
        assertEquals("纵向间距", 2f, (below.top - first.bottom).value, 0.5f)
    }

    @Test
    fun `post card uses a 40dp author avatar and shows action counts`() {
        var likes = 0
        var comments = 0
        var shares = 0
        val post = PostDto(
            id = "post-1",
            author = UserDto(id = "u1", name = "Alice"),
            content = "第 1 条动态正文，检查 15sp/21sp 与操作栏计数。",
            createdAt = System.currentTimeMillis() - 60_000L,
            likeCount = 12,
            commentCount = 7
        )
        compose.setContent {
            MaterialTheme {
                PostCard(
                    post = post,
                    onLike = { likes++ },
                    onComment = { comments++ },
                    onDelete = {},
                    onShare = { shares++ }
                )
            }
        }
        compose.waitForIdle()

        val avatar = compose.onNodeWithText("A", useUnmergedTree = true)
            .onParent()
            .getUnclippedBoundsInRoot()
        assertEquals("作者头像直径", 40f, (avatar.right - avatar.left).value, 0.5f)
        compose.onNodeWithText("12").assertExists()
        compose.onNodeWithText("7").assertExists()

        compose.onNodeWithContentDescription(context.getString(R.string.explore_like)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.explore_comment)).performClick()
        compose.onNodeWithContentDescription(context.getString(R.string.chat_share)).performClick()
        assertEquals("赞回调", 1, likes)
        assertEquals("评论回调", 1, comments)
        assertEquals("分享回调", 1, shares)
    }
}
