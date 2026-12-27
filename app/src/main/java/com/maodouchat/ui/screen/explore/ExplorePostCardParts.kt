package com.maodouchat.ui.screen.explore

// 点赞动效按钮 / 可见范围文案 / 本地化相对时间，`PostCard` 与 `CommentsDialog` 共用的小簇。

import android.text.format.DateUtils
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.messaging.RelativeTimePolicy
import com.maodouchat.domain.conversation.ExploreVisibilityOption
import com.maodouchat.domain.conversation.exploreVisibilityOption
import com.maodouchat.ui.component.mochi.MaodouProgressRing
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.LikeAccent
import com.maodouchat.ui.theme.MaodouDesign
import androidx.compose.runtime.getValue

@Composable
internal fun AnimatedLikeButton(likedByMe: Boolean, onLike: () -> Unit) {
    val motion = LocalMotionSettings.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.78f else 1f,
        animationSpec = motion.springSpec(dampingRatio = 0.55f, stiffness = 520f),
        label = "likePressScale"
    )
    val likedScale by animateFloatAsState(
        targetValue = if (likedByMe) 1.12f else 1f,
        animationSpec = motion.springSpec(dampingRatio = 0.48f, stiffness = 360f),
        label = "likedScale"
    )
    val rotation by animateFloatAsState(
        targetValue = if (likedByMe) 12f else 0f,
        animationSpec = motion.springSpec(dampingRatio = 0.6f, stiffness = 280f),
        label = "likedRotation"
    )
    Row(
        modifier = Modifier
            .defaultMinSize(minWidth = MaodouDesign.Size.iconLarge, minHeight = MaodouDesign.Size.minTouchTarget)
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onLike
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (likedByMe) Icons.Outlined.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = stringResource(R.string.explore_like),
            tint = if (likedByMe) LikeAccent else LocalChatPalette.current.textSecondary,
            modifier = Modifier
                .size(MaodouDesign.Size.iconCompact)
                .graphicsLayer {
                    scaleX = pressScale * likedScale
                    scaleY = pressScale * likedScale
                    rotationZ = rotation
                }
        )
    }
}
@Composable
internal fun LoadingMoreBlock() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = MaodouDesign.Spacing.md),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        MaodouProgressRing(modifier = Modifier.size(MaodouDesign.Size.iconCompact), strokeWidth = MaodouDesign.Stroke.actionIndicator, sweep = 360f)
        Spacer(Modifier.width(MaodouDesign.Spacing.sm))
        Text(
            text = stringResource(R.string.explore_loading_more),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
internal fun visibilityLabel(value: String): String = when (exploreVisibilityOption(value)) {
    ExploreVisibilityOption.Contacts -> stringResource(R.string.explore_visibility_contacts_label)
    ExploreVisibilityOption.Private -> stringResource(R.string.explore_visibility_private_label)
    ExploreVisibilityOption.Public -> stringResource(R.string.explore_visibility_public)
}
@Composable
internal fun relativeTimeLocalized(timestamp: Long): String {
    val now = System.currentTimeMillis()
    if (RelativeTimePolicy.shouldUseJustNow(timestamp, now)) {
        return stringResource(R.string.time_just_now)
    }
    return DateUtils.getRelativeTimeSpanString(timestamp, now, DateUtils.MINUTE_IN_MILLIS).toString()
}
