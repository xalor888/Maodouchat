package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.ChatDateDisplay
import com.maodouchat.ui.component.SearchHighlightAccent
import com.maodouchat.ui.component.highlightedText
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 会话内搜索结果列表：搜索栏只提供「上一条 / 下一条」，用户看不到命中集合，
 * 也无法直接点到某一条。这里把当前关键词的结果按命中顺序列出，点击即将
 * [onSelect] 的索引交给既有导航效果（滚动 + 1.8s 高亮）。
 */
@Composable
internal fun ChatSearchResultsPanel(
    results: List<Message>,
    query: String,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = java.util.Locale.forLanguageTag(LocalLocale.current.toLanguageTag())
    val (highlightColor, highlightBackground) = SearchHighlightAccent
    Surface(
        modifier = modifier.fillMaxWidth().heightIn(max = MaodouDesign.Size.pickerHeight),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = MaodouDesign.Elevation.card,
        shadowElevation = MaodouDesign.Elevation.card,
    ) {
        LazyColumn(modifier = Modifier.fillMaxWidth()) {
            itemsIndexed(results, key = { _, message -> message.id }) { index, message ->
                val selected = index == selectedIndex
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (selected) MaterialTheme.colorScheme.secondaryContainer
                            else Color.Transparent
                        )
                        .clickable { onSelect(index) }
                        .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.compact),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = highlightedText(
                                messageSearchPreview(message),
                                query,
                                highlightColor,
                                highlightBackground,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xxs))
                        Text(
                            text = ChatDateDisplay.formatChatDateTime(message.timestamp, locale),
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalChatPalette.current.textHint,
                        )
                    }
                    if (selected) {
                        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                        Icon(
                            Icons.Outlined.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(MaodouDesign.Size.iconDense),
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            }
        }
    }
}

@Composable
private fun messageSearchPreview(message: Message): String {
    val content = message.content.trim()
    return when (message.type) {
        MessageType.TEXT, MessageType.MARKDOWN, MessageType.SYSTEM, MessageType.REVOKED -> content
        MessageType.IMAGE -> stringResource(R.string.message_preview_image)
        MessageType.GIF -> stringResource(R.string.message_preview_gif)
        MessageType.STICKER -> stringResource(R.string.message_preview_sticker)
        MessageType.LOCATION -> stringResource(R.string.message_preview_location)
        MessageType.VOICE -> stringResource(R.string.message_preview_voice)
        MessageType.VIDEO -> stringResource(R.string.message_preview_video)
        MessageType.FILE -> message.parsedMeta().fileName?.takeIf(String::isNotBlank)
            ?: stringResource(R.string.message_preview_file)
        MessageType.NUDGE -> stringResource(R.string.message_preview_nudge)
        else -> content.ifBlank { message.type.name }
    }
}
