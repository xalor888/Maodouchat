package com.maodouchat.ui.component

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.ui.theme.LocalLiquidGlassEnabled
import com.maodouchat.ui.theme.LocalMotionSettings
import com.maodouchat.ui.theme.MotionTokens
import com.maodouchat.util.HapticGate
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

/**
 * Material 3 pull-to-refresh wrapper using [NestedScrollConnection].
 *
 * Unlike a raw vertical-drag detector, nested scroll only intercepts downward overscroll
 * once the child scrollable reaches its top edge, preventing scroll freezes mid-list.
 */
@Composable
fun PullToRefreshLayout(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    threshold: Float = 80f,
    content: @Composable () -> Unit
) {
    val density = LocalDensity.current
    val motion = LocalMotionSettings.current
    val haptic = LocalHapticFeedback.current
    val hapticContext = LocalContext.current
    val glassEnabled = LocalLiquidGlassEnabled.current
    val thresholdPx = with(density) { threshold.dp.toPx() }
    val maxPullPx = thresholdPx * 1.45f
    val restingOffsetPx = with(density) { MaodouDesign.Size.topBarCollapsedHeight.toPx() }

    val latestRefreshing by rememberUpdatedState(isRefreshing)
    val latestOnRefresh by rememberUpdatedState(onRefresh)
    val latestMotion by rememberUpdatedState(motion)

    var dragOffset by remember { mutableFloatStateOf(0f) }
    var crossedThreshold by remember { mutableStateOf(false) }

    LaunchedEffect(isRefreshing) {
        if (!isRefreshing) {
            dragOffset = 0f
            crossedThreshold = false
        }
    }

    val nestedScrollConnection = remember(thresholdPx, maxPullPx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || latestRefreshing) return Offset.Zero
                if (dragOffset > 0f && available.y < 0f) {
                    val consumedY = available.y.coerceAtLeast(-dragOffset)
                    dragOffset = (dragOffset + consumedY).coerceAtLeast(0f)
                    crossedThreshold = dragOffset >= thresholdPx
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (source != NestedScrollSource.UserInput || latestRefreshing) return Offset.Zero
                if (available.y > 0f) {
                    val next = (dragOffset + available.y * 0.5f).coerceIn(0f, maxPullPx)
                    dragOffset = next
                    val nowCrossed = next >= thresholdPx
                    if (nowCrossed && !crossedThreshold) {
                        HapticGate.perform(hapticContext, haptic, HapticFeedbackType.TextHandleMove)
                    }
                    crossedThreshold = nowCrossed
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!latestRefreshing && dragOffset >= thresholdPx) {
                    HapticGate.perform(hapticContext, haptic, HapticFeedbackType.LongPress)
                    latestOnRefresh()
                }
                dragOffset = 0f
                crossedThreshold = false
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                dragOffset = 0f
                crossedThreshold = false
                return Velocity.Zero
            }
        }
    }

    // 指示器位移只驱动绘制/布局：动画值不在组合体里读，滚动刷新期间不重组外层。
    val animatedOffset = remember { Animatable(0f) }
    LaunchedEffect(thresholdPx, maxPullPx, restingOffsetPx) {
        snapshotFlow {
            when {
                latestRefreshing -> restingOffsetPx
                dragOffset > 0f -> dragOffset.coerceAtMost(maxPullPx)
                else -> 0f
            }
        }.collectLatest { target ->
            animatedOffset.animateTo(target, latestMotion.tweenSpec(MotionTokens.Fast))
        }
    }

    // 结构开关（是否显示指示器 / 图标是否达到高亮阈值）只在阈值处翻转，用普通 state 承载。
    var showIndicator by remember { mutableStateOf(isRefreshing) }
    LaunchedEffect(Unit) {
        snapshotFlow { latestRefreshing || animatedOffset.value > 2f }
            .distinctUntilChanged()
            .collect { showIndicator = it }
    }
    var armed by remember { mutableStateOf(false) }
    LaunchedEffect(thresholdPx) {
        snapshotFlow { animatedOffset.value >= thresholdPx }
            .distinctUntilChanged()
            .collect { armed = it }
    }

    // 指示器淡入/缩放同样只改 layer：单一动画值驱动 alpha 与 scale，避免 AnimatedVisibility
    // 在进入/退出过渡期间反复重组。
    val indicatorVisibility = remember { Animatable(0f) }
    var indicatorMounted by remember { mutableStateOf(isRefreshing) }
    LaunchedEffect(showIndicator) {
        if (showIndicator) {
            indicatorMounted = true
            indicatorVisibility.animateTo(1f, latestMotion.tweenSpec(MotionTokens.Fast))
        } else if (indicatorMounted) {
            indicatorVisibility.animateTo(0f, latestMotion.tweenSpec(MotionTokens.Fast))
            indicatorMounted = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(nestedScrollConnection)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            content()
        }

        if (indicatorMounted) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = MaodouDesign.Spacing.sm)
                    .offset {
                        IntOffset(
                            0,
                            (animatedOffset.value * 0.55f).roundToInt().coerceAtLeast(0)
                        )
                    }
                    .graphicsLayer {
                        val visibility = indicatorVisibility.value
                        alpha = visibility
                        scaleX = 0.75f + 0.25f * visibility
                        scaleY = 0.75f + 0.25f * visibility
                    }
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (glassEnabled) {
                            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        border = BorderStroke(
                            MaodouDesign.Stroke.hairlineBorder,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                        ),
                        tonalElevation = 4.dp,
                        shadowElevation = 4.dp,
                        modifier = Modifier.size(MaodouDesign.Size.controlTile)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isRefreshing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(MaodouDesign.Size.iconAction),
                                    strokeWidth = 2.4.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    tint = if (armed) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier
                                        .size(MaodouDesign.Size.iconAction)
                                        .graphicsLayer {
                                            val progress =
                                                (animatedOffset.value / thresholdPx).coerceIn(0f, 1f)
                                            rotationZ = progress * 300f
                                            alpha = 0.35f + 0.65f * progress
                                        }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
