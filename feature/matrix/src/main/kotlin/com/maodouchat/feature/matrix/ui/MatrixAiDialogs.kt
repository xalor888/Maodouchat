package com.maodouchat.feature.matrix.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.maodouchat.feature.matrix.R
import com.maodouchat.feature.matrix.domain.MatrixMessage
import com.maodouchat.feature.matrix.domain.MatrixMessageKind

@Composable
fun MatrixAiDialogHost(
    dialog: MatrixAiDialog,
    onDismiss: () -> Unit,
    onUseSuggestion: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(aiTitle(dialog.kind)) },
        text = {
            when (dialog) {
                is MatrixAiDialog.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(MatrixDesign.Spacing.md))
                    Text(stringResource(R.string.matrix_ai_loading))
                }
                is MatrixAiDialog.Text -> Column {
                    dialog.original?.takeIf { it.isNotBlank() }?.let { original ->
                        Text(
                            text = stringResource(R.string.matrix_ai_translation_original),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = MatrixDesign.Shapes.control,
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        ) {
                            SelectionContainer {
                                Text(
                                    text = original,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(MatrixDesign.Spacing.sm),
                                )
                            }
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = MatrixDesign.Spacing.md))
                    }
                    SelectionContainer {
                        Text(text = dialog.content, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                is MatrixAiDialog.Suggestions -> Column(
                    verticalArrangement = Arrangement.spacedBy(MatrixDesign.Spacing.sm),
                ) {
                    dialog.items.forEach { suggestion ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = MatrixDesign.Shapes.control,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onUseSuggestion(suggestion) },
                        ) {
                            Text(
                                text = suggestion,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(MatrixDesign.Spacing.md),
                            )
                        }
                    }
                }
                is MatrixAiDialog.Error -> Text(
                    text = dialog.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.matrix_ai_done))
            }
        },
    )
}

@Composable
fun MatrixMessageActionDialog(
    message: MatrixMessage,
    onDismiss: () -> Unit,
    onTranslate: (MatrixMessage, String) -> Unit,
    onSuggestReplies: (MatrixMessage) -> Unit,
) {
    val canTranslate = message.body.isNotBlank() &&
        message.kind in setOf(MatrixMessageKind.TEXT, MatrixMessageKind.NOTICE) &&
        !message.decryptionFailed
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.matrix_message_actions_title)) },
        text = {
            Column {
                if (canTranslate) {
                    ActionRow(
                        text = stringResource(R.string.matrix_ai_translate_zh),
                        onClick = {
                            onDismiss()
                            onTranslate(message, "中文")
                        },
                    )
                    ActionRow(
                        text = stringResource(R.string.matrix_ai_translate_en),
                        onClick = {
                            onDismiss()
                            onTranslate(message, "English")
                        },
                    )
                    HorizontalDivider()
                }
                ActionRow(
                    text = stringResource(R.string.matrix_ai_reply_suggestions),
                    onClick = {
                        onDismiss()
                        onSuggestReplies(message)
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.matrix_create_cancel))
            }
        },
    )
}

@Composable
private fun ActionRow(text: String, onClick: () -> Unit) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = MatrixDesign.Spacing.md),
    )
}

@Composable
private fun aiTitle(kind: MatrixAiKind): String = when (kind) {
    MatrixAiKind.SUMMARY -> stringResource(R.string.matrix_ai_summary_title)
    MatrixAiKind.TRANSLATE -> stringResource(R.string.matrix_ai_translate_title)
    MatrixAiKind.REPLY -> stringResource(R.string.matrix_ai_reply_title)
}
