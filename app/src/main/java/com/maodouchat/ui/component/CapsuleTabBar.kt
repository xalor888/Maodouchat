package com.maodouchat.ui.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.maodouchat.ui.theme.LocalLiquidGlassBackdrop
import com.maodouchat.ui.theme.LocalLiquidGlassBlur
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled
import com.maodouchat.ui.theme.glassSurface
import com.maodouchat.ui.theme.MaodouDesign

internal fun coerceCapsuleTabIndex(index: Int, tabCount: Int): Int {
    if (tabCount <= 0) return 0
    return index.coerceIn(0, tabCount - 1)
}

/** Murexide CapsuleTabBar：圆胶囊轨道 + 滑动选中块。 */
@Composable
fun CapsuleTabBar(
    tabs: List<String>,
    selectedTabIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    useGlass: Boolean = false
) {
    if (tabs.isEmpty()) return

    val selectedIndex = coerceCapsuleTabIndex(selectedTabIndex, tabs.size)
    val selectedIndicatorColor = MaterialTheme.colorScheme.secondaryContainer
    val horizontalInset = MaodouDesign.Spacing.xs
    val selectionMotion = tween<androidx.compose.ui.unit.Dp>(
        durationMillis = 260,
        easing = FastOutSlowInEasing,
    )

    val glassEnabled = LocalLiquidGlassEnabled.current
    val glassBlur = LocalLiquidGlassBlur.current
    val backdrop = if (useGlass && glassEnabled) LocalLiquidGlassBackdrop.current else null
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHigh

    val trackModifier = if (backdrop != null) {
        val overlay = trackColor.copy(alpha = 0.65f)
        Modifier.glassSurface(
            backdrop = backdrop,
            shape = CircleShape,
            tint = overlay,
            blurRadius = 5.dp * glassBlur,
            fallbackTint = trackColor,
        )
    } else {
        Modifier
            .clip(CircleShape)
            .background(trackColor)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(MaodouDesign.Size.composerButton)
            .then(trackModifier)
            .border(
                BorderStroke(MaodouDesign.Stroke.hairlineBorder, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                CircleShape
            )
            .padding(horizontal = horizontalInset, vertical = MaodouDesign.Spacing.xs),
    ) {
        val tabWidth = maxWidth / tabs.size
        val indicatorOffset by animateDpAsState(
            targetValue = tabWidth * selectedIndex,
            animationSpec = selectionMotion,
            label = "capsule tab indicator offset",
        )

        Box(
            modifier = Modifier
                .offset { IntOffset(indicatorOffset.roundToPx(), 0) }
                .width(tabWidth)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(selectedIndicatorColor),
        )

        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            tabs.forEachIndexed { index, label ->
                val selected = index == selectedIndex
                val textColor by animateColorAsState(
                    targetValue = if (selected) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    animationSpec = tween(durationMillis = 180),
                    label = "capsule tab text color",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onTabSelected(index) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
