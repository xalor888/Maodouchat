package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ui.component.linearPressEffect
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun AgentInputBar(
    running: Boolean,
    hasPending: Boolean,
    onSend: (String) -> Unit,
    onStop: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    var showDebug by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = MaodouDesign.Elevation.card
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            AgentTurnTraceStrip(onOpenDetails = { showDebug = true })
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it.take(4_000) },
                placeholder = {
                    Text(
                        stringResource(R.string.agent_input_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalChatPalette.current.textHint
                    )
                },
                shape = RoundedCornerShape(MaodouDesign.Radius.sheet),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = MaterialTheme.colorScheme.primary
                ),
                textStyle = MaterialTheme.typography.bodyMedium,
                enabled = !running && !hasPending,
                modifier = Modifier.weight(1f),
                maxLines = 4
            )

            Spacer(Modifier.width(MaodouDesign.Spacing.sm))

            IconButton(onClick = { showDebug = true }) {
                Icon(
                    Icons.Outlined.Info,
                    contentDescription = stringResource(R.string.agent_debug_title),
                    tint = LocalChatPalette.current.textSecondary
                )
            }

            val canSend = draft.isNotBlank() && !running && !hasPending
            Box(
                modifier = Modifier
                    // 48dp：此前 44dp 低于最小触控目标，无障碍审计会判过小。
                    .size(MaodouDesign.Size.minTouchTarget)
                    .clip(CircleShape)
                    .linearPressEffect()
                    .background(
                        if (running) MaterialTheme.colorScheme.error
                        else if (canSend) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                    )
                    .clickable(enabled = running || canSend) {
                        if (running) {
                            onStop()
                        } else {
                            val text = draft
                            draft = ""
                            onSend(text)
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (running) Icons.Filled.Stop else Icons.AutoMirrored.Filled.Send,
                    contentDescription = stringResource(if (running) R.string.agent_stop else R.string.agent_send),
                    tint = when {
                        running -> MaterialTheme.colorScheme.onError
                        canSend -> MaterialTheme.colorScheme.onPrimary
                        else -> MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.6f)
                    },
                    modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                )
            }
            }
        }
    }
    if (showDebug) {
        AgentDebugDialog(onDismiss = { showDebug = false })
    }
}
