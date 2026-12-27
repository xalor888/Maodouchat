package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SentimentSatisfiedAlt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import com.maodouchat.R
import com.maodouchat.domain.messaging.StickerPackInstallState
import com.maodouchat.domain.messaging.StickerStoreFilter
import com.maodouchat.domain.messaging.StickerStoreItem
import com.maodouchat.domain.messaging.StickerStorePolicy
import com.maodouchat.domain.messaging.StickerStoreSummary
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.Outline
import com.maodouchat.ui.theme.Primary

internal enum class StickerManagerTab {
    BUILT_IN,
    STORE,
}

internal data class StickerStoreUiState(
    val items: List<StickerStoreItem> = emptyList(),
    val summary: StickerStoreSummary? = null,
    val query: String = "",
    val filter: StickerStoreFilter = StickerStoreFilter.ALL,
    val selectedTag: String? = null,
    val isLoading: Boolean = false,
    val loadFailed: Boolean = false,
    val statusMessage: String? = null,
    val downloadingPackId: String? = null,
    val removingPackId: String? = null,
)

@Composable
internal fun StickerPackStoreContent(
    state: StickerStoreUiState,
    onQueryChange: (String) -> Unit,
    onFilterChange: (StickerStoreFilter) -> Unit,
    onTagToggle: (String) -> Unit,
    onRefresh: () -> Unit,
    onClearCache: () -> Unit,
    onDownloadPack: (String) -> Unit,
    onRemovePack: (String) -> Unit,
) {
    val palette = LocalChatPalette.current
    val availableTags = remember(state.items) {
        StickerStorePolicy.availableTags(state.items.map { it.pack })
    }
    val filteredItems = remember(state.items, state.query, state.filter, state.selectedTag) {
        StickerStorePolicy.filterItems(
            items = state.items,
            query = state.query,
            filter = state.filter,
            selectedTag = state.selectedTag,
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            val summaryText = state.summary?.let { summary ->
                stringResource(
                    R.string.sticker_store_cache_summary,
                    summary.installedPackCount,
                    summary.maxPacks,
                    StickerStorePolicy.formatByteSize(summary.totalCachedBytes),
                    StickerStorePolicy.formatByteSize(summary.maxTotalBytes),
                )
            } ?: stringResource(R.string.sticker_store_remote_title)
            Text(
                text = summaryText,
                style = MaterialTheme.typography.labelMedium,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if ((state.summary?.totalCachedBytes ?: 0L) > 0L) {
                TextButton(
                    onClick = onClearCache,
                    enabled = state.downloadingPackId == null && state.removingPackId == null,
                ) {
                    Text(stringResource(R.string.sticker_store_clear_cache))
                }
            }
            IconButton(
                onClick = onRefresh,
                enabled = !state.isLoading,
                modifier = Modifier.size(MaodouDesign.Size.controlDense),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = stringResource(R.string.sticker_store_remote_refresh),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(MaodouDesign.Size.iconCompact),
                )
            }
        }

        if (!state.statusMessage.isNullOrBlank()) {
            Text(
                text = state.statusMessage,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary,
            )
        }

        OutlinedTextField(
            value = state.query,
            onValueChange = { onQueryChange(it.take(64)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text(stringResource(R.string.sticker_store_search_hint)) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    modifier = Modifier.size(MaodouDesign.Size.iconDense),
                )
            },
            trailingIcon = if (state.query.isNotEmpty()) {
                {
                    IconButton(
                        onClick = { onQueryChange("") },
                        modifier = Modifier.size(MaodouDesign.Size.controlDense),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.common_cancel),
                            modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                        )
                    }
                }
            } else {
                null
            },
            textStyle = MaterialTheme.typography.bodySmall,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Primary,
                unfocusedBorderColor = Outline,
            ),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
        ) {
            StickerPackChip(
                label = stringResource(R.string.sticker_store_filter_all),
                selected = state.filter == StickerStoreFilter.ALL,
                onClick = { onFilterChange(StickerStoreFilter.ALL) },
            )
            StickerPackChip(
                label = stringResource(R.string.sticker_store_filter_installed),
                selected = state.filter == StickerStoreFilter.INSTALLED,
                onClick = { onFilterChange(StickerStoreFilter.INSTALLED) },
            )
            StickerPackChip(
                label = stringResource(R.string.sticker_store_filter_available),
                selected = state.filter == StickerStoreFilter.AVAILABLE,
                onClick = { onFilterChange(StickerStoreFilter.AVAILABLE) },
            )
        }

        if (availableTags.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
            ) {
                availableTags.forEach { tag ->
                    StickerPackChip(
                        label = "#$tag",
                        selected = state.selectedTag.equals(tag, ignoreCase = true),
                        onClick = { onTagToggle(tag) },
                    )
                }
            }
        }

        when {
            state.isLoading && state.items.isEmpty() -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = MaodouDesign.Spacing.lg),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(MaodouDesign.Size.iconCompact),
                        strokeWidth = MaodouDesign.Stroke.actionIndicator,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                    Text(
                        text = stringResource(R.string.sticker_store_loading),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                    )
                }
            }

            state.loadFailed && state.items.isEmpty() -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = MaodouDesign.Spacing.lg),
                ) {
                    Text(
                        text = stringResource(R.string.sticker_store_download_failed),
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                    )
                    TextButton(onClick = onRefresh) {
                        Text(stringResource(R.string.sticker_store_retry))
                    }
                }
            }

            state.items.isEmpty() -> {
                Text(
                    text = stringResource(R.string.sticker_store_remote_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textHint,
                    modifier = Modifier.padding(vertical = MaodouDesign.Spacing.md),
                )
            }

            filteredItems.isEmpty() -> {
                Text(
                    text = stringResource(R.string.sticker_store_search_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textHint,
                    modifier = Modifier.padding(vertical = MaodouDesign.Spacing.md),
                )
            }

            else -> {
                filteredItems.forEach { item ->
                    val busy = state.downloadingPackId != null || state.removingPackId != null
                    StickerStorePackCard(
                        item = item,
                        isDownloading = state.downloadingPackId == item.pack.id,
                        isRemoving = state.removingPackId == item.pack.id,
                        actionsEnabled = !busy,
                        onDownload = { onDownloadPack(item.pack.id) },
                        onRemove = { onRemovePack(item.pack.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun StickerStorePackCard(
    item: StickerStoreItem,
    isDownloading: Boolean,
    isRemoving: Boolean,
    actionsEnabled: Boolean,
    onDownload: () -> Unit,
    onRemove: () -> Unit,
) {
    val palette = LocalChatPalette.current
    val pack = item.pack
    val local = item.local
    val coverUrl = StickerStorePolicy.resolvedCoverUrl(pack)
    val countLabel = pluralStringResource(
        R.plurals.sticker_store_pack_count,
        local.totalFiles,
        local.totalFiles,
    )
    val metaParts = buildList {
        add(countLabel)
        pack.author?.takeIf { it.isNotBlank() }?.let { author ->
            add(stringResource(R.string.sticker_store_author_format, author))
        }
        if (local.sizeBytes > 0L) {
            add(StickerStorePolicy.formatByteSize(local.sizeBytes))
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaodouDesign.DesignShapes.control,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(
            width = MaodouDesign.Stroke.hairlineBorder,
            color = palette.textHint.copy(alpha = 0.2f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.compact, vertical = MaodouDesign.Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(
                    modifier = Modifier
                        .size(MaodouDesign.Size.controlTile)
                        .clip(MaodouDesign.DesignShapes.small)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SentimentSatisfiedAlt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(MaodouDesign.Size.iconMedium),
                    )
                    if (coverUrl != null) {
                        AsyncImage(
                            model = coverUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
                ) {
                    Text(
                        text = StickerStorePolicy.displayTitle(pack),
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            pack.description?.takeIf { it.isNotBlank() }?.let { description ->
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (pack.tags.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)) {
                    pack.tags.take(3).forEach { tag ->
                        Text(
                            text = "#$tag",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(MaodouDesign.DesignShapes.extraSmall)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.08f))
                                .padding(
                                    horizontal = MaodouDesign.Spacing.tight,
                                    vertical = MaodouDesign.Spacing.xxs,
                                ),
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                when (local.installState) {
                    StickerPackInstallState.INSTALLED -> {
                        Text(
                            text = stringResource(R.string.sticker_store_installed_badge),
                            style = MaterialTheme.typography.labelMedium,
                            color = Primary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    StickerPackInstallState.PARTIAL -> {
                        Text(
                            text = stringResource(
                                R.string.sticker_store_partial_badge,
                                local.cachedFiles,
                                local.totalFiles,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    StickerPackInstallState.NOT_INSTALLED -> {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }

                if (isDownloading || isRemoving) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                        strokeWidth = MaodouDesign.Stroke.actionIndicator,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    when (local.installState) {
                        StickerPackInstallState.INSTALLED -> {
                            TextButton(onClick = onRemove, enabled = actionsEnabled) {
                                Text(
                                    text = stringResource(R.string.sticker_store_remove),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                        StickerPackInstallState.PARTIAL -> {
                            TextButton(onClick = onRemove, enabled = actionsEnabled) {
                                Text(
                                    text = stringResource(R.string.sticker_store_remove),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            TextButton(onClick = onDownload, enabled = actionsEnabled) {
                                Text(stringResource(R.string.sticker_store_repair))
                            }
                        }
                        StickerPackInstallState.NOT_INSTALLED -> {
                            TextButton(onClick = onDownload, enabled = actionsEnabled) {
                                Text(stringResource(R.string.sticker_store_remote_download))
                            }
                        }
                    }
                }
            }
        }
    }
}
