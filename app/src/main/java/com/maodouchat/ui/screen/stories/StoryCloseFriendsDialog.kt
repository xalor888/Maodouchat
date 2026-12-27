package com.maodouchat.ui.screen.stories

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.core.model.UserDto
import com.maodouchat.domain.conversation.StoryValidationError
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun StoryCloseFriendsDialog(
    friends: List<UserDto>,
    selectedIds: Set<String>,
    isLoading: Boolean,
    isSaving: Boolean,
    error: StoryValidationError?,
    onSave: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var draftSelection by remember(selectedIds) { mutableStateOf(selectedIds) }

    LaunchedEffect(selectedIds) {
        draftSelection = selectedIds
    }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = { Text(stringResource(R.string.story_close_friends_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.story_close_friends_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                when {
                    isLoading -> {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = MaodouDesign.Spacing.lg),
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                    friends.isEmpty() -> {
                        Text(
                            text = stringResource(R.string.story_close_friends_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = MaodouDesign.Spacing.md),
                        )
                    }
                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = MaodouDesign.Size.chatActionMaxWidth),
                            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                        ) {
                            items(friends, key = { it.id }) { friend ->
                                val checked = friend.id in draftSelection
                                val toggle = {
                                    if (!isSaving) {
                                        draftSelection = if (checked) {
                                            draftSelection - friend.id
                                        } else {
                                            draftSelection + friend.id
                                        }
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(role = Role.Checkbox, onClick = toggle)
                                        .padding(vertical = MaodouDesign.Spacing.xs),
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = null,
                                    )
                                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                                    Avatar(
                                        name = friend.name,
                                        avatarUrl = friend.avatar,
                                        size = AvatarSize.SM,
                                    )
                                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                                    Text(
                                        text = friend.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                if (error != null) {
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                    Text(
                        text = storyErrorMessage(error),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isLoading && !isSaving,
                onClick = { onSave(draftSelection) },
            ) {
                Text(stringResource(R.string.story_close_friends_save))
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isSaving,
                onClick = onDismiss,
            ) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
