package com.maodouchat.ui.screen.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.conversation.StoryPrivacy
import com.maodouchat.domain.conversation.StoryRing
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun StoryViewerHeader(
    ring: StoryRing,
    storyIndex: Int,
    currentProgress: Float,
    metaLabel: String,
    isPaused: Boolean,
    isBusy: Boolean,
    isReporting: Boolean = false,
    showPrivacyMenu: Boolean,
    onTogglePause: () -> Unit,
    onAddStory: () -> Unit,
    onShowPrivacyMenuChange: (Boolean) -> Unit,
    onClearError: () -> Unit,
    onChangePrivacy: (StoryPrivacy) -> Unit,
    onManageCloseFriends: () -> Unit,
    onRequestDelete: () -> Unit,
    onRequestReport: () -> Unit = {},
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
    ) {
        StoryViewerProgressBar(
            storyCount = ring.stories.size,
            activeStoryIndex = storyIndex,
            currentProgress = currentProgress,
        )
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
                StoryViewerPrivacyMenuButton(
                    isBusy = isBusy,
                    expanded = showPrivacyMenu,
                    onExpandedChange = onShowPrivacyMenuChange,
                    onClearError = onClearError,
                    onChangePrivacy = onChangePrivacy,
                    onManageCloseFriends = onManageCloseFriends,
                )
                IconButton(
                    enabled = !isBusy,
                    onClick = onRequestDelete,
                    modifier = Modifier.size(MaodouDesign.Story.viewerButtonSize),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = stringResource(R.string.story_delete_cd),
                        tint = Color.White,
                    )
                }
            } else {
                IconButton(
                    enabled = !isBusy && !isReporting,
                    onClick = onRequestReport,
                    modifier = Modifier.size(MaodouDesign.Story.viewerButtonSize),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Flag,
                        contentDescription = stringResource(R.string.story_report_cd),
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
}

@Composable
private fun StoryViewerProgressBar(
    storyCount: Int,
    activeStoryIndex: Int,
    currentProgress: Float,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
    ) {
        repeat(storyCount) { segmentIndex ->
            val fillFraction = storyProgressFillFraction(
                segmentIndex = segmentIndex,
                activeStoryIndex = activeStoryIndex,
                currentProgress = currentProgress,
            )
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
}

@Composable
private fun StoryViewerPrivacyMenuButton(
    isBusy: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onClearError: () -> Unit,
    onChangePrivacy: (StoryPrivacy) -> Unit,
    onManageCloseFriends: () -> Unit,
) {
    Box {
        IconButton(
            enabled = !isBusy,
            onClick = { onExpandedChange(true) },
            modifier = Modifier.size(MaodouDesign.Story.viewerButtonSize),
        ) {
            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = stringResource(R.string.story_change_privacy_cd),
                tint = Color.White,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
        ) {
            StoryPrivacy.entries.forEach { privacy ->
                DropdownMenuItem(
                    text = { Text(storyPrivacyLabel(privacy)) },
                    onClick = {
                        onExpandedChange(false)
                        onClearError()
                        onChangePrivacy(privacy)
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.story_manage_close_friends)) },
                onClick = {
                    onExpandedChange(false)
                    onManageCloseFriends()
                },
            )
        }
    }
}
