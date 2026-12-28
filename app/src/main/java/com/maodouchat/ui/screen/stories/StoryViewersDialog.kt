package com.maodouchat.ui.screen.stories

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.conversation.StoryPolicy
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.domain.conversation.StoryViewersSnapshot
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.theme.MaodouDesign

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StoryViewersDialog(
    snapshot: StoryViewersSnapshot?,
    isLoading: Boolean,
    error: StoryValidationError?,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    nowMsProvider: () -> Long = System::currentTimeMillis,
) {
    val nowMs = nowMsProvider()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.story_viewers_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (snapshot != null) {
                    val viewSummary = pluralStringResource(
                        R.plurals.story_view_count,
                        snapshot.viewCount,
                        snapshot.viewCount,
                    )
                    val summaryText = if (snapshot.reactionCount > 0) {
                        val reactionSummary = pluralStringResource(
                            R.plurals.story_viewers_summary_reactions,
                            snapshot.reactionCount,
                            snapshot.reactionCount,
                        )
                        "$viewSummary · $reactionSummary"
                    } else {
                        viewSummary
                    }
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (snapshot.reactionCounts.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                        ) {
                            snapshot.reactionCounts.forEach { item ->
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                ) {
                                    Text(
                                        text = "${item.emoji} ${item.count}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(
                                            horizontal = MaodouDesign.Spacing.sm,
                                            vertical = MaodouDesign.Spacing.xxs,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                }
                when {
                    isLoading && snapshot == null -> {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = MaodouDesign.Spacing.lg),
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                    error != null && snapshot == null -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = MaodouDesign.Spacing.md),
                        ) {
                            Text(
                                text = storyErrorMessage(error),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                            TextButton(onClick = onRetry) {
                                Text(stringResource(R.string.story_viewers_retry))
                            }
                        }
                    }
                    snapshot == null || snapshot.viewers.isEmpty() -> {
                        Text(
                            text = stringResource(R.string.story_viewers_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = MaodouDesign.Spacing.md),
                        )
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = MaodouDesign.Size.chatActionMaxWidth)
                                .testTag("storyViewersList"),
                            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                        ) {
                            items(snapshot.viewers, key = { it.userId }) { viewer ->
                                val timeLabel = DateUtils.getRelativeTimeSpanString(
                                    viewer.reactedAtMs ?: viewer.viewedAtMs,
                                    nowMs,
                                    DateUtils.MINUTE_IN_MILLIS,
                                ).toString()
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = MaodouDesign.Spacing.xs),
                                ) {
                                    Avatar(
                                        name = viewer.name,
                                        avatarUrl = viewer.avatar,
                                        size = AvatarSize.SM,
                                    )
                                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = viewer.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = timeLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    val viewerReaction = viewer.reaction
                                    if (!viewerReaction.isNullOrBlank()) {
                                        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                                        Text(
                                            text = viewerReaction,
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                    }
                                }
                            }
                        }
                        if (snapshot.hasMore) {
                            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                            Text(
                                text = pluralStringResource(
                                    R.plurals.story_viewers_truncated_hint,
                                    StoryPolicy.MAX_VIEWERS_LIST_LIMIT,
                                    StoryPolicy.MAX_VIEWERS_LIST_LIMIT,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (error != null && snapshot != null) {
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                    ) {
                        Text(
                            text = storyErrorMessage(error),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onRetry) {
                            Text(stringResource(R.string.story_viewers_retry))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_close))
            }
        },
    )
}
