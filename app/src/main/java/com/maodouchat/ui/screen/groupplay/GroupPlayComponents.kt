package com.maodouchat.ui.screen.groupplay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ui.theme.MaodouDimens
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 群玩四屏（投票 / 签到 / 接龙 / PK）共用的页面骨架。
 *
 * 之前四屏各自复制 Scaffold + TopAppBar + LazyColumn，`imePadding` 有、底部导航栏 inset 没有：
 * 全面屏手势条上最后一行的操作按钮会被压住。这里统一：
 * - 顶栏吃状态栏 inset（TopAppBar 自带），内容区吃 `navigationBarsPadding()`；
 * - 底部再补一段滚动余量，避免最后一张卡片贴着手势条；
 * - 键盘弹出时整页 `imePadding()`，输入框不被遮挡。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GroupPlayScaffold(
    title: String,
    onBack: () -> Unit,
    content: LazyListScope.() -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        title,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() }
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.group_play_back),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = MaodouDimens.ScreenPadding)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(MaodouDimens.ItemGap)
        ) {
            content()
            item { Spacer(Modifier.height(MaodouDimens.SectionGap)) }
        }
    }
}

/** 统一 M3 卡片：标题 + 可选说明 + 内容槽。四屏的「创建 / 列表项」都走它，视觉不再各写一套。 */
@Composable
internal fun GroupPlayCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(MaodouDimens.CardRadius),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = MaodouDesign.Elevation.none)
    ) {
        Column(
            modifier = Modifier.padding(MaodouDimens.ScreenPadding),
            verticalArrangement = Arrangement.spacedBy(MaodouDimens.SmallGap)
        ) {
            if (title != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    trailing?.invoke()
                }
            }
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            content()
        }
    }
}

/** 空态：图标 + 标题 + 说明，可选一个操作按钮。 */
@Composable
internal fun GroupPlayEmptyState(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Outlined.Inbox,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 180.dp)
            .padding(vertical = MaodouDesign.Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(MaodouDesign.Size.primaryButtonHeight)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(MaodouDesign.Spacing.md))
        Text(
            title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(MaodouDesign.Spacing.xs))
        Text(
            description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(MaodouDesign.Spacing.md))
            Button(onClick = onAction) { Text(actionLabel) }
        }
    }
}

/** 加载态：居中转圈 + 文案。 */
@Composable
internal fun GroupPlayLoadingState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = MaodouDesign.Spacing.xxl),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(MaodouDesign.Size.iconWide),
            strokeWidth = 2.5.dp,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(MaodouDesign.Spacing.compact))
        Text(
            stringResource(R.string.group_play_loading),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 错误态：错误文案 + 重试。 */
@Composable
internal fun GroupPlayErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val displayMessage = com.maodouchat.core.model.UserFacingErrorPolicy.sanitizeDisplayedCopy(
        message,
        stringResource(R.string.error_operation_failed)
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = MaodouDesign.Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Outlined.CloudOff, contentDescription = null, tint = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(MaodouDesign.Spacing.sm))
        Text(
            displayMessage,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(MaodouDesign.Spacing.md))
        Button(onClick = onRetry) { Text(stringResource(R.string.group_play_retry)) }
    }
}

/**
 * 实时百分比条：选项名 + 票数 + 百分比，下面一条进度条。
 *
 * 投票此前只显示 `● 选项 (3)`，看不出占比；PK 也只有数字对比。这里把「占比」变成可视化的条。
 */
@Composable
internal fun GroupPlayPercentBar(
    label: String,
    count: Int,
    total: Int,
    selected: Boolean,
    modifier: Modifier = Modifier,
    highlight: Boolean = selected
) {
    val fraction = if (total > 0) (count.toFloat() / total).coerceIn(0f, 1f) else 0f
    val percent = (fraction * 100).toInt()
    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(MaodouDesign.Spacing.sm))
            Text(
                stringResource(R.string.group_play_percent_count, percent, count),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(MaodouDesign.Spacing.xs))
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = if (highlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            drawStopIndicator = {}
        )
    }
}

/** PK 双方向对比条：左边从右往左、右边从左往右，长度即占比。 */
@Composable
internal fun GroupPlayDualBar(
    leftFraction: Float,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(12.dp)
            .clip(RoundedCornerShape(MaodouDesign.Radius.xs))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs)
    ) {
        val left = leftFraction.coerceIn(0f, 1f)
        Box(
            modifier = Modifier
                .weight(if (left <= 0f) 0.0001f else left)
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.primary)
        )
        Box(
            modifier = Modifier
                .weight(if (1f - left <= 0f) 0.0001f else 1f - left)
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.tertiary)
        )
    }
}
