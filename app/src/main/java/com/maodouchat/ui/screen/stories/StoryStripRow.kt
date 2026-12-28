package com.maodouchat.ui.screen.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import com.maodouchat.R
import com.maodouchat.domain.conversation.StoryRing
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun StoryStripRow(
    myName: String,
    myAvatar: String?,
    ownRing: StoryRing?,
    otherRings: List<StoryRing>,
    onOpenOwn: () -> Unit,
    onAddStory: () -> Unit,
    onOpenRing: (StoryRing) -> Unit,
    modifier: Modifier = Modifier,
) {
    val addDescription = stringResource(R.string.story_add_cd)
    val openMineDescription = stringResource(R.string.story_open_mine_cd)
    val myLabel = stringResource(R.string.story_my_story)

    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            horizontal = MaodouDesign.Spacing.md,
            vertical = MaodouDesign.Spacing.tight,
        ),
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
    ) {
        item(key = "story_mine") {
            StoryRingItem(
                label = myLabel,
                avatarName = myName,
                avatarUrl = myAvatar,
                hasStories = ownRing != null,
                hasUnseen = ownRing?.hasUnseen == true,
                showAddBadge = true,
                openContentDescription = if (ownRing != null) openMineDescription else addDescription,
                addContentDescription = addDescription,
                onClick = onOpenOwn,
                onAddClick = onAddStory,
            )
        }
        itemsIndexed(otherRings, key = { _, ring -> ring.authorId }) { _, ring ->
            val openLabel = stringResource(R.string.story_open_cd, ring.authorName)
            val unseenLabel = stringResource(R.string.story_unseen_cd)
            val fullDescription = if (ring.hasUnseen) "$openLabel, $unseenLabel" else openLabel
            StoryRingItem(
                label = ring.authorName,
                avatarName = ring.authorName,
                avatarUrl = ring.authorAvatar,
                hasStories = true,
                hasUnseen = ring.hasUnseen,
                showAddBadge = false,
                openContentDescription = fullDescription,
                addContentDescription = addDescription,
                onClick = { onOpenRing(ring) },
                onAddClick = {},
            )
        }
    }
}

@Composable
private fun StoryRingItem(
    label: String,
    avatarName: String,
    avatarUrl: String?,
    hasStories: Boolean,
    hasUnseen: Boolean,
    showAddBadge: Boolean,
    openContentDescription: String,
    addContentDescription: String,
    onClick: () -> Unit,
    onAddClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    val ringBrush: Brush = when {
        !hasStories -> SolidColor(colorScheme.outlineVariant.copy(alpha = 0.55f))
        hasUnseen -> Brush.linearGradient(
            colors = listOf(colorScheme.primary, colorScheme.tertiary),
        )
        else -> SolidColor(colorScheme.outlineVariant)
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(MaodouDesign.Story.itemWidth)
            .semantics(mergeDescendants = false) {
                contentDescription = openContentDescription
            }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = MaodouDesign.Spacing.xxs),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(MaodouDesign.Story.ringSize),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(MaodouDesign.Story.ringSize)
                    .clip(CircleShape)
                    .border(
                        width = MaodouDesign.Story.ringStroke,
                        brush = ringBrush,
                        shape = CircleShape,
                    )
                    .padding(MaodouDesign.Story.ringGap),
            ) {
                Avatar(
                    name = avatarName,
                    avatarUrl = avatarUrl,
                    size = AvatarSize.MD,
                )
            }
            if (showAddBadge) {
                val baseViewConfig = LocalViewConfiguration.current
                val badgeViewConfig = remember(baseViewConfig) {
                    object : ViewConfiguration by baseViewConfig {
                        override val minimumTouchTargetSize: DpSize = DpSize.Zero
                    }
                }
                CompositionLocalProvider(LocalViewConfiguration provides badgeViewConfig) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(MaodouDesign.Story.addBadgeSize)
                            .clip(CircleShape)
                            .background(colorScheme.primary)
                            .border(
                                width = MaodouDesign.Stroke.bubbleBorder,
                                color = colorScheme.surface,
                                shape = CircleShape,
                            )
                            .then(
                                if (hasStories) {
                                    Modifier
                                        .semantics { contentDescription = addContentDescription }
                                        .clickable(role = Role.Button, onClick = onAddClick)
                                } else {
                                    Modifier.clearAndSetSemantics {}
                                },
                            ),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = null,
                            tint = colorScheme.onPrimary,
                            modifier = Modifier.size(MaodouDesign.Story.addBadgeIcon),
                        )
                    }
                }
            }
        }
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (hasUnseen) colorScheme.onSurface else colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
