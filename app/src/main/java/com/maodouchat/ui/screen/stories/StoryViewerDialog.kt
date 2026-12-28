package com.maodouchat.ui.screen.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.maodouchat.R
import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryRing
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.OwnerScopedImageKeys
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.delay

private const val STORY_TICK_MS = 50L
private const val STORY_VIEWER_IMAGE_MAX_WIDTH = 1_440
private const val STORY_VIEWER_IMAGE_MAX_HEIGHT = 2_560

private enum class StoryImageLoadState {
    LOADING,
    READY,
    ERROR,
}

@Composable
internal fun StoryViewerDialog(
    ring: StoryRing,
    story: Story,
    storyIndex: Int,
    isPaused: Boolean,
    error: StoryValidationError? = null,
    isBusy: Boolean = false,
    isViewersOpen: Boolean = false,
    onClearError: () -> Unit = {},
    onTogglePause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onMarkViewed: (String) -> Unit,
    onAddStory: () -> Unit,
    onManageCloseFriends: () -> Unit = {},
    onOpenViewers: () -> Unit = {},
    onReact: (String?) -> Unit = {},
    onChangePrivacy: (StoryPrivacy) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    nowMsProvider: () -> Long = System::currentTimeMillis,
    enableAutoAdvance: Boolean = true,
) {
    val context = LocalContext.current
    var elapsedMs by remember(story.id) { mutableLongStateOf(0L) }
    var showPrivacyMenu by remember(story.id) { mutableStateOf(false) }
    var showDeleteConfirm by remember(story.id) { mutableStateOf(false) }
    var imageRetryTick by remember(story.id, story.imageUrl) { mutableIntStateOf(0) }
    var imageLoadState by remember(story.id, story.imageUrl, imageRetryTick) {
        mutableStateOf(if (story.hasImage) StoryImageLoadState.LOADING else StoryImageLoadState.READY)
    }
    val currentTimeMs = remember(story.id) { nowMsProvider() }
    val isImageLoading = story.hasImage && imageLoadState == StoryImageLoadState.LOADING

    LaunchedEffect(story.id) {
        onMarkViewed(story.id)
    }

    LaunchedEffect(story.id, isPaused, showPrivacyMenu, showDeleteConfirm, isViewersOpen, isImageLoading, enableAutoAdvance) {
        if (!enableAutoAdvance || isPaused || showPrivacyMenu || showDeleteConfirm || isViewersOpen || isImageLoading) return@LaunchedEffect
        while (elapsedMs < StoryPolicy.AUTO_ADVANCE_DURATION_MS) {
            delay(STORY_TICK_MS)
            elapsedMs += STORY_TICK_MS
        }
        onNext()
    }

    val currentProgress = StoryPolicy.progressFraction(elapsedMs)
    val backgroundBrush = remember(story.backgroundPresetId) {
        storyBackgroundBrush(story.backgroundPresetId)
    }
    val remainingHours = StoryPolicy.remainingHoursCeil(story, currentTimeMs)
    val remainingMinutes = StoryPolicy.remainingMinutesCeil(story, currentTimeMs)
    val expiryLabel = when {
        StoryPolicy.isExpired(story, currentTimeMs) -> stringResource(R.string.story_expired)
        remainingMinutes >= 60 -> pluralStringResource(
            R.plurals.story_expires_in_hours,
            remainingHours,
            remainingHours,
        )
        else -> pluralStringResource(
            R.plurals.story_expires_in_minutes,
            remainingMinutes,
            remainingMinutes,
        )
    }
    val ownViewCount = story.viewCount
    val viewCountLabel = if (ring.isMine && ownViewCount != null) {
        pluralStringResource(R.plurals.story_view_count, ownViewCount, ownViewCount)
    } else {
        null
    }
    val metaLabel = buildString {
        append(expiryLabel)
        append(" · ")
        append(storyPrivacyLabel(story.privacy))
        if (viewCountLabel != null) {
            append(" · ")
            append(viewCountLabel)
        }
    }
    val prevDescription = stringResource(R.string.story_prev_cd)
    val nextDescription = stringResource(R.string.story_next_cd)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(if (story.hasImage) Color.Black else Color.Transparent)
                .then(if (story.hasImage) Modifier else Modifier.background(backgroundBrush))
                .safeDrawingPadding(),
        ) {
            if (story.hasImage) {
                val imageRequest = remember(context, story.imageUrl, imageRetryTick) {
                    OwnerScopedImageKeys.request(
                        context = context,
                        data = story.imageUrl,
                        crossfade = true,
                        sizeWidth = STORY_VIEWER_IMAGE_MAX_WIDTH,
                        sizeHeight = STORY_VIEWER_IMAGE_MAX_HEIGHT,
                    )
                }
                AsyncImage(
                    model = imageRequest,
                    contentDescription = stringResource(R.string.story_image_preview_cd),
                    contentScale = ContentScale.Fit,
                    onLoading = { imageLoadState = StoryImageLoadState.LOADING },
                    onSuccess = { imageLoadState = StoryImageLoadState.READY },
                    onError = { imageLoadState = StoryImageLoadState.ERROR },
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

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                ) {
                    ring.stories.forEachIndexed { segmentIndex, _ ->
                        val fillFraction = when {
                            segmentIndex < storyIndex -> 1f
                            segmentIndex == storyIndex -> currentProgress
                            else -> 0f
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(MaodouDesign.Story.progressHeight)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.35f)),
                        ) {
                            if (fillFraction > 0f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(fillFraction)
                                        .fillMaxHeight()
                                        .clip(CircleShape)
                                        .background(Color.White),
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Avatar(
                        name = ring.authorName,
                        avatarUrl = ring.authorAvatar,
                        size = AvatarSize.SM,
                    )
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = ring.authorName,
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = metaLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = onTogglePause,
                        modifier = Modifier.size(MaodouDesign.Story.viewerButtonSize),
                    ) {
                        Icon(
                            imageVector = if (isPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
                            contentDescription = stringResource(
                                if (isPaused) R.string.story_resume_cd else R.string.story_pause_cd,
                            ),
                            tint = Color.White,
                        )
                    }
                    if (ring.isMine) {
                        IconButton(
                            onClick = onAddStory,
                            modifier = Modifier.size(MaodouDesign.Story.viewerButtonSize),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = stringResource(R.string.story_add_cd),
                                tint = Color.White,
                            )
                        }
                        Box {
                            IconButton(
                                enabled = !isBusy,
                                onClick = { showPrivacyMenu = true },
                                modifier = Modifier.size(MaodouDesign.Story.viewerButtonSize),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Lock,
                                    contentDescription = stringResource(R.string.story_change_privacy_cd),
                                    tint = Color.White,
                                )
                            }
                            DropdownMenu(
                                expanded = showPrivacyMenu,
                                onDismissRequest = { showPrivacyMenu = false },
                            ) {
                                StoryPrivacy.entries.forEach { privacy ->
                                    DropdownMenuItem(
                                        text = { Text(storyPrivacyLabel(privacy)) },
                                        onClick = {
                                            showPrivacyMenu = false
                                            onClearError()
                                            onChangePrivacy(privacy)
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.story_manage_close_friends)) },
                                    onClick = {
                                        showPrivacyMenu = false
                                        onManageCloseFriends()
                                    },
                                )
                            }
                        }
                        IconButton(
                            enabled = !isBusy,
                            onClick = { showDeleteConfirm = true },
                            modifier = Modifier.size(MaodouDesign.Story.viewerButtonSize),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = stringResource(R.string.story_delete_cd),
                                tint = Color.White,
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(MaodouDesign.Story.viewerButtonSize),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.common_close),
                            tint = Color.White,
                            modifier = Modifier.size(MaodouDesign.Story.viewerCloseIcon),
                        )
                    }
                }
            }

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
                            TextButton(
                                onClick = { imageRetryTick += 1 },
                            ) {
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

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.lg),
            ) {
                if (story.caption.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(MaodouDesign.Radius.card),
                        color = Color.Black.copy(alpha = 0.35f),
                    ) {
                        Text(
                            text = story.caption,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(
                                horizontal = MaodouDesign.Spacing.md,
                                vertical = MaodouDesign.Spacing.sm,
                            ),
                        )
                    }
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                }
                if (error != null) {
                    Surface(
                        shape = RoundedCornerShape(MaodouDesign.Radius.card),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.92f),
                    ) {
                        Text(
                            text = storyErrorMessage(error),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(
                                horizontal = MaodouDesign.Spacing.md,
                                vertical = MaodouDesign.Spacing.xs,
                            ),
                        )
                    }
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                }
                if (ring.isMine) {
                    val displayViewCount = (story.viewCount ?: 0).coerceAtLeast(0)
                    val displayReactionCount = (story.reactionCount ?: 0).coerceAtLeast(0)
                    val pillLabel = buildString {
                        append(
                            pluralStringResource(
                                R.plurals.story_view_count,
                                displayViewCount,
                                displayViewCount,
                            ),
                        )
                        if (displayReactionCount > 0) {
                            append(" · ")
                            append(
                                pluralStringResource(
                                    R.plurals.story_viewers_summary_reactions,
                                    displayReactionCount,
                                    displayReactionCount,
                                ),
                            )
                        }
                    }
                    val openViewersCd = stringResource(R.string.story_viewers_open_cd)
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.45f),
                        modifier = Modifier
                            .testTag("storyViewerListButton")
                            .semantics { contentDescription = openViewersCd }
                            .clickable(
                                enabled = !isBusy,
                                role = Role.Button,
                                onClick = onOpenViewers,
                            ),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(
                                horizontal = MaodouDesign.Spacing.md,
                                vertical = MaodouDesign.Spacing.sm,
                            ),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Visibility,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(MaodouDesign.Story.swatchCheckIcon),
                            )
                            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                            Text(
                                text = pillLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = Color.White,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                } else {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.45f),
                        modifier = Modifier.testTag("storyReactionBar"),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(
                                    horizontal = MaodouDesign.Spacing.sm,
                                    vertical = MaodouDesign.Spacing.xs,
                                ),
                        ) {
                            StoryPolicy.QUICK_REACTIONS.forEach { emoji ->
                                val isSelected = story.myReaction == emoji
                                val actionCd = stringResource(
                                    if (isSelected) R.string.story_unreact_cd else R.string.story_react_cd,
                                    emoji,
                                )
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(MaodouDesign.Story.viewerButtonSize)
                                        .clip(CircleShape)
                                        .background(
                                            if (isSelected) Color.White.copy(alpha = 0.30f) else Color.Transparent,
                                        )
                                        .border(
                                            width = MaodouDesign.Stroke.bubbleBorder,
                                            color = if (isSelected) Color.White.copy(alpha = 0.85f) else Color.Transparent,
                                            shape = CircleShape,
                                        )
                                        .semantics {
                                            contentDescription = actionCd
                                            selected = isSelected
                                        }
                                        .clickable(
                                            enabled = !isBusy,
                                            role = Role.Button,
                                            onClick = {
                                                onClearError()
                                                onReact(if (isSelected) null else emoji)
                                            },
                                        ),
                                ) {
                                    Text(
                                        text = emoji,
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                }
                Text(
                    text = stringResource(R.string.story_synced_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.75f),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.story_delete_confirm_title)) },
            text = { Text(stringResource(R.string.story_delete_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
                    },
                ) {
                    Text(stringResource(R.string.story_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}
