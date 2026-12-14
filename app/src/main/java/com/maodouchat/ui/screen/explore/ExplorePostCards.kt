package com.maodouchat.ui.screen.explore

import android.annotation.SuppressLint
import android.content.Context
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.ExploreFeedPolicy
import com.maodouchat.core.model.PostDto
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.maodouIconButton
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 「发现」动态卡片（M3 Tonal Surface Card + Overflow Menu）。
 */
@Composable
@SuppressLint("LocalContextGetResourceValueCall")
internal fun PostCard(
    post: PostDto,
    modifier: Modifier = Modifier,
    onLike: () -> Unit,
    onComment: () -> Unit,
    onDelete: () -> Unit,
    onEdit: () -> Unit = {},
    onShare: () -> Unit = {},
    onReport: () -> Unit = {},
    onBlock: () -> Unit = {},
    onShowLikers: () -> Unit = {},
    onOpenPost: () -> Unit = {},
    onOpenAuthor: () -> Unit = {}
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var menuExpanded by remember { mutableStateOf(false) }
    val statusLabel = com.maodouchat.ui.component.localizedCustomStatusLabel(post.author.status)
    val onlineLabel = stringResource(R.string.chat_online)

    Surface(
        shape = MaodouDesign.DesignShapes.card,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(MaodouDesign.Stroke.hairlineBorder, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.42f)),
        tonalElevation = MaodouDesign.Elevation.subtle,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(MaodouDesign.Spacing.lg), verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                        .clickable(onClick = onOpenAuthor)
                ) {
                    Avatar(name = post.author.name, avatarUrl = post.author.avatar, size = AvatarSize.MD, isOnline = post.author.isOnline)
                    Spacer(Modifier.width(MaodouDesign.Spacing.md))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)) {
                            Text(
                                post.author.name,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (post.author.isOnline) {
                                Text(
                                    stringResource(R.string.chat_online),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        if (statusLabel.isNotBlank() && statusLabel != onlineLabel) {
                            Text(
                                statusLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else if (!post.author.isOnline && post.author.lastSeen > 0L) {
                            Text(
                                stringResource(R.string.user_last_seen_prefix) + " " +
                                    DateUtils.getRelativeTimeSpanString(
                                        post.author.lastSeen,
                                        System.currentTimeMillis(),
                                        DateUtils.MINUTE_IN_MILLIS
                                    ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        // 时间 · 已编辑 · 可见性 原来各是一个 Text（每个 Text 冷组合 2 个 scope），
                        // 三者样式/颜色完全相同，合成一句 AnnotatedString：单卡 −4 个 scope。
                        // 分隔符用全 App 一致的「 · 」（通话记录 / 群成员行同款）。
                        val visibilityText = visibilityLabel(post.visibility)
                        val editedText = if (post.editedAt != null) stringResource(R.string.explore_edited) else null
                        val timeLine = buildAnnotatedString {
                            append(relativeTimeLocalized(post.createdAt))
                            if (editedText != null) {
                                append(" · ")
                                append(editedText)
                            }
                            append(" · ")
                            append(visibilityText)
                        }
                        Text(
                            timeLine,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            Icons.Outlined.MoreVert,
                            contentDescription = stringResource(R.string.chat_more),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    // 收起状态不必组合菜单（`DropdownMenu` 自己的第一段就是 expanded=false 早退，
                    // 但整个调用仍占一个冷组合 scope）。展开时再组合，行为不变。
                    if (menuExpanded) DropdownMenu(expanded = true, onDismissRequest = { menuExpanded = false }) {
                        if (post.isMine) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.explore_edit_post)) },
                                leadingIcon = { Icon(Icons.Outlined.Edit, contentDescription = null) },
                                onClick = { menuExpanded = false; onEdit() }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { menuExpanded = false; onDelete() }
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.explore_report_post)) },
                                leadingIcon = { Icon(Icons.Outlined.Flag, contentDescription = null) },
                                onClick = { menuExpanded = false; onReport() }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.explore_block_author), color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Outlined.Block, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { menuExpanded = false; onBlock() }
                            )
                        }
                    }
                }
            }

            if (post.content.isNotBlank()) {
                Text(
                    post.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                        .clickable(onClick = onOpenPost)
                        .padding(vertical = MaodouDesign.Spacing.xs)
                )
            }

            if (post.imageUrls.isNotEmpty()) {
                ImageGrid(post.imageUrls)
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                AnimatedLikeButton(likedByMe = post.likedByMe, onLike = onLike)
                val likersLabel = stringResource(R.string.explore_like) + " " + ExploreFeedPolicy.formatCount(post.likeCount)
                Row(
                    modifier = Modifier
                        .defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                        .clickable(enabled = post.likeCount > 0, onClick = onShowLikers)
                        .padding(horizontal = MaodouDesign.Spacing.xxs)
                        .semantics { contentDescription = likersLabel },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        ExploreFeedPolicy.formatCount(post.likeCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(MaodouDesign.Spacing.xs))
                MaodouButton(
                    onClick = onComment,
                    style = MaodouButtonStyle.Text,
                    contentPadding = PaddingValues(horizontal = MaodouDesign.Spacing.compact),
                    modifier = Modifier.defaultMinSize(minHeight = MaodouDesign.Size.minTouchTarget)
                ) {
                    Icon(
                        Icons.Outlined.ChatBubbleOutline,
                        contentDescription = stringResource(R.string.explore_comment),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                    )
                    Spacer(Modifier.width(MaodouDesign.Spacing.iconGap))
                    Text(
                        ExploreFeedPolicy.formatCount(post.commentCount),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier.maodouIconButton(onClick = onShare),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.Share,
                        contentDescription = stringResource(R.string.chat_share),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                    )
                }
                Box(
                    modifier = Modifier.maodouIconButton(onClick = {
                        val textToCopy = post.content.takeIf { it.isNotBlank() }
                            ?: if (post.imageUrls.isNotEmpty()) ctx.getString(R.string.explore_post_copied_image) else return@maodouIconButton
                        SensitiveClipboard.copyNonSensitive(
                            context = ctx,
                            label = "post",
                            text = textToCopy,
                            reason = SensitiveClipboard.NonSensitiveReason.POST_CONTENT,
                        )
                        Toast.makeText(ctx, ctx.getString(R.string.explore_post_copied), Toast.LENGTH_SHORT).show()
                    }),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.explore_copy_post),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(MaodouDesign.Size.iconCompact)
                    )
                }
            }
        }
    }
}
