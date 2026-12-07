package com.maodouchat.ui.screen.explore

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.R
import com.maodouchat.core.model.PostDto
import com.maodouchat.core.model.UserDto
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 发现页卡片的两条行为门禁（第 11 轮为「单卡冷组合 79 → 76」做的两处改动）。
 *
 * 改动的都是「组合结构」，所以必须证明可见行为没丢：
 *
 * 1. 时间/已编辑/可见性三行合成一句 AnnotatedString 之后，界面上仍能看到
 *    「时间 · 可见性」，且不再有独立的可见性节点（说明是真合并，不是删掉）；
 * 2. `DropdownMenu` 改成 `if (menuExpanded)` 懒组合之后，点「更多」菜单仍能弹出。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ExplorePostCardBehaviorTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun post(editedAt: Long? = null) = PostDto(
        id = "post-0",
        author = UserDto(id = "user-0", name = "作者 0"),
        content = "第 0 条动态正文，长度用来撑开卡片，模拟真实信息流。",
        createdAt = System.currentTimeMillis() - 3 * 60_000L,
        editedAt = editedAt,
        likeCount = 3,
        commentCount = 2,
    )

    private fun setCard(post: PostDto) {
        compose.setContent {
            MaterialTheme {
                PostCard(post = post, onLike = {}, onComment = {}, onDelete = {})
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun timeLineIsMergedIntoOneNodeWithSeparator() {
        val visibility = compose.activity.getString(R.string.explore_visibility_public)
        setCard(post(editedAt = 1_700_000_000_000L))

        val separatorNodes = compose.onAllNodes(hasText("·", substring = true)).fetchSemanticsNodes()
        assertTrue("时间行没有合并成带「·」的单个节点（找到 ${separatorNodes.size} 个）", separatorNodes.size == 1)

        @Suppress("UNCHECKED_CAST")
        val texts = separatorNodes.first().config
            .first { it.key.name == "Text" }.value as List<String>
        val text = texts.joinToString("")
        assertTrue("合并后的时间行缺少可见性文案「$visibility」：$text", text.contains(visibility))
        assertTrue(
            "可见性文案不该再有独立节点",
            compose.onAllNodesWithText(visibility).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun overflowMenuStillOpensWithLazyComposition() {
        setCard(post())
        val menuLabel = compose.activity.getString(R.string.explore_report_post)
        assertTrue(
            "菜单未展开时不该已经组合出菜单项",
            compose.onAllNodesWithText(menuLabel).fetchSemanticsNodes().isEmpty(),
        )
        compose.onNodeWithContentDescription(compose.activity.getString(R.string.chat_more)).performClick()
        compose.waitForIdle()
        assertTrue(
            "点「更多」后菜单没有弹出",
            compose.onAllNodesWithText(menuLabel).fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
