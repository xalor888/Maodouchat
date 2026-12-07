package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.ai.agent.AgentDebugPreferences
import com.maodouchat.domain.messaging.AgentTurnTrace
import com.maodouchat.network.TokenManager
import com.maodouchat.ui.theme.MaodouDesign
import java.util.Locale

/** AI 页底部的本轮工具/耗时条：默认只展示工具与耗时，调试模式下可展开完整轨迹。 */
@Composable
internal fun AgentTurnTraceStrip(onOpenDetails: () -> Unit) {
    val context = LocalContext.current
    // 轨迹是进程内单例：换账号后先清空上一个账号残留的请求体/工具结果。
    AgentTurnTrace.ensureOwner(TokenManager.getInstance(context).getUserId().orEmpty())
    val trace by AgentTurnTrace.state.collectAsState()
    val debug = AgentDebugPreferences.enabled(context)
    if (trace.rounds.isEmpty() && trace.tools.isEmpty()) return

    val elapsed = formatTraceMillis(trace.elapsedMs(System.currentTimeMillis()))
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.tight)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = buildString {
                        append(stringResource(R.string.agent_trace_turn))
                        append(' ')
                        append(elapsed)
                        if (trace.tools.isNotEmpty()) {
                            append(" · ")
                            append(
                                pluralStringResource(
                                    R.plurals.agent_trace_tool_count,
                                    trace.tools.size,
                                    trace.tools.size
                                )
                            )
                        }
                        if (debug) {
                            append(" · ")
                            append(
                                pluralStringResource(
                                    R.plurals.agent_trace_request_count,
                                    trace.rounds.size,
                                    trace.rounds.size
                                )
                            )
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.weight(1f))
                if (debug) {
                    TextButton(onClick = onOpenDetails) {
                        Text(
                            stringResource(R.string.agent_trace_details),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
            trace.tools.takeLast(MAX_VISIBLE_TOOLS).forEach { tool ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = tool.name,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = formatTraceMillis(tool.durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

internal fun formatTraceMillis(ms: Long): String =
    if (ms < 1_000) "${ms}ms" else String.format(Locale.ROOT, "%.1fs", ms / 1_000.0)

private const val MAX_VISIBLE_TOOLS = 6
