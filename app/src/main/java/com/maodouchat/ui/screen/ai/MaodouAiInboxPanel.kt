package com.maodouchat.ui.screen.ai

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import com.maodouchat.R
import com.maodouchat.ai.agent.MaodouAiInbox
import com.maodouchat.ai.agent.MaodouInboxExtract
import com.maodouchat.ai.agent.MaodouUnreadDigest
import com.maodouchat.domain.messaging.InboxExtractItem
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * AI 收件箱外壳：一个入口、两个页签（未读摘要 / @我·问题·约定）。
 * 关闭时同时取消两个页签的在途生成。
 */
@Composable
internal fun AiInboxPanel(
    ui: MaodouAiInbox.UiState,
    digest: MaodouUnreadDigest.State,
    extract: MaodouInboxExtract.State,
    handled: Set<String>,
    onSelectTab: (MaodouAiInbox.Tab) -> Unit,
    onClose: () -> Unit,
    onRetryDigest: () -> Unit,
    onRetryExtract: () -> Unit,
    onToggleItem: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenAiTasks: (String) -> Unit = {},
    built: Set<String> = emptySet(),
    building: Set<String> = emptySet(),
    onBuildTask: (InboxExtractItem) -> Unit = {},
    buildErrors: Map<String, MaodouInboxExtract.BuildFailure> = emptyMap(),
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.ai_inbox_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onClose) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.ai_unread_digest_close),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        val selectedIndex = if (ui.tab == MaodouAiInbox.Tab.DIGEST) 0 else 1
        TabRow(
            selectedTabIndex = selectedIndex,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.primary,
        ) {
            Tab(
                selected = selectedIndex == 0,
                onClick = { onSelectTab(MaodouAiInbox.Tab.DIGEST) },
                text = {
                    Text(
                        stringResource(R.string.ai_inbox_tab_digest),
                        style = MaterialTheme.typography.labelLarge,
                    )
                },
                selectedContentColor = MaterialTheme.colorScheme.primary,
                unselectedContentColor = LocalChatPalette.current.textSecondary,
            )
            Tab(
                selected = selectedIndex == 1,
                onClick = { onSelectTab(MaodouAiInbox.Tab.EXTRACT) },
                text = {
                    Text(
                        stringResource(R.string.ai_inbox_tab_extract),
                        style = MaterialTheme.typography.labelLarge,
                    )
                },
                selectedContentColor = MaterialTheme.colorScheme.primary,
                unselectedContentColor = LocalChatPalette.current.textSecondary,
            )
        }

        Box(modifier = Modifier.weight(1f)) {
            when (ui.tab) {
                MaodouAiInbox.Tab.DIGEST -> UnreadDigestSection(
                    state = digest,
                    onRetry = onRetryDigest,
                    onCancel = onClose,
                    onOpenChat = onOpenChat,
                )
                MaodouAiInbox.Tab.EXTRACT -> InboxExtractSection(
                    state = extract,
                    handled = handled,
                    onRetry = onRetryExtract,
                    onCancel = onClose,
                    onToggle = onToggleItem,
                    onOpenChat = onOpenChat,
                    onOpenAiTasks = onOpenAiTasks,
                    built = built,
                    building = building,
                    onBuildTask = onBuildTask,
                    buildErrors = buildErrors,
                )
            }
        }
    }
}
