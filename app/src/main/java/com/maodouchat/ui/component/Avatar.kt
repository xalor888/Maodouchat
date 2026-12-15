package com.maodouchat.ui.component

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.maodouchat.domain.contacts.AvatarDisplayPolicy
import com.maodouchat.session.CurrentSession
import com.maodouchat.ui.theme.AvatarGradientBrushes
import com.maodouchat.ui.theme.AvatarGradients
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.OnlineGreen

enum class AvatarSize(val dp: Dp, val fontSize: TextUnit) {
    SM(MaodouDesign.Size.avatarSmall, 14.sp),
    MD(MaodouDesign.Size.avatarMedium, 18.sp),
    /**
     * 会话列表头像 56dp：表 1 A 组目标值（TG 三行布局 `ui/Cells/DialogCell.java:2513`）。
     * 行高不固定，56dp 头像 + 上下各 9dp 内边距自然得到 74dp，头像完整显示。
     */
    CHAT_LIST(MaodouDesign.Size.chatListAvatar, 19.sp),
    /**
     * 联系人行头像 48dp（Murexide 通讯录 `ContactItemRow` 同尺寸）。
     */
    CONTACT_ROW(MaodouDesign.Size.contactRowAvatar, 17.sp),
    /** 发现页作者头像 40dp（Murexide `DiscoverScreen` 作者行同尺寸）。 */
    POST_AUTHOR(MaodouDesign.Size.exploreAuthorAvatar, 16.sp),
    /**
     * 全屏通话对端头像 135dp：TG `ui/VoIPFragment.java:1053` 的 `callingUserPhotoViewMini`
     * 内层头像 135×135（`ui/Components/voip/ImageWithWavesView.java:35`）。
     * 首字母沿用 TG `AvatarDrawable` 的 18dp 基准按 50dp 等比放大后的观感。
     */
    CALL_PEER(MaodouDesign.Size.callPeerAvatar, 40.sp),
    /**
     * 群管理成员行头像 40dp：Murexide `GroupMemberSheet` 成员行 `Avatar(size = 40dp)`。
     */
    GROUP_MEMBER(MaodouDesign.Group.memberAvatar, 16.sp),
    LG(MaodouDesign.Size.avatarLarge, 24.sp)
}

/**
 * 圆形头像组件
 *
 * @param name 用户名（用于生成首字母渐变头像）
 * @param avatarUrl 头像图片 URL（为空时显示首字母）
 * @param size 头像尺寸
 * @param isOnline 是否显示在线状态绿点
 */
@Composable
fun Avatar(
    modifier: Modifier = Modifier,
    name: String,
    avatarUrl: String? = null,
    size: AvatarSize = AvatarSize.MD,
    isOnline: Boolean = false
) {
    val context = LocalContext.current
    Box(modifier = modifier) {
        if (!avatarUrl.isNullOrBlank()) {
            val ownerUserId = CurrentSession.ownerUserId()
            val isolatedCacheKey = "$ownerUserId:$avatarUrl"
            // 有头像图片
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(avatarUrl)
                    .memoryCacheKey(isolatedCacheKey)
                    .diskCacheKey(isolatedCacheKey)
                    .crossfade(true)
                    .build(),
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(size.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface, CircleShape)
            )
        } else {
            // 无头像，显示首字母渐变背景
            val initial = AvatarDisplayPolicy.initial(name)
            val gradientIndex = AvatarDisplayPolicy.gradientIndex(name, AvatarGradients.size)
            // 渐变画笔是常量（见 AvatarGradientBrushes），不再每次重组新建。
            val gradientBrush = AvatarGradientBrushes[gradientIndex]

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(size.dp)
                    .background(
                        brush = gradientBrush,
                        shape = CircleShape
                    )
            ) {
                Text(
                    text = initial.uppercase(),
                    color = Color.White,
                    fontSize = size.fontSize,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // 在线状态绿点（带脉冲动画）
        if (isOnline) {
            val motion = LocalMotionSettings.current
            // Pulsing ring outside the dot. Only built when animations are enabled to
            // avoid an infinite tween(0) loop churning recompositions when motion is off.
            if (motion.animationsEnabled) {
                val infiniteTransition = rememberInfiniteTransition(label = "onlinePulse")
                val pulseScale by infiniteTransition.animateFloat(
                    initialValue = 1f,
                    targetValue = 1.7f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(
                            durationMillis = motion.duration(1400),
                            easing = androidx.compose.animation.core.FastOutSlowInEasing
                        ),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "pulseScale"
                )
                val pulseAlpha by infiniteTransition.animateFloat(
                    initialValue = 0.55f,
                    targetValue = 0f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(
                            durationMillis = motion.duration(1400),
                            easing = androidx.compose.animation.core.FastOutSlowInEasing
                        ),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "pulseAlpha"
                )

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = (-1).dp, y = (-1).dp)
                        .size(12.dp)
                        .graphicsLayer {
                            scaleX = pulseScale
                            scaleY = pulseScale
                            alpha = pulseAlpha
                        }
                        .background(OnlineGreen, CircleShape)
                )
            }
            // Solid dot
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = (-1).dp, y = (-1).dp)
                    .size(12.dp)
                    .background(MaterialTheme.colorScheme.surface, CircleShape)
                    .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape)
                    .background(OnlineGreen, CircleShape)
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AvatarPreview() {
    MaterialTheme {
        Row(
            horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(MaodouDesign.Spacing.lg)
        ) {
            Avatar(name = "Alice", size = AvatarSize.SM, isOnline = true)
            Avatar(name = "Bob", size = AvatarSize.MD)
            Avatar(name = "Charlie", size = AvatarSize.LG, isOnline = true)
            Avatar(name = "Alice", avatarUrl = "https://example.com/avatar.jpg", size = AvatarSize.MD)
        }
    }
}
