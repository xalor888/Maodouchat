package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.Chat
import com.maodouchat.domain.conversation.ArchiveSuggestion
import com.maodouchat.domain.conversation.chatNameForSuggestion
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouListCard
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 8.47：智能归档建议卡片（纯本地启发式，无 AI/服务端调用）。
 * 展示前 [suggestions] 条；每条可「归档」或「忽略」，整卡可一键关闭。
 */
@Composable
internal fun ArchiveSuggestionsCard(
    suggestions: List<ArchiveSuggestion>,
    chatsById: Map<String, Chat>,
    onArchive: (String) -> Unit,
    onDismissOne: (String) -> Unit,
    onDismissAll: () -> Unit,
) {
    MaodouListCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.xs)
            .padding(bottom = MaodouDesign.Spacing.xs),
        showDividers = false,
    ) {
        Column(modifier = Modifier.padding(MaodouDesign.Spacing.md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.ai_enhance_archive_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismissAll, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.common_close), tint = LocalChatPalette.current.textSecondary, modifier = Modifier.size(MaodouDesign.Size.iconSmall))
                }
            }
            Text(
                stringResource(R.string.ai_enhance_archive_hint),
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textSecondary
            )
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
            suggestions.forEach { suggestion ->
                val chat = chatsById[suggestion.chatId]
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(vertical = MaodouDesign.Spacing.xs)) {
                    Text(
                        text = chatNameForSuggestion(chat) ?: suggestion.chatId,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                    Text(
                        text = suggestion.reason.take(40),
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalChatPalette.current.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    MaodouButton(
                        onClick = { onArchive(suggestion.chatId) },
                        style = MaodouButtonStyle.Text,
                        contentPadding = PaddingValues(horizontal = MaodouDesign.Spacing.sm),
                    ) {
                        Text(stringResource(R.string.chat_archive), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                    }
                    MaodouButton(
                        onClick = { onDismissOne(suggestion.chatId) },
                        style = MaodouButtonStyle.Text,
                        contentPadding = PaddingValues(horizontal = MaodouDesign.Spacing.xs),
                    ) {
                        Text(stringResource(R.string.common_later), color = LocalChatPalette.current.textSecondary, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
