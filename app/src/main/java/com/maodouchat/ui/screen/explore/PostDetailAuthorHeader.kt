package com.maodouchat.ui.screen.explore

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.PostDto
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign

internal interface PostDetailViewModelActions {
    fun blockPostAuthor(userId: String)
    fun reportPost(post: PostDto)
}

internal class PostDetailViewModelAdapter(
    private val viewModel: ExploreViewModel,
) : PostDetailViewModelActions {
    override fun blockPostAuthor(userId: String) = viewModel.blockPostAuthor(userId)
    override fun reportPost(post: PostDto) = viewModel.reportPost(post)
}

internal object PostDetailAuthorHeaderTags {
    const val name = "post_detail_author_name"
    const val online = "post_detail_author_online"
}

/**
 * Dynamic-detail author header keeps Online beside the name in the information
 * column and offline `lastSeen` in that same column without displacing the
 * avatar. Moving Online below this header restores the defect and fails
 * `PostDetailAuthorHeaderTest`.
 */
@Composable
internal fun PostDetailAuthorHeader(
    post: PostDto,
    currentUserId: String?,
    viewModel: PostDetailViewModelActions,
    onOpenAuthor: (String) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clickable { onOpenAuthor(post.author.id) }
    ) {
        Avatar(name = post.author.name, avatarUrl = post.author.avatar, size = AvatarSize.SM, isOnline = post.author.isOnline)
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight)
            ) {
                Text(
                    post.author.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.testTag(PostDetailAuthorHeaderTags.name)
                )
                if (post.author.isOnline) {
                    Text(
                        stringResource(R.string.chat_online),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag(PostDetailAuthorHeaderTags.online)
                    )
                }
            }
            // 1.123：作者状态（个性签名，非空时显示，一行省略）
            if (post.author.status.isNotBlank() && com.maodouchat.ui.component.localizedCustomStatusLabel(post.author.status) != stringResource(R.string.chat_online)) {
                Text(
                    com.maodouchat.ui.component.localizedCustomStatusLabel(post.author.status),
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalChatPalette.current.textSecondary,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            }
            if (!post.author.isOnline && post.author.lastSeen > 0L) {
                Text(
                    stringResource(R.string.user_last_seen_prefix) + " " +
                        android.text.format.DateUtils.getRelativeTimeSpanString(
                            post.author.lastSeen,
                            System.currentTimeMillis(),
                            android.text.format.DateUtils.MINUTE_IN_MILLIS
                        ),
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalChatPalette.current.textSecondary,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            }
            Text(relativeTime(post.createdAt), style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textSecondary)
        }
        // 1.173/1.309：详情页屏蔽或举报他人动态（与动态流卡片一致）
        if (post.author.id != currentUserId) {
            PostDetailAuthorActionIcon(
                icon = Icons.Outlined.Block,
                contentDescription = stringResource(R.string.explore_block_author),
                onClick = { viewModel.blockPostAuthor(post.author.id) }
            )
            PostDetailAuthorActionIcon(
                icon = Icons.Outlined.Flag,
                contentDescription = stringResource(R.string.explore_report_post),
                onClick = { viewModel.reportPost(post) }
            )
        }
    }
}

@Composable
private fun PostDetailAuthorActionIcon(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = LocalChatPalette.current.textSecondary,
            modifier = Modifier.size(MaodouDesign.Size.iconCompact)
        )
    }
}
