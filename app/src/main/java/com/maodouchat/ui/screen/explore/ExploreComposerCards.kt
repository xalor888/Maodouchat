package com.maodouchat.ui.screen.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.maodouchat.R
import com.maodouchat.ui.component.OwnerScopedImageKeys
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun CompactComposer(
    expanded: Boolean,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
    text: String,
    imageDrafts: List<PostImageDraft>,
    visibilityOptions: List<VisibilityOption>,
    selectedVisibility: String,
    isPublishing: Boolean,
    canPublish: Boolean,
    visibilityReady: Boolean,
    onTextChange: (String) -> Unit,
    onPickImages: () -> Unit,
    onPasteImages: () -> Unit,
    onRemoveImage: (String) -> Unit,
    onRetryImage: (String) -> Unit,
    onVisibilitySelected: (String) -> Unit,
    onClear: () -> Unit,
    onPublish: () -> Unit,
) {
    if (!expanded) {
        Surface(
            shape = MaodouDesign.DesignShapes.card,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(MaodouDesign.Stroke.hairlineBorder, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)),
            modifier = Modifier
                .fillMaxWidth()
        .defaultMinSize(minHeight = MaodouDesign.Size.composerCardMinHeight)
                .clip(MaodouDesign.DesignShapes.card)
                .clickable(onClick = onExpand)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaodouDesign.Spacing.rowGutter, vertical = MaodouDesign.Spacing.compact)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(MaodouDesign.Size.iconLarge)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Outlined.EditNote,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(MaodouDesign.Size.iconDense)
                        )
                    }
                }
                Spacer(Modifier.width(MaodouDesign.Spacing.md))
                Text(
                    stringResource(R.string.explore_share_placeholder),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    Icons.Outlined.AddPhotoAlternate,
                    contentDescription = stringResource(R.string.explore_add_images, 0),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(MaodouDesign.Size.iconAction)
                )
            }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                stringResource(R.string.explore_share_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            MaodouButton(
                onClick = onCollapse,
                style = MaodouButtonStyle.Text,
                modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
            ) {
                Text(stringResource(R.string.common_close), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        ComposerCard(
            text = text,
            imageDrafts = imageDrafts,
            visibilityOptions = visibilityOptions,
            selectedVisibility = selectedVisibility,
            isPublishing = isPublishing,
            canPublish = canPublish,
            visibilityReady = visibilityReady,
            onTextChange = onTextChange,
            onPickImages = onPickImages,
            onPasteImages = onPasteImages,
            onRemoveImage = onRemoveImage,
            onRetryImage = onRetryImage,
            onVisibilitySelected = onVisibilitySelected,
            onClear = onClear,
            onPublish = onPublish
        )
    }
}

internal val ExploreImageCornerRadius = MaodouDesign.Radius.control
internal val ExploreImageGap = MaodouDesign.Spacing.xxs
internal const val ExploreImageSingleAspectRatio = 4f / 3f

internal fun exploreImageTestTag(index: Int): String = "exploreImage_$index"

@Composable
internal fun ImageGrid(imageUrls: List<String>) {
    val context = LocalContext.current
    val columns = when (imageUrls.size) {
        1 -> 1
        2, 4 -> 2
        else -> 3
    }
    var galleryIndex by remember { mutableStateOf<Int?>(null) }

    if (columns == 1 && imageUrls.isNotEmpty()) {
        AsyncImage(
            model = OwnerScopedImageKeys.request(context = context, data = imageUrls[0], sizeWidth = 480, sizeHeight = 360),
            contentDescription = stringResource(R.string.explore_post_image),
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth(0.82f)
                .aspectRatio(ExploreImageSingleAspectRatio)
                .clip(RoundedCornerShape(ExploreImageCornerRadius))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .testTag(exploreImageTestTag(0))
                .clickable { galleryIndex = 0 }
        )
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(ExploreImageGap)) {
            val rows = imageUrls.chunked(columns)
            rows.forEachIndexed { rowIdx, rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ExploreImageGap)
                ) {
                    rowItems.forEachIndexed { colIdx, url ->
                        val flatIndex = rowIdx * columns + colIdx
                        AsyncImage(
                            model = OwnerScopedImageKeys.request(context = context, data = url, sizeWidth = 300, sizeHeight = 300),
                            contentDescription = stringResource(R.string.explore_post_image),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(ExploreImageCornerRadius))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                .testTag(exploreImageTestTag(flatIndex))
                                .clickable { galleryIndex = flatIndex }
                        )
                    }
                    repeat(columns - rowItems.size) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }

    galleryIndex?.let { rawIndex ->
        ExploreImageGalleryDialog(
            imageUrls = imageUrls,
            selectedIndex = rawIndex,
            onIndexChange = { galleryIndex = it },
            onDismiss = { galleryIndex = null }
        )
    }
}
