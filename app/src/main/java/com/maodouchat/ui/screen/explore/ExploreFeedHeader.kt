package com.maodouchat.ui.screen.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import com.maodouchat.R
import com.maodouchat.ui.component.SearchBar
import com.maodouchat.ui.theme.LocalLiquidGlassBackdrop
import com.maodouchat.ui.theme.LocalLiquidGlassBlur
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled

@Composable
internal fun ExploreFeedHeader(
    feedSearch: String,
    onFeedSearchChange: (String) -> Unit,
    focusRequester: FocusRequester,
    showOnlyMine: Boolean,
    onToggleOnlyMine: () -> Unit,
    showOnlyMedia: Boolean,
    onToggleOnlyMedia: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenMoments: (() -> Unit)? = null,
    onOpenNearby: (() -> Unit)? = null
) {
    val glassEnabled = LocalLiquidGlassEnabled.current
    val glassBlur = LocalLiquidGlassBlur.current
    val backdrop = if (glassEnabled) LocalLiquidGlassBackdrop.current else null
    val baseBg = MaterialTheme.colorScheme.background

    val headerSurface = if (backdrop != null) {
        val tint = baseBg.copy(alpha = 0.72f)
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { RectangleShape },
            effects = {
                vibrancy()
                blur(6.dp.toPx() * glassBlur)
            },
            onDrawSurface = { drawRect(tint) }
        )
    } else {
        Modifier.background(baseBg.copy(alpha = 0.96f))
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(headerSurface)
            .padding(top = 4.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        SearchBar(
            value = feedSearch,
            onValueChange = { onFeedSearchChange(it.take(160)) },
            placeholder = stringResource(R.string.explore_feed_search_hint),
            modifier = Modifier.fillMaxWidth(),
            focusRequester = focusRequester,
            useGlass = true
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = showOnlyMine,
                onClick = onToggleOnlyMine,
                label = { Text(stringResource(R.string.explore_feed_only_mine)) }
            )
            FilterChip(
                selected = showOnlyMedia,
                onClick = onToggleOnlyMedia,
                label = { Text(stringResource(R.string.explore_feed_only_media)) }
            )
            if (onOpenMoments != null) {
                AssistChip(
                    onClick = onOpenMoments,
                    label = { Text(stringResource(R.string.explore_moments)) },
                    leadingIcon = {
                        Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                )
            }
            if (onOpenNearby != null) {
                AssistChip(
                    onClick = onOpenNearby,
                    label = { Text(stringResource(R.string.explore_nearby)) },
                    leadingIcon = {
                        Icon(Icons.Outlined.LocationOn, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                )
            }
        }
    }
}
