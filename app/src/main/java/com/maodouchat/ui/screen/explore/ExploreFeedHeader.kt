package com.maodouchat.ui.screen.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import com.maodouchat.ui.theme.MaodouDesign
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ui.component.SearchBar
import com.maodouchat.ui.component.mochi.MaodouChip
import com.maodouchat.ui.theme.LocalLiquidGlassBackdrop
import com.maodouchat.ui.theme.LocalLiquidGlassBlur
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled
import com.maodouchat.ui.theme.glassSurface

@OptIn(ExperimentalLayoutApi::class)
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
        Modifier.glassSurface(
            backdrop = backdrop,
            shape = RectangleShape,
            tint = tint,
            blurRadius = MaodouDesign.Glass.blurSubtle * glassBlur,
            fallbackTint = baseBg.copy(alpha = 0.96f),
        )
    } else {
        Modifier.background(baseBg.copy(alpha = 0.96f))
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(headerSurface)
            .padding(top = MaodouDesign.Spacing.xs, bottom = MaodouDesign.Spacing.tight),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)
    ) {
        SearchBar(
            value = feedSearch,
            onValueChange = { onFeedSearchChange(it.take(160)) },
            placeholder = stringResource(R.string.explore_feed_search_hint),
            modifier = Modifier.fillMaxWidth(),
            focusRequester = focusRequester,
            useGlass = true
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)
        ) {
            MaodouChip(
                label = stringResource(R.string.explore_feed_only_mine),
                selected = showOnlyMine,
                onClick = onToggleOnlyMine
            )
            MaodouChip(
                label = stringResource(R.string.explore_feed_only_media),
                selected = showOnlyMedia,
                onClick = onToggleOnlyMedia
            )
            if (onOpenMoments != null) {
                AssistChip(
                    onClick = onOpenMoments,
                    label = { Text(stringResource(R.string.explore_moments)) },
                    leadingIcon = {
                        Icon(Icons.Outlined.PhotoLibrary, contentDescription = null, modifier = Modifier.size(MaodouDesign.Size.iconSmall))
                    }
                )
            }
            if (onOpenNearby != null) {
                AssistChip(
                    onClick = onOpenNearby,
                    label = { Text(stringResource(R.string.explore_nearby)) },
                    leadingIcon = {
                        Icon(Icons.Outlined.LocationOn, contentDescription = null, modifier = Modifier.size(MaodouDesign.Size.iconSmall))
                    }
                )
            }
        }
    }
}
