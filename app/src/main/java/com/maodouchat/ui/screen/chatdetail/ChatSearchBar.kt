package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.conversation.ChatSearchMode
import com.maodouchat.domain.conversation.ChatSearchModeKind
import com.maodouchat.domain.conversation.ChatSearchPlaceholderKind
import com.maodouchat.domain.conversation.ChatSearchScope
import com.maodouchat.domain.conversation.ChatSearchScopeKind
import com.maodouchat.domain.conversation.ChatSearchWindow
import com.maodouchat.domain.conversation.ChatSearchWindowKind
import com.maodouchat.domain.conversation.chatSearchModeKind
import com.maodouchat.domain.conversation.chatSearchPlaceholderKind
import com.maodouchat.domain.conversation.chatSearchScopeKind
import com.maodouchat.domain.conversation.chatSearchWindowKind
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.OnSurface
import com.maodouchat.ui.theme.Primary
import com.maodouchat.ui.theme.Secondary
import com.maodouchat.ui.theme.TextHint

@Composable
internal fun ChatSearchBar(
    query: String,
    mode: ChatSearchMode,
    scope: ChatSearchScope,
    window: ChatSearchWindow,
    resultIndex: Int,
    resultCount: Int,
    semanticCandidateCount: Int,
    isSemanticSearching: Boolean,
    semanticSearchQuery: String,
    semanticSearchResultCount: Int,
    semanticSearchError: String?,
    aiEnabled: Boolean = false,
    onQueryChange: (String) -> Unit,
    onModeChange: (ChatSearchMode) -> Unit,
    onScopeChange: (ChatSearchScope) -> Unit,
    onWindowChange: (ChatSearchWindow) -> Unit,
    onSemanticSearch: () -> Unit,
    onPreviousResult: () -> Unit,
    onNextResult: () -> Unit,
    onClose: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = {
                    Text(
                        stringResource(
                            when (chatSearchPlaceholderKind(mode, scope)) {
                                ChatSearchPlaceholderKind.SEMANTIC -> R.string.chat_semantic_search_placeholder
                                ChatSearchPlaceholderKind.STARRED -> R.string.chat_search_starred
                                ChatSearchPlaceholderKind.CONTENT -> R.string.chat_search_content
                            }
                        ),
                        color = LocalChatPalette.current.textHint
                    )
                },
                singleLine = true,
                modifier = Modifier.weight(1f),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = LocalChatPalette.current.chatInputBackground,
                    unfocusedContainerColor = LocalChatPalette.current.chatInputBackground,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = Primary,
                    focusedTextColor = OnSurface,
                    unfocusedTextColor = OnSurface
                )
            )
            if (aiEnabled && mode == ChatSearchMode.SEMANTIC) {
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
                if (isSemanticSearching) {
                    Box(modifier = Modifier.size(MaodouDesign.Size.controlTile), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconDense), strokeWidth = MaodouDesign.Elevation.card, color = MaterialTheme.colorScheme.primary)
                    }
                } else {
                    val canSearch = query.isNotBlank() && semanticCandidateCount > 0
                    IconButton(enabled = canSearch, onClick = onSemanticSearch) {
                        Icon(
                            Icons.Outlined.AutoAwesome,
                            contentDescription = stringResource(R.string.chat_semantic_search_action),
                            tint = if (canSearch) Primary else TextHint
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.xs))
            Text(
                text = if (resultCount == 0) "0/0" else "${resultIndex + 1}/$resultCount",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(MaodouDesign.Size.controlTile)
            )
            IconButton(enabled = resultCount > 0, onClick = onPreviousResult) {
                Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = stringResource(R.string.chat_search_previous), tint = Secondary)
            }
            IconButton(enabled = resultCount > 0, onClick = onNextResult) {
                Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = stringResource(R.string.chat_search_next), tint = Secondary)
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.chat_search_close), tint = Secondary)
            }
        }
        if (aiEnabled) {
            SearchChoices(ChatSearchMode.entries, mode, ChatSearchMode::localizedLabel, onModeChange)
        }
        SearchChoices(ChatSearchScope.entries, scope, ChatSearchScope::localizedLabel, onScopeChange)
        SearchChoices(ChatSearchWindow.entries, window, ChatSearchWindow::localizedLabel, onWindowChange)
        if (aiEnabled && mode == ChatSearchMode.SEMANTIC) {
            Text(
                text = if (semanticCandidateCount > 0) {
                    stringResource(R.string.chat_semantic_search_candidates, semanticCandidateCount)
                } else {
                    stringResource(R.string.chat_semantic_search_candidates_empty)
                },
                style = MaterialTheme.typography.bodySmall,
                color = LocalChatPalette.current.textHint
            )
            semanticSearchError?.let { error ->
                Text(error, style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.unreadRed)
            }
            if (
                !isSemanticSearching &&
                semanticSearchQuery.isNotBlank() &&
                semanticSearchQuery == query.trim() &&
                semanticSearchResultCount == 0 &&
                semanticSearchError == null
            ) {
                Text(stringResource(R.string.chat_semantic_search_no_results), style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textHint)
            }
        }
        // 8.52 UX（8.49 修复生效）：关键词模式无匹配时明确提示（此前只有 "0/0" 计数器）——
        // 旧位置误放在 SEMANTIC 分支内，KEYWORD 条件恒为假，从未展示
        if (mode == ChatSearchMode.KEYWORD && query.trim().isNotBlank() && resultCount == 0) {
            Text(stringResource(R.string.chat_search_no_results), style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textHint)
        }
    }
}

@Composable
private fun <T> SearchChoices(
    entries: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)
    ) {
        entries.forEach { entry ->
            SearchChoiceChip(label = label(entry), selected = selected == entry, onClick = { onSelect(entry) })
        }
    }
}

@Composable
private fun SearchChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
            containerColor = LocalChatPalette.current.chatInputBackground,
            labelColor = MaterialTheme.colorScheme.onSurfaceVariant
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = MaterialTheme.colorScheme.outlineVariant,
            selectedBorderColor = MaterialTheme.colorScheme.outlineVariant
        )
    )
}

@Composable
private fun ChatSearchMode.localizedLabel(): String = stringResource(when (chatSearchModeKind(this)) {
    ChatSearchModeKind.KEYWORD -> R.string.chat_search_mode_keyword
    ChatSearchModeKind.SEMANTIC -> R.string.chat_search_mode_semantic
})

@Composable
private fun ChatSearchScope.localizedLabel(): String = stringResource(when (chatSearchScopeKind(this)) {
    ChatSearchScopeKind.ALL -> R.string.chat_search_scope_all
    ChatSearchScopeKind.TEXT -> R.string.chat_search_scope_text
    ChatSearchScopeKind.VOICE -> R.string.chat_search_scope_voice
    ChatSearchScopeKind.TRANSLATION -> R.string.chat_search_scope_translation
    ChatSearchScopeKind.STARRED -> R.string.chat_search_scope_starred
    ChatSearchScopeKind.MEDIA -> R.string.chat_search_scope_media
    ChatSearchScopeKind.MENTIONS -> R.string.chat_search_scope_mentions
})

@Composable
private fun ChatSearchWindow.localizedLabel(): String = stringResource(when (chatSearchWindowKind(this)) {
    ChatSearchWindowKind.ALL -> R.string.chat_search_window_all
    ChatSearchWindowKind.TODAY -> R.string.chat_search_window_today
    ChatSearchWindowKind.SEVEN_DAYS -> R.string.chat_search_window_week
    ChatSearchWindowKind.THIRTY_DAYS -> R.string.chat_search_window_month
})
