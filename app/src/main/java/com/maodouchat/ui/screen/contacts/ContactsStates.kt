package com.maodouchat.ui.screen.contacts

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.EmptyStateType
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouEmptyState
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign

internal const val ContactsSkeletonTestTag = "contactsSkeleton"
internal const val ContactsErrorRetryTestTag = "contactsErrorRetry"

/** 首屏加载骨架：与 68dp 联系人行同几何（48dp 头像 + 两行文案条），单动画读在 graphicsLayer。 */
@Composable
internal fun ContactsLoadingSkeleton(
    modifier: Modifier = Modifier,
    rows: Int = 8,
) {
    val motion = LocalMotionSettings.current
    val shimmerAlpha = if (motion.animationsEnabled) {
        val transition = rememberInfiniteTransition(label = "contactsSkeleton")
        transition.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = motion.duration(900)),
                repeatMode = RepeatMode.Reverse
            ),
            label = "contactsSkeletonAlpha"
        )
    } else {
        null
    }
    val fill = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag(ContactsSkeletonTestTag)
            .graphicsLayer { alpha = shimmerAlpha?.value ?: 0.65f }
    ) {
        repeat(rows) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(MaodouDesign.Size.contactListRowHeight)
                    .padding(horizontal = MaodouDesign.Spacing.lg)
            ) {
                Box(
                    modifier = Modifier
                        .size(MaodouDesign.Size.contactRowAvatar)
                        .clip(CircleShape)
                        .background(fill)
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.md))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .height(MaodouDesign.Spacing.md)
                            .clip(RoundedCornerShape(MaodouDesign.Radius.xs))
                            .background(fill)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.32f)
                            .height(MaodouDesign.Spacing.compact)
                            .clip(RoundedCornerShape(MaodouDesign.Radius.xs))
                            .background(fill)
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = MaodouDesign.Spacing.chatRowDividerStart)
                    .height(MaodouDesign.Stroke.hairline)
                    .background(fill)
            )
        }
    }
}

/** 加载失败态：内联错误卡片 + 重试按钮（占满列表区域，避免只弹一次对话框后落入空列表）。 */
@Composable
internal fun ContactsErrorState(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    MaodouEmptyState(
        title = stringResource(R.string.contacts_load_failed),
        message = message,
        icon = { ContactsEmptyStateIcon(EmptyStateType.NETWORK_ERROR) },
        action = {
            MaodouButton(
                onClick = onRetry,
                style = MaodouButtonStyle.Tonal,
                modifier = Modifier.testTag(ContactsErrorRetryTestTag)
            ) {
                Text(stringResource(R.string.empty_state_retry))
            }
        },
        modifier = modifier.fillMaxWidth()
    )
}
