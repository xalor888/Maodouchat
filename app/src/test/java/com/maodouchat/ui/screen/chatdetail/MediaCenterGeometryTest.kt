package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.MediaCenterCategory
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.MediaCenterItem
import com.maodouchat.ui.theme.MaodouDesign
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 媒体中心几何守卫（第 21 轮，TG 实值对照）。
 *
 * - 顶栏：TG `MediaActivity` 用 `ActionBar.getCurrentActionBarHeight()`
 *   （`ui/Components/MediaActivity.java:424`、`:431`），竖屏 `dp(56)`
 *   （`ui/ActionBar/ActionBar.java:2124`–`:2133`）。M3 `TopAppBar` 默认 64dp，
 *   回退到默认值这条会红。
 * - 网格：TG 列数取 `SharedConfig.mediaColumnsCount`，默认 3
 *   （`messenger/SharedConfig.java:349`、`:666`）→ `SharedMediaLayout.mediaColumnsCount[]`
 *   （`ui/Components/SharedMediaLayout.java:808`、`:1733`）→ `setSpanCount`（`:7191`）。
 *   在 800dp 宽屏上 3 列每格 ≈ 262.67dp；回退成 `GridCells.Adaptive(112dp)` 会变 7 列，这条会红。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class MediaCenterGeometryTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `media center top bar is 56dp tall like telegram action bar`() {
        compose.setContent {
            MaterialTheme {
                MediaCenterTopBar(
                    category = MediaCenterCategory.MEDIA,
                    items = emptyList(),
                    onBack = {},
                    onCategorySelected = {}
                )
            }
        }

        val bounds = compose.onNodeWithTag(MEDIA_CENTER_TOP_BAR_TAG).getUnclippedBoundsInRoot()
        assertEquals(56f, (bounds.bottom - bounds.top).value, 0.5f)
        assertEquals(56.dp, MaodouDesign.Size.topBarCollapsedHeight)
    }

    @Test
    @Config(sdk = [34], qualifiers = "w800dp-h1280dp")
    fun `media grid keeps three fixed columns on a wide screen like telegram default`() {
        compose.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    MediaGrid(
                        items = listOf(gridItem("a"), gridItem("b"), gridItem("c")),
                        onOpenMessage = {},
                        onPreview = {},
                        onExportActions = {}
                    )
                }
            }
        }

        // 800dp 内容宽：800 − 2×3dp 外边距 = 794；两个 3dp 列间距 → (794 − 6) / 3 ≈ 262.67dp。
        val first = compose.onAllNodesWithTag(MEDIA_GRID_ITEM_TAG)[0].getUnclippedBoundsInRoot()
        assertEquals(262.67f, (first.right - first.left).value, 1f)
        assertEquals(3, MEDIA_GRID_COLUMNS)
    }

    private fun gridItem(id: String) = MediaCenterItem(
        message = Message(
            id = id,
            chatId = "c1",
            senderId = "u1",
            content = "file:///nonexistent/$id.jpg",
            type = MessageType.IMAGE,
            status = MessageStatus.SENT
        ),
        category = MediaCenterCategory.MEDIA
    )
}
