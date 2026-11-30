package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.conversation.GlobalSearchHit
import com.maodouchat.domain.conversation.GlobalSearchHitIconKind
import com.maodouchat.domain.conversation.globalSearchHitIconKind
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouEmptyState
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import java.text.DateFormat
import java.util.Date

@Composable
internal fun GlobalSearchResultRow(hit: GlobalSearchHit, query: String, onClick: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val time = remember(locale, hit.timestamp) { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale).format(Date(hit.timestamp)) }
    Row(
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).clickable(onClick = onClick).padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            when (globalSearchHitIconKind(hit.messageType, hit.semanticScore)) {
                GlobalSearchHitIconKind.IMAGE -> Icons.Outlined.Image
                GlobalSearchHitIconKind.VIDEO -> Icons.Outlined.Videocam
                GlobalSearchHitIconKind.FILE -> Icons.Outlined.Description
                GlobalSearchHitIconKind.VOICE -> Icons.Outlined.Mic
                GlobalSearchHitIconKind.LOCATION -> Icons.Outlined.LocationOn
                GlobalSearchHitIconKind.AI_SEMANTIC -> Icons.Outlined.AutoAwesome
                GlobalSearchHitIconKind.TEXT -> Icons.Outlined.Search
            },
            contentDescription = null,
            tint = if (hit.semanticScore != null) MaterialTheme.colorScheme.primary else LocalChatPalette.current.textHint,
            modifier = Modifier.size(MaodouDesign.Size.iconCompact)
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    hit.chatName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(time, style = MaterialTheme.typography.labelSmall, color = LocalChatPalette.current.textHint)
            }
            Text(hit.senderName, style = MaterialTheme.typography.labelMedium, color = LocalChatPalette.current.textSecondary)
            Text(
                highlightedText(hit.text, query),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalChatPalette.current.textSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun GlobalSearchEmpty(
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    // 统一空态组件（图标 + 标题 + 行动），不再用裸 Text 拼一个只有图标的空态。
    MaodouEmptyState(
        modifier = Modifier.fillMaxSize(),
        title = message,
        icon = {
            Icon(
                Icons.Outlined.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(MaodouDesign.Size.iconLarge),
            )
        },
        action = {
            if (actionLabel != null && onAction != null) {
                MaodouButton(
                    onClick = onAction,
                    style = MaodouButtonStyle.Tonal,
                ) {
                    Text(actionLabel)
                }
            }
        },
    )
}

@Composable
internal fun RecentSearchesSection(
    queries: List<String>,
    onPick: (String) -> Unit,
    onClearAll: () -> Unit
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.global_search_recent_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = LocalChatPalette.current.textSecondary,
                    modifier = Modifier.weight(1f)
                )
                MaodouButton(
                    onClick = onClearAll,
                    style = MaodouButtonStyle.Text,
                ) {
                    Text(stringResource(R.string.global_search_recent_clear), color = LocalChatPalette.current.textSecondary)
                }
            }
        }
        items(queries, key = { "recent:$it" }) { query ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(query) }
                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Outlined.Search,
                    contentDescription = null,
                    tint = LocalChatPalette.current.textHint,
                    modifier = Modifier.size(MaodouDesign.Size.iconDense)
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.compact))
                Text(
                    query,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
        }
    }
}
