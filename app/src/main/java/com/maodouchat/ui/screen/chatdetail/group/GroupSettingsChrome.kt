package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 群管理分段表面几何（对标 Murexide `ui/components/SettingsCard.kt`）。
 *
 * Murexide 的设置项是「同组共享、组间分段」的圆角：组外角 24dp、组内角 4dp。
 * 顶部项只圆上角、底部项只圆下角、首尾项四角全圆、中间项四角都收成内角。
 * 这里把它收成单一函数，群管理屏的设置行/成员行/审计行共用同一套圆角口径。
 */
fun groupSettingsShape(isTop: Boolean, isBottom: Boolean): Shape {
    val outer = MaodouDesign.Group.surfaceCorner
    val inner = MaodouDesign.Group.surfaceInnerCorner
    return when {
        isTop && isBottom -> RoundedCornerShape(outer)
        isTop -> RoundedCornerShape(
            topStart = outer,
            topEnd = outer,
            bottomStart = inner,
            bottomEnd = inner,
        )
        isBottom -> RoundedCornerShape(
            topStart = inner,
            topEnd = inner,
            bottomStart = outer,
            bottomEnd = outer,
        )
        else -> RoundedCornerShape(inner)
    }
}

/**
 * 分段设置表面容器：Murexide `SettingsGroupSurface`。
 *
 * 表面本身左右内边距 16dp、上下只留 1dp 竖缝，容器色用 `surfaceContainerHigh`，
 * 圆角按 [isTop]/[isBottom] 走 [groupSettingsShape]。内容由调用方决定是否再叠内边距。
 *
 * 做成 Modifier 而不是内容 lambda 的 composable：每行多一层 composable 包装就会多一个
 * recompose scope，群成员列表滚动 20 行实测 +40 个 scope（PageBaselinesTest 421 上限）。
 * Modifier 形式不产生 scope，几何保持不变。
 */
@Composable
fun Modifier.groupSettingsSurface(
    isTop: Boolean,
    isBottom: Boolean,
): Modifier = this
    .fillMaxWidth()
    .padding(
        horizontal = MaodouDesign.Group.surfaceHorizontal,
        vertical = MaodouDesign.Group.surfaceVertical,
    )
    .background(MaterialTheme.colorScheme.surfaceContainerHigh, groupSettingsShape(isTop, isBottom))

/**
 * 分组标题：Murexide `SettingsGroupHeader`。
 *
 * titleSmall + primary 色，左内边距 32dp、上 16dp、下 8dp。
 */
@Composable
fun GroupSettingsHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.padding(
            start = MaodouDesign.Group.headerStart,
            top = MaodouDesign.Group.headerTop,
            bottom = MaodouDesign.Group.headerBottom,
        ),
    )
}

/**
 * 设置项行：Murexide `SettingsItem` 的容器 + 内容内边距口径。
 *
 * 内容左右 16dp、上下 12dp；可选前导图标 24dp、尾箭头 20dp；副标题 bodySmall、
 * 行间距 4dp。点击整行触发 [onClick]。
 */
@Composable
fun GroupSettingsItem(
    title: String,
    isTop: Boolean,
    isBottom: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null,
    endIcon: Boolean = true,
) {
    Row(
        modifier = modifier
            .groupSettingsSurface(isTop, isBottom)
            .clickable(onClick = onClick)
                .padding(
                    horizontal = MaodouDesign.Group.itemHorizontal,
                    vertical = MaodouDesign.Group.itemVertical,
                ),
            verticalAlignment = Alignment.CenterVertically,
    ) {
        icon?.let { image ->
                Icon(
                    imageVector = image,
                    contentDescription = null,
                    modifier = Modifier.size(MaodouDesign.Group.itemIcon),
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Group.itemSubtitleGap))
            }
        if (subtitle != null) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(MaodouDesign.Group.itemSubtitleGap)) {
                Text(text = title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailing != null || endIcon) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                trailing?.invoke()
                if (trailing != null && endIcon) Spacer(modifier = Modifier.width(MaodouDesign.Group.itemSubtitleGap))
                if (endIcon) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                        contentDescription = null,
                        modifier = Modifier.size(MaodouDesign.Group.itemEndIcon),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                    )
                }
            }
        }
    }
}

/** 内容内边距口径，供自定义行复用（Murexide `SettingsItem` 的 `contentPadding`）。 */
val groupSettingsItemPadding = PaddingValues(
    horizontal = MaodouDesign.Group.itemHorizontal,
    vertical = MaodouDesign.Group.itemVertical,
)
