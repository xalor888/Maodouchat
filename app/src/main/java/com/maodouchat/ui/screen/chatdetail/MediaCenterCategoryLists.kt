package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.maodouchat.R
import com.maodouchat.domain.messaging.MediaCenterItem
import com.maodouchat.core.model.Message
import com.maodouchat.domain.messaging.ChatDateDisplay
import com.maodouchat.domain.messaging.MediaCenterDisplay
import com.maodouchat.domain.messaging.VoiceMessageDuration
import com.maodouchat.domain.messaging.parsedLocation
import com.maodouchat.ui.component.SearchHighlightAccent
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.MediaCache
import com.maodouchat.util.RuntimeFlags
// MediaCenter 的文件/语音/位置/链接列表簇：从 MediaCenterCategoryContent 拆出的同包行组件。
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FileList(
    items: List<MediaCenterItem>,
    onOpenMessage: (String) -> Unit,
    onExportActions: (Message) -> Unit = {},
    // 1.320：搜索关键词高亮
    highlightQuery: String = "",
    secretChatId: String? = null
) {
    val locale = java.util.Locale.forLanguageTag(LocalLocale.current.toLanguageTag())
    val context = LocalContext.current
    val exportNeedsCache = stringResource(R.string.media_export_need_cache)
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(items, key = { it.message.id }, contentType = { "file" }) { item ->
            val message = item.message
            val meta = message.parsedMeta()
            val localAvailable = remember(message.id, message.content) { MediaCache.isReadableLocalUri(context, message.parsedContent()) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = {
                            if (!localAvailable) {
                                onOpenMessage(message.id)
                            } else if (
                                SecretChatUiPrivacyPolicy.canOpenExternalContent(
                                    isSecretChat = !secretChatId.isNullOrBlank(),
                                    blockEnabled = RuntimeFlags.isEnabled(context, RuntimeFlags.SECRET_EXTERNAL_LINK_BLOCK),
                                )
                            ) {
                                openLocalContent(context, message.parsedContent(), meta.fileMimeType)
                            } else {
                                Toast.makeText(context, R.string.secret_external_link_blocked, Toast.LENGTH_SHORT).show()
                            }
                        },
                        onLongClick = {
                            if (localAvailable) onExportActions(message)
                            else Toast.makeText(context, exportNeedsCache, Toast.LENGTH_SHORT).show()
                        }
                    )
                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.contentRow),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Description, stringResource(R.string.message_preview_file), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(MaodouDesign.Size.listRowIcon))
                Spacer(Modifier.width(MaodouDesign.Spacing.md))
                Column(Modifier.weight(1f)) {
                    Text(
                        // 1.320：搜索时高亮匹配文件名
                        if (highlightQuery.isBlank()) androidx.compose.ui.text.AnnotatedString(meta.fileName?.takeIf(String::isNotBlank) ?: stringResource(R.string.message_preview_file))
                        else highlightedText(meta.fileName?.takeIf(String::isNotBlank) ?: stringResource(R.string.message_preview_file), highlightQuery),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        listOfNotNull(meta.fileSizeBytes?.let(MediaCenterDisplay::formatBytes), ChatDateDisplay.formatMediumDate(message.timestamp, locale), if (localAvailable) stringResource(R.string.media_center_cached) else stringResource(R.string.media_center_cache_missing)).joinToString(" · "),
                        color = LocalChatPalette.current.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1
                    )
                }
                if (localAvailable) {
                    IconButton(onClick = { onExportActions(message) }) {
                        Icon(Icons.Outlined.Share, stringResource(R.string.media_center_share_file), tint = LocalChatPalette.current.textSecondary)
                    }
                }
                IconButton(onClick = { onOpenMessage(message.id) }) {
                    Icon(Icons.Outlined.ChatBubbleOutline, stringResource(R.string.media_center_open_message), tint = LocalChatPalette.current.textSecondary)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), modifier = Modifier.padding(start = MaodouDesign.Size.listIndentWide))
        }
    }
}

@Composable
internal fun VoiceList(
    items: List<MediaCenterItem>,
    onOpenMessage: (String) -> Unit
) {
    val locale = java.util.Locale.forLanguageTag(LocalLocale.current.toLanguageTag())
    val context = LocalContext.current
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(items, key = { it.message.id }, contentType = { "voice" }) { item ->
            val message = item.message
            val meta = message.parsedMeta()
            val localAvailable = remember(message.id, message.content) {
                MediaCache.isReadableLocalUri(context, message.parsedContent())
            }
            val durationSec = meta.voiceDurationMs?.let { VoiceMessageDuration.ceilSeconds(it) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenMessage(message.id) }
                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.contentRow),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Outlined.Mic,
                    contentDescription = stringResource(R.string.message_preview_voice),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(MaodouDesign.Size.listRowIcon)
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.message_preview_voice),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = listOfNotNull(
                            durationSec?.let { stringResource(R.string.media_center_voice_duration, it) },
                            ChatDateDisplay.formatMediumDate(message.timestamp, locale),
                            if (localAvailable) {
                                stringResource(R.string.media_center_cached)
                            } else {
                                stringResource(R.string.media_center_cache_missing)
                            }
                        ).joinToString(" · "),
                        color = LocalChatPalette.current.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1
                    )
                }
                IconButton(onClick = { onOpenMessage(message.id) }) {
                    Icon(
                        Icons.Outlined.ChatBubbleOutline,
                        contentDescription = stringResource(R.string.media_center_open_message),
                        tint = LocalChatPalette.current.textSecondary
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), modifier = Modifier.padding(start = MaodouDesign.Size.listIndentWide))
        }
    }
}

