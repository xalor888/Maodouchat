package com.maodouchat.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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

    val targetIndicatorOffset = when {
        isRefreshing -> restingOffsetPx
        dragOffset > 0f -> dragOffset.coerceAtMost(maxPullPx)
        else -> 0f
    }

    val animatedOffset by animateFloatAsState(
        targetValue = targetIndicatorOffset,
        animationSpec = motion.tweenSpec(MotionTokens.Fast),
        label = "pullRefreshIndicatorOffset"
    )

    val progress = (animatedOffset / thresholdPx).coerceIn(0f, 1f)
    val showIndicator = isRefreshing || animatedOffset > 2f

    Box(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(nestedScrollConnection)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            content()
        }

        AnimatedVisibility(
            visible = showIndicator,
            enter = fadeIn(motion.tweenSpec(MotionTokens.Fast)) + scaleIn(initialScale = 0.75f),
            exit = fadeOut(motion.tweenSpec(MotionTokens.Fast)) + scaleOut(targetScale = 0.75f),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = MaodouDesign.Spacing.sm)
                .offset { IntOffset(0, (animatedOffset * 0.55f).roundToInt().coerceAtLeast(0)) }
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
                                tint = if (progress >= 1f) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier
                                    .size(MaodouDesign.Size.iconAction)
                                    .graphicsLayer {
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
