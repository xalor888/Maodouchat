package com.maodouchat.ui.screen.chatdetail

import android.net.Uri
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.maodouchat.R
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 多选待发附件条：显示「已选 N 个」，能逐个移除、能整体取消、能一次全发。
 *
 * 放在输入框正上方（Telegram 的位置）：用户选完东西立刻看得见自己选了什么，
 * 不必回到相册才知道。
 *
 * 三处刻意的取舍：
 * 1. **缩略图用普通 `Row` + 横向滚动**，不用 `LazyRow`——上限只有 10 个，
 *    `LazyRow` 在未定高容器里会踩「无限高度约束」的坑，普通 `Row` 没有这个问题。
 * 2. **每个缩略图底下垫一个类型图标**：视频缩略图要靠解码器出首帧，
 *    设备上没有对应解码器时缩略图是空的，垫一个图标至少还能看出「这是个视频」。
 * 3. **「发送」按钮显式放在条里**，而不是复用输入框的发送键——
 *    输入框的发送键管的是文本，两件事混在一起会让「文本还没写就想发图」变别扭。
 */
@Composable
internal fun ChatDetailPendingMediaBar(
    items: List<PendingMediaPick>,
    onRemove: (Uri) -> Unit,
    onClear: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val removeLabel = stringResource(R.string.chat_pending_media_remove)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.compact, vertical = MaodouDesign.Spacing.xs)
            .clip(RoundedCornerShape(MaodouDesign.Radius.md))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.7f))
            .padding(horizontal = MaodouDesign.Spacing.compact, vertical = MaodouDesign.Spacing.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = pluralStringResource(R.plurals.chat_pending_media_count, items.size, items.size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.weight(1f))
            TextButton(onClick = onClear) {
                Text(
                    text = stringResource(R.string.chat_pending_media_clear),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.tight),
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
            ) {
                items.forEach { pick ->
                    Box(
                        modifier = Modifier
                            .size(MaodouDesign.Size.topBarCollapsedHeight)
                            .clip(MaodouDesign.DesignShapes.chip)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        Icon(
                            imageVector = when (pick.kind) {
                                PendingMediaKind.IMAGE -> Icons.Outlined.Image
                                PendingMediaKind.VIDEO -> Icons.Outlined.Videocam
                                PendingMediaKind.FILE -> Icons.Outlined.Description
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                               .align(Alignment.Center)
                                .size(MaodouDesign.Size.iconMedium),
                        )
                        AsyncImage(
                            model = pick.uri,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(MaodouDesign.Size.topBarCollapsedHeight),
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(MaodouDesign.Size.iconMedium)
                                .clip(MaodouDesign.DesignShapes.chip)
                                .background(Color.Black.copy(alpha = 0.55f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            IconButton(
                                onClick = { onRemove(pick.uri) },
                                modifier = Modifier.size(MaodouDesign.Size.iconMedium),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Close,
                                    contentDescription = removeLabel,
                                    tint = Color.White,
                                    modifier = Modifier.size(MaodouDesign.Size.iconSmall),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
            Button(
                onClick = onSend,
                modifier = Modifier.padding(start = MaodouDesign.Spacing.xxs),
            ) {
                Text(text = stringResource(R.string.chat_send))
            }
        }
    }
}
