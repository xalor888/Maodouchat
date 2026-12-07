package com.maodouchat.ui.screen.ai

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAgentService
import com.maodouchat.domain.messaging.AiTokenBudgetPolicy
import com.maodouchat.domain.messaging.AiUsageMeter
import com.maodouchat.ui.component.linearPressEffect
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentTopBar(running: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val sessionStartedMessage = stringResource(R.string.ai_session_started)
    val usage by AiUsageMeter.state.collectAsState()
    TopAppBar(
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.tertiary
                                )
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                    )
                }
                Spacer(Modifier.width(MaodouDesign.Spacing.compact))
                Column {
                    Text(
                        stringResource(R.string.agent_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = if (running) {
                            stringResource(R.string.ai_status_thinking)
                        } else if (usage.totalTokens > 0) {
                            buildString {
                                append(stringResource(R.string.ai_status_online))
                                append(" · ")
                                append(
                                    stringResource(
                                        R.string.agent_usage_tokens,
                                        AiTokenBudgetPolicy.compactTokens(usage.totalTokens)
                                    )
                                )
                                if (usage.omittedMessages > 0) {
                                    append(" · ")
                                    append(
                                        pluralStringResource(
                                            R.plurals.agent_usage_omitted,
                                            usage.omittedMessages,
                                            usage.omittedMessages
                                        )
                                    )
                                }
                            }
                        } else {
                            stringResource(R.string.ai_status_online)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (running) MaterialTheme.colorScheme.primary else LocalChatPalette.current.textSecondary,
                        maxLines = 1
                    )
                }
            }
        },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.common_back),
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        },
        actions = {
            IconButton(
                onClick = {
                    MaodouAgentService.newSession(context)
                    Toast.makeText(context, sessionStartedMessage, Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.linearPressEffect()
            ) {
                Icon(
                    Icons.Outlined.Refresh,
                    contentDescription = stringResource(R.string.agent_new_session),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)
        )
    )

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
}
