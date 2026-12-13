package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.MediaCenterCategory
import com.maodouchat.domain.messaging.MediaCenterItem
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 媒体中心顶栏：标题 + 分类标签栏（第 21 轮从 `MediaCenterScreen` 抽出）。
 *
 * 高度对齐 TG：`MediaActivity` 的顶栏就是 `ActionBar.getCurrentActionBarHeight()`
 * （`ui/Components/MediaActivity.java:424`、`:431`），竖屏返回 `dp(56)`
 * （`ui/ActionBar/ActionBar.java:2124`–`:2133`；横屏 48、平板 58）。
 * M3 `TopAppBar` 默认 64dp，这里用既有令牌 `Size.topBarCollapsedHeight`（56dp）压到 TG 值；
 * 标题单行 20sp 居中，56dp 不裁切。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MediaCenterTopBar(
    category: MediaCenterCategory,
    items: List<MediaCenterItem>,
    onBack: () -> Unit,
    onCategorySelected: (MediaCenterCategory) -> Unit,
) {
    Column {
        TopAppBar(
            title = { Text(stringResource(R.string.media_center_title), color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.headingSemantics()) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.common_back), tint = MaterialTheme.colorScheme.primary)
                }
            },
            expandedHeight = MaodouDesign.Size.topBarCollapsedHeight,
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            modifier = Modifier.testTag(MEDIA_CENTER_TOP_BAR_TAG)
        )
        PrimaryTabRow(selectedTabIndex = category.ordinal, containerColor = MaterialTheme.colorScheme.surface) {
            MediaCenterCategory.entries.forEach { tab ->
                val count = items.count { it.category == tab }
                Tab(
                    selected = category == tab,
                    onClick = { onCategorySelected(tab) },
                    text = { Text("${stringResource(tab.labelResource())} ($count)", maxLines = 1) }
                )
            }
        }
    }
}

internal const val MEDIA_CENTER_TOP_BAR_TAG = "mediaCenterTopBar"
