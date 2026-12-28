package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.ReportResponse
import com.maodouchat.domain.conversation.ModerationReportTargetKind
import com.maodouchat.domain.conversation.isModerationReportPending
import com.maodouchat.domain.conversation.moderationReportTargetKind
import com.maodouchat.domain.messaging.formatAiTaskDue
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouEmptyState
import com.maodouchat.ui.component.mochi.MaodouListCard
import com.maodouchat.ui.component.mochi.MaodouProgressRing
import com.maodouchat.ui.component.mochi.MaodouStatusChip
import com.maodouchat.ui.theme.GlassScaffold
import com.maodouchat.ui.theme.GlassTopBar
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.launch

/**
 * 「我的举报」页。
 */
@Composable
fun MyReportsScreen(onBack: () -> Unit = {}) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val reports = remember { mutableStateOf<List<ReportResponse>>(emptyList()) }
    val isLoading = remember { mutableStateOf(true) }
    val error = remember { mutableStateOf<String?>(null) }
    val loadFailedText = stringResource(R.string.my_reports_load_failed)

    suspend fun load() {
        isLoading.value = true
        error.value = null
        com.maodouchat.data.repository.ModerationNetworkRepository().myReports()
            .onSuccess { reports.value = it }
            .onFailure { error.value = loadFailedText }
        isLoading.value = false
    }
    LaunchedEffect(Unit) { load() }

    GlassScaffold(
        topBar = {
            GlassTopBar(
                title = stringResource(R.string.settings_my_reports),
                onBack = onBack,
                listState = listState,
                largeTitle = true,
            )
        },
    ) { innerPadding ->
        when {
            isLoading.value -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                MaodouProgressRing(size = MaodouDesign.Size.progressRing)
            }

            error.value != null && reports.value.isEmpty() -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                MaodouEmptyState(
                    title = stringResource(R.string.my_reports_load_failed),
                    icon = {
                        Icon(
                            Icons.Outlined.Flag,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(MaodouDesign.Size.iconLarge),
                        )
                    },
                    action = {
                        MaodouButton(
                            onClick = { scope.launch { load() } },
                            style = MaodouButtonStyle.Tonal,
                        ) {
                            Text(stringResource(R.string.chat_load_failed_retry))
                        }
                    },
                )
            }

            reports.value.isEmpty() -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                MaodouEmptyState(
                    title = stringResource(R.string.my_reports_empty),
                    icon = {
                        Icon(
                            Icons.Outlined.Flag,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(MaodouDesign.Size.iconLarge),
                        )
                    },
                )
            }

            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    top = innerPadding.calculateTopPadding() + MaodouDesign.Spacing.xs,
                    bottom = rememberSecondaryScreenBottomPadding(),
                ),
            ) {
                items(reports.value, key = { it.id }) { report ->
                    MaodouListCard(
                        modifier = Modifier.padding(
                            horizontal = MaodouDesign.Spacing.screenHorizontal,
                            vertical = MaodouDesign.Spacing.xs,
                        ),
                        showDividers = false,
                    ) {
                        MyReportCard(report)
                    }
                }
            }
        }
    }
}

@Composable
private fun MyReportCard(report: ReportResponse) {
    val targetLabel = when (moderationReportTargetKind(report.targetType)) {
        ModerationReportTargetKind.Message -> stringResource(R.string.my_reports_target_message)
        ModerationReportTargetKind.Post -> stringResource(R.string.my_reports_target_post)
        ModerationReportTargetKind.Story -> stringResource(R.string.my_reports_target_story)
        else -> stringResource(R.string.my_reports_target_user)
    }
    val pending = isModerationReportPending(report.status)
    val statusLabel = if (pending) {
        stringResource(R.string.report_status_pending)
    } else {
        stringResource(R.string.report_status_resolved)
    }
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val timeText = formatAiTaskDue(report.createdAt, locale)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "$targetLabel · ${report.reason}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            MaodouStatusChip(
                text = statusLabel,
                containerColor = if (pending) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = if (pending) MaterialTheme.colorScheme.onPrimaryContainer else LocalChatPalette.current.textSecondary,
            )
        }
        Text(
            text = timeText,
            style = MaterialTheme.typography.labelSmall,
            color = LocalChatPalette.current.textSecondary,
        )
        report.description?.takeIf { it.isNotBlank() }?.let { desc ->
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        report.resolutionNote?.takeIf { it.isNotBlank() }?.let { note ->
            Text(
                text = stringResource(R.string.my_reports_resolution, note),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textHint,
            )
        }
    }
}
