package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.domain.conversation.ChatTopic
import com.maodouchat.domain.conversation.ChatTopicPolicy
import com.maodouchat.domain.conversation.ChatTopicValidationError
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.flow.drop

@Composable
internal fun ChatTopicPickerDialog(
    topics: List<ChatTopic>,
    currentTopicId: String?,
    hasDirectAssignment: Boolean,
    onAssign: (String?) -> Unit,
    onCreateNew: () -> Unit,
    onDismiss: () -> Unit,
    canCreateNew: Boolean = true,
    canRemoveCurrent: Boolean = true,
    isTopicSelectable: (ChatTopic) -> Boolean = { true },
    isBusy: Boolean = false,
    error: ChatTopicValidationError? = null,
) {
    val palette = LocalChatPalette.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(R.string.chat_topic_picker_title))
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = MaodouDesign.Group.mediaMaxHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
            ) {
                if (error != null) {
                    Text(
                        text = chatTopicErrorMessage(error),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (topics.isEmpty()) {
                    Text(
                        text = stringResource(R.string.chat_topics_empty_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textSecondary,
                    )
                } else {
                    topics.forEach { topic ->
                        val isSelected = topic.id == currentTopicId
                        val selectable = !isBusy && isTopicSelectable(topic)
                        TopicPickerRow(
                            topic = topic,
                            isSelected = isSelected,
                            selectable = selectable,
                            onClick = { onAssign(topic.id) },
                        )
                    }
                }
                if (hasDirectAssignment && canRemoveCurrent) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = MaodouDesign.Spacing.xs),
                        color = palette.divider,
                    )
                    TextButton(
                        onClick = { onAssign(null) },
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.chat_topic_remove_from_topic),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (canCreateNew) {
                TextButton(onClick = onCreateNew, enabled = !isBusy) {
                    Text(stringResource(R.string.chat_topic_create))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@Composable
private fun TopicPickerRow(
    topic: ChatTopic,
    isSelected: Boolean,
    selectable: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalChatPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = MaodouDesign.Size.minTouchTarget)
            .clip(RoundedCornerShape(MaodouDesign.Radius.control))
            .background(
                if (isSelected) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.surface
                },
            )
            .clickable(enabled = selectable, onClick = onClick)
            .padding(
                horizontal = MaodouDesign.Spacing.md,
                vertical = MaodouDesign.Spacing.sm,
            ),
    ) {
        Text(
            text = topic.iconEmoji,
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
        Text(
            text = topic.title,
            style = MaterialTheme.typography.bodyLarge,
            color = if (selectable || isSelected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                palette.textHint
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (topic.isClosed) {
            Icon(
                imageVector = Icons.Outlined.Lock,
                contentDescription = stringResource(R.string.chat_topic_closed_badge),
                tint = palette.textHint,
                modifier = Modifier.size(MaodouDesign.Size.iconSmall),
            )
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
        }
        if (isSelected) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(MaodouDesign.Size.iconCompact),
            )
        }
    }
}

@Composable
internal fun ChatTopicEditorDialog(
    initialTopic: ChatTopic?,
    error: ChatTopicValidationError?,
    onClearError: () -> Unit,
    onSave: (title: String, iconEmoji: String) -> Unit,
    onDismiss: () -> Unit,
    isSaving: Boolean = false,
) {
    val titleState = key(initialTopic?.id) {
        rememberTextFieldState(initialText = initialTopic?.title.orEmpty())
    }
    val titleDraft = titleState.text.toString()
    LaunchedEffect(titleState, error) {
        if (error != null) {
            snapshotFlow { titleState.text.toString() }
                .drop(1)
                .collect { onClearError() }
        }
    }
    var selectedIcon by remember(initialTopic?.id) {
        mutableStateOf(initialTopic?.iconEmoji ?: ChatTopicPolicy.DEFAULT_ICON_EMOJI)
    }
    val errorMessage = error?.let { chatTopicErrorMessage(it) }
    val titleLabel = stringResource(R.string.chat_topic_title_label)
    val titleHint = stringResource(R.string.chat_topic_title_hint)
    val palette = LocalChatPalette.current
    MaodouDialog(
        onDismissRequest = onDismiss,
        title = stringResource(
            if (initialTopic == null) R.string.chat_topic_create else R.string.chat_topic_edit,
        ),
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                ) {
                    Text(
                        text = titleLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = MaodouDesign.Size.minTouchTarget)
                            .clip(RoundedCornerShape(MaodouDesign.Radius.control))
                            .background(palette.chatInputBackground)
                            .border(
                                width = MaodouDesign.Stroke.thin,
                                color = if (errorMessage != null) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant
                                },
                                shape = RoundedCornerShape(MaodouDesign.Radius.control),
                            )
                            .padding(
                                horizontal = MaodouDesign.Spacing.md,
                                vertical = MaodouDesign.Spacing.compact,
                            ),
                    ) {
                        if (titleDraft.isEmpty()) {
                            Text(
                                text = titleHint,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.chatInputPlaceholder,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            state = titleState,
                            lineLimits = TextFieldLineLimits.SingleLine,
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { contentDescription = titleLabel },
                        )
                    }
                    Text(
                        text = errorMessage ?: "${titleDraft.trim().length}/${ChatTopicPolicy.MAX_TITLE_LENGTH}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (errorMessage != null) {
                            MaterialTheme.colorScheme.error
                        } else {
                            palette.textSecondary
                        },
                    )
                }
                Text(
                    text = stringResource(R.string.chat_topic_icon_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TopicIconChoiceGrid(
                    selectedIcon = selectedIcon,
                    onSelect = { selectedIcon = it },
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(titleDraft, selectedIcon) }, enabled = !isSaving) {
                Text(stringResource(R.string.common_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TopicIconChoiceGrid(
    selectedIcon: String,
    onSelect: (String) -> Unit,
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
    ) {
        ChatTopicPolicy.ICON_CHOICES.forEach { emoji ->
            val isSelected = selectedIcon == emoji
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(MaodouDesign.Size.controlTile)
                    .clip(CircleShape)
                    .background(
                        if (isSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                    )
                    .border(
                        width = if (isSelected) MaodouDesign.Stroke.emphasis else MaodouDesign.Stroke.hairline,
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.outlineVariant
                        },
                        shape = CircleShape,
                    )
                    .clickable { onSelect(emoji) },
            ) {
                Text(
                    text = emoji,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}
