package com.maodouchat.ui.screen.explore

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.EmptyStateType
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouEmptyState

// 动态流空态簇（迁移到 Mochi 封装后从 ExploreFeedScreen 抽出，纯搬移，调用点与文案不变）。

@Composable
internal fun FeedErrorEmptyState(message: String, onRetry: () -> Unit) {
    MaodouEmptyState(
        title = stringResource(R.string.explore_posts_load_failed),
        message = message,
        icon = { ExploreEmptyStateIcon(EmptyStateType.NETWORK_ERROR) },
        action = {
            MaodouButton(onClick = onRetry, style = MaodouButtonStyle.Tonal) {
                Text(stringResource(R.string.empty_state_retry))
            }
        }
    )
}

@Composable
internal fun FeedEmptyState(onCompose: () -> Unit) {
    MaodouEmptyState(
        title = stringResource(R.string.explore_empty_title),
        message = stringResource(R.string.explore_empty_subtitle),
        icon = { ExploreEmptyStateIcon(EmptyStateType.MOMENTS) },
        action = {
            MaodouButton(onClick = onCompose, style = MaodouButtonStyle.Tonal) {
                Text(stringResource(R.string.explore_empty_action))
            }
        }
    )
}

@Composable
internal fun FeedSearchEmptyState(modifier: Modifier = Modifier, onClear: () -> Unit) {
    MaodouEmptyState(
        title = stringResource(R.string.explore_feed_search_empty),
        message = stringResource(R.string.chat_empty_search_subtitle).takeIf { it.isNotBlank() },
        icon = { ExploreEmptyStateIcon(EmptyStateType.SEARCH) },
        action = {
            MaodouButton(onClick = onClear, style = MaodouButtonStyle.Tonal) {
                Text(stringResource(R.string.common_clear))
            }
        },
        modifier = modifier
    )
}
