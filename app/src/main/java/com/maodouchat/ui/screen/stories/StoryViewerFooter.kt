package com.maodouchat.ui.screen.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import com.maodouchat.R
import com.maodouchat.domain.conversation.Story
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun StoryViewerFooter(
    story: Story,
    isMine: Boolean,
    isBusy: Boolean,
    error: StoryValidationError?,
    reportSubmitted: Boolean = false,
    onOpenViewers: () -> Unit,
    onClearError: () -> Unit,
    onReact: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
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
        } else if (reportSubmitted) {
            Surface(
                shape = RoundedCornerShape(MaodouDesign.Radius.card),
                color = Color.Black.copy(alpha = 0.55f),
                modifier = Modifier.testTag("storyViewerReportSubmitted"),
            ) {
                Text(
                    text = stringResource(R.string.story_report_submitted),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(
                        horizontal = MaodouDesign.Spacing.md,
                        vertical = MaodouDesign.Spacing.xs,
                    ),
                )
            }
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
        }
        if (isMine) {
            StoryViewerListButton(
                viewCount = story.viewCount,
                reactionCount = story.reactionCount,
                isBusy = isBusy,
                onOpenViewers = onOpenViewers,
            )
        } else {
            StoryViewerReactionBar(
                myReaction = story.myReaction,
                isBusy = isBusy,
                onClearError = onClearError,
                onReact = onReact,
            )
        }
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
        Text(
            text = stringResource(R.string.story_synced_hint),
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.75f),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun StoryViewerListButton(
    viewCount: Int?,
    reactionCount: Int?,
    isBusy: Boolean,
    onOpenViewers: () -> Unit,
) {
    val displayViewCount = (viewCount ?: 0).coerceAtLeast(0)
    val displayReactionCount = (reactionCount ?: 0).coerceAtLeast(0)
    val viewCountLabel = pluralStringResource(
        R.plurals.story_view_count,
        displayViewCount,
        displayViewCount,
    )
    val reactionCountLabel = if (displayReactionCount > 0) {
        pluralStringResource(
            R.plurals.story_viewers_summary_reactions,
            displayReactionCount,
            displayReactionCount,
        )
    } else {
        null
    }
    val pillLabel = formatStoryViewersPillLabel(viewCountLabel, reactionCountLabel)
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
}

@Composable
private fun StoryViewerReactionBar(
    myReaction: String?,
    isBusy: Boolean,
    onClearError: () -> Unit,
    onReact: (String?) -> Unit,
) {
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
                val isSelected = myReaction == emoji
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
}

@Composable
internal fun StoryDeleteConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.story_delete_confirm_title)) },
        text = { Text(stringResource(R.string.story_delete_confirm_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(R.string.story_delete))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
