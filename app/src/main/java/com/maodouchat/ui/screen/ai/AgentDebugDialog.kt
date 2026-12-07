package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import com.maodouchat.R
import com.maodouchat.ai.agent.AgentDebugPreferences
import com.maodouchat.domain.messaging.AgentTurnTrace
import com.maodouchat.network.TokenManager
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun AgentDebugDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AgentTurnTrace.ensureOwner(TokenManager.getInstance(context).getUserId().orEmpty())
    var debug by remember { mutableStateOf(AgentDebugPreferences.enabled(context)) }
    val trace by AgentTurnTrace.state.collectAsState()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.agent_debug_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = MaodouDesign.Size.minTouchTarget * 9)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.agent_debug_mode),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            stringResource(R.string.agent_debug_mode_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = debug,
                        onCheckedChange = {
                            debug = it
                            AgentDebugPreferences.setEnabled(context, it)
                        }
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = MaodouDesign.Spacing.sm))
                if (trace.rounds.isEmpty()) {
                    Text(
                        stringResource(R.string.agent_debug_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    trace.rounds.forEach { round ->
                        Text(
                            stringResource(
                                R.string.agent_debug_round,
                                round.index,
                                round.model
                            ) + " · " +
                                pluralStringResource(
                                    R.plurals.agent_debug_messages,
                                    round.messageCount,
                                    round.messageCount
                                ) + " · " +
                                pluralStringResource(
                                    R.plurals.agent_trace_tool_count,
                                    round.toolCount,
                                    round.toolCount
                                ) + " · " + formatTraceMillis(round.durationMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                        TraceBlock(stringResource(R.string.agent_debug_request), round.requestBody)
                        TraceBlock(stringResource(R.string.agent_debug_response), round.response)
                    }
                }
                Text(
                    stringResource(R.string.agent_debug_tools),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                if (trace.tools.isEmpty()) {
                    Text(
                        stringResource(R.string.agent_debug_no_tools),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    trace.tools.forEach { tool ->
                        Text(
                            "${tool.name} · ${formatTraceMillis(tool.durationMs)} · ${tool.resultChars} chars",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        TraceBlock(stringResource(R.string.agent_debug_args), tool.args)
                        TraceBlock(stringResource(R.string.agent_debug_result), tool.resultPreview)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.agent_debug_close)) }
        }
    )
}

@Composable
private fun TraceBlock(label: String, value: String) {
    if (value.isBlank()) return
    Spacer(Modifier.height(MaodouDesign.Spacing.tight))
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    SelectionContainer {
        Text(
            value,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
