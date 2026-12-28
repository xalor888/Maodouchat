package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun ChatDetailTopicComposer(
    input: String,
    sendHint: String,
    canSendInTopic: Boolean,
    hasSendWarning: Boolean,
    onInputChange: (String) -> Unit,
    onClearSendWarning: () -> Unit,
    onSend: (String) -> Unit,
) {
    val palette = LocalChatPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(MaodouDesign.Radius.pill))
                .background(palette.chatInputBackground)
                .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.compact),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (input.isBlank()) {
                Text(
                    text = sendHint,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.chatInputPlaceholder,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = input,
                onValueChange = { nextValue ->
                    onInputChange(nextValue)
                    if (hasSendWarning) {
                        onClearSendWarning()
                    }
                },
                enabled = canSendInTopic,
                singleLine = false,
                maxLines = 4,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = if (canSendInTopic) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        palette.textHint
                    },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = sendHint },
            )
        }
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
        IconButton(
            enabled = canSendInTopic && input.isNotBlank(),
            onClick = {
                val body = input.trim()
                if (body.isNotEmpty()) {
                    onSend(body)
                }
            },
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.Send,
                contentDescription = stringResource(R.string.chat_send),
                tint = if (canSendInTopic && input.isNotBlank()) {
                    MaterialTheme.colorScheme.primary
                } else {
                    palette.textHint
                },
                modifier = Modifier.size(MaodouDesign.Size.iconCompact),
            )
        }
    }
}
