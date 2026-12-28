package com.maodouchat.ui.screen.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import coil.compose.AsyncImage
import com.maodouchat.R
import com.maodouchat.domain.conversation.Story
import com.maodouchat.ui.component.OwnerScopedImageKeys
import com.maodouchat.ui.theme.MaodouDesign

private const val STORY_VIEWER_IMAGE_MAX_WIDTH = 1_440
private const val STORY_VIEWER_IMAGE_MAX_HEIGHT = 2_560

@Composable
internal fun BoxScope.StoryViewerImageBackdrop(
    imageUrl: String?,
    imageRetryTick: Int,
    onImageLoadStateChange: (StoryImageLoadState) -> Unit,
) {
    val context = LocalContext.current
    val imageRequest = remember(context, imageUrl, imageRetryTick) {
        OwnerScopedImageKeys.request(
            context = context,
            data = imageUrl,
            crossfade = true,
            sizeWidth = STORY_VIEWER_IMAGE_MAX_WIDTH,
            sizeHeight = STORY_VIEWER_IMAGE_MAX_HEIGHT,
        )
    }
    AsyncImage(
        model = imageRequest,
        contentDescription = stringResource(R.string.story_image_preview_cd),
        contentScale = ContentScale.Fit,
        onLoading = { onImageLoadStateChange(StoryImageLoadState.LOADING) },
        onSuccess = { onImageLoadStateChange(StoryImageLoadState.READY) },
        onError = { onImageLoadStateChange(StoryImageLoadState.ERROR) },
        modifier = Modifier
            .fillMaxSize()
            .testTag("storyViewerImage"),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.28f)
            .align(Alignment.TopCenter)
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent),
                ),
            ),
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .fillMaxHeight(0.28f)
            .align(Alignment.BottomCenter)
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
                ),
            ),
    )
}

@Composable
internal fun StoryViewerTapZones(
    prevDescription: String,
    nextDescription: String,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    Row(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .testTag("storyViewerPrevZone")
                .semantics { contentDescription = prevDescription }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onPrevious,
                ),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .testTag("storyViewerNextZone")
                .semantics { contentDescription = nextDescription }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onNext,
                ),
        )
    }
}

@Composable
internal fun BoxScope.StoryViewerCenterContent(
    story: Story,
    imageLoadState: StoryImageLoadState,
    onRetryImage: () -> Unit,
) {
    if (story.hasImage) {
        when (imageLoadState) {
            StoryImageLoadState.LOADING -> {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            StoryImageLoadState.ERROR -> {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = MaodouDesign.Spacing.xl),
                ) {
                    Text(
                        text = stringResource(R.string.story_image_load_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    TextButton(onClick = onRetryImage) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(MaodouDesign.Story.swatchCheckIcon),
                        )
                        Spacer(modifier = Modifier.size(MaodouDesign.Spacing.xs))
                        Text(
                            text = stringResource(R.string.story_image_retry),
                            color = Color.White,
                        )
                    }
                }
            }
            StoryImageLoadState.READY -> {
                if (story.text.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(MaodouDesign.Radius.card),
                        color = Color.Black.copy(alpha = 0.45f),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = MaodouDesign.Spacing.xl),
                    ) {
                        Text(
                            text = story.text,
                            style = MaterialTheme.typography.headlineSmall,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(
                                horizontal = MaodouDesign.Spacing.md,
                                vertical = MaodouDesign.Spacing.sm,
                            ),
                        )
                    }
                }
            }
        }
    } else {
        Text(
            text = story.text,
            style = MaterialTheme.typography.headlineMedium,
            color = Color.White,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = MaodouDesign.Spacing.xl),
        )
    }
}