@Composable
internal fun LocationList(
    items: List<MediaCenterItem>,
    onOpenMessage: (String) -> Unit
) {
    val locale = java.util.Locale.forLanguageTag(LocalLocale.current.toLanguageTag())
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(items, key = { it.message.id }, contentType = { "location" }) { item ->
            val message = item.message
            val payload = remember(message.content) { message.parsedLocation() }
            val label = payload?.label?.takeIf { it.isNotBlank() && it != "当前位置" }
                ?: stringResource(R.string.message_preview_location)
            val coord = payload?.let {
                stringResource(R.string.media_center_location_coords, it.latitude, it.longitude)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenMessage(message.id) }
                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.contentRow),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Outlined.LocationOn,
                    contentDescription = stringResource(R.string.message_preview_location),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(MaodouDesign.Size.listRowIcon)
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = listOfNotNull(coord, ChatDateDisplay.formatMediumDate(message.timestamp, locale)).joinToString(" · "),
                        color = LocalChatPalette.current.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { onOpenMessage(message.id) }) {
                    Icon(
                        Icons.Outlined.ChatBubbleOutline,
                        contentDescription = stringResource(R.string.media_center_open_message),
                        tint = LocalChatPalette.current.textSecondary
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), modifier = Modifier.padding(start = MaodouDesign.Size.listIndentWide))
        }
    }
}

@Composable
internal fun LinkList(
    items: List<MediaCenterItem>,
    onOpenMessage: (String) -> Unit,
    highlightQuery: String = "",
    secretChatId: String? = null
) {
    val locale = java.util.Locale.forLanguageTag(LocalLocale.current.toLanguageTag())
    val context = LocalContext.current
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(items, key = { "${it.message.id}:${it.linkUrl}" }, contentType = { "link" }) { item ->
            val url = item.linkUrl.orEmpty()
            Row(
                modifier = Modifier.fillMaxWidth().clickable {
                    if (
                        SecretChatUiPrivacyPolicy.canOpenExternalContent(
                            isSecretChat = !secretChatId.isNullOrBlank(),
                            blockEnabled = RuntimeFlags.isEnabled(context, RuntimeFlags.SECRET_EXTERNAL_LINK_BLOCK),
                        )
                    ) {
                        openWebLink(context, url)
                    } else {
                        Toast.makeText(context, R.string.secret_external_link_blocked, Toast.LENGTH_SHORT).show()
                    }
                }.padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.contentRow),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.Link, stringResource(R.string.media_center_links), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(MaodouDesign.Size.iconWide))
                Spacer(Modifier.width(MaodouDesign.Spacing.md))
                Column(Modifier.weight(1f)) {
                    // 1.320：搜索时高亮匹配域名/链接
                    Text(
                        if (highlightQuery.isBlank()) androidx.compose.ui.text.AnnotatedString(url.toUri().host ?: url)
                        else highlightedText(url.toUri().host ?: url, highlightQuery),
                        color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        if (highlightQuery.isBlank()) androidx.compose.ui.text.AnnotatedString(url)
                        else highlightedText(url, highlightQuery),
                        color = LocalChatPalette.current.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                    Text(ChatDateDisplay.formatMediumDate(item.message.timestamp, locale), color = LocalChatPalette.current.textHint, style = MaterialTheme.typography.labelSmall)
                }
                IconButton(onClick = { onOpenMessage(item.message.id) }) {
                    Icon(Icons.Outlined.ChatBubbleOutline, stringResource(R.string.media_center_open_message), tint = LocalChatPalette.current.textSecondary)
                }
                Icon(Icons.AutoMirrored.Outlined.OpenInNew, stringResource(R.string.media_center_open_link), tint = LocalChatPalette.current.textHint, modifier = Modifier.size(MaodouDesign.Size.iconDense))
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f), modifier = Modifier.padding(start = 56.dp))
        }
    }
}

private fun openWebLink(context: Context, url: String) {
    com.maodouchat.navigation.AppLinkOpener.openUserFacingUrl(context, url)
}
@Composable
private fun highlightedText(text: String, query: String): AnnotatedString {
    val (c, bg) = SearchHighlightAccent
    return com.maodouchat.ui.component.highlightedText(text, query, c, bg)
}
