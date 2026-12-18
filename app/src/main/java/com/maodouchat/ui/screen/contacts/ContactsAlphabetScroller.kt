package com.maodouchat.ui.screen.contacts

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.distinctUntilChanged
import com.maodouchat.util.HapticGate
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun BoxScope.ContactsAlphabetOverlay(
    letters: List<String>,
    onLetterClick: (String) -> Unit
) {
    if (letters.isEmpty()) return
    AlphabetScroller(
        letters = letters,
        onLetterClick = onLetterClick,
        modifier = Modifier
            .align(Alignment.CenterEnd)
            .padding(
                top = MaodouDesign.Size.topBarHeight + MaodouDesign.Size.topBarCollapsedHeight + MaodouDesign.Spacing.lg,
                bottom = MaodouDesign.Size.bottomBarHeight + MaodouDesign.Spacing.xl,
                end = MaodouDesign.Spacing.tinyGap
            )
    )
}

@Composable
internal fun AlphabetScroller(
    letters: List<String>,
    onLetterClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val hasNonAlphaBucket = remember(letters) {
        letters.any { it.length != 1 || it[0] !in 'A'..'Z' }
    }
    val allLetters = remember(hasNonAlphaBucket) {
        ('A'..'Z').map { it.toString() } + if (hasNonAlphaBucket) listOf("#") else emptyList()
    }
    val activeBuckets = remember(letters) {
        letters.mapTo(hashSetOf()) { key ->
            if (key.length == 1 && key[0] in 'A'..'Z') key else "#"
        }
    }
    val latestActiveBuckets by rememberUpdatedState(activeBuckets)
    val latestOnLetterClick by rememberUpdatedState(onLetterClick)

    var activeLetter by remember { mutableStateOf<String?>(null) }
    val haptic = LocalHapticFeedback.current
    val hapticContext = LocalContext.current

    fun selectBucketAt(y: Float, heightPx: Int) {
        if (heightPx <= 0) return
        val itemHeight = heightPx.toFloat() / allLetters.size
        val index = (y / itemHeight).toInt().coerceIn(0, allLetters.lastIndex)
        val bucket = allLetters[index]
        if (bucket in latestActiveBuckets && bucket != activeLetter) {
            activeLetter = bucket
            HapticGate.perform(hapticContext, haptic, HapticFeedbackType.TextHandleMove)
            latestOnLetterClick(bucket)
        }
    }

    Box(
        modifier = modifier
            .width(MaodouDesign.Size.iconMedium)
            .fillMaxHeight()
            .background(
                color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.92f),
                shape = RoundedCornerShape(MaodouDesign.Radius.control)
            )
    ) {
        val bubbleScale = animateFloatAsState(
            targetValue = if (activeLetter != null) 1f else 0f,
            animationSpec = spring(dampingRatio = 0.65f, stiffness = 500f),
            label = "letterBubbleScale"
        )
        // 结构开关只在气泡弹簧跨 0.01 阈值时翻转；连续缩放只在 graphicsLayer 里读。
        var bubbleVisible by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            snapshotFlow { bubbleScale.value > 0.01f }
                .distinctUntilChanged()
                .collect { bubbleVisible = it }
        }
        if (bubbleVisible) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                shadowElevation = MaodouDesign.Elevation.floating,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .offset(x = -MaodouDesign.Size.composerButton)
                    .size(MaodouDesign.Size.controlTile)
                    .graphicsLayer {
                        val scale = bubbleScale.value
                        scaleX = scale
                        scaleY = scale
                        alpha = scale
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = activeLetter ?: "",
                        color = MaterialTheme.colorScheme.onPrimary,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceEvenly,
            modifier = Modifier
                .fillMaxHeight()
                .width(MaodouDesign.Size.iconMedium)
                .padding(vertical = MaodouDesign.Spacing.tinyGap)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onPress = { offset ->
                            selectBucketAt(offset.y, size.height)
                            tryAwaitRelease()
                            activeLetter = null
                        }
                    )
                }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = { offset -> selectBucketAt(offset.y, size.height) },
                        onDragEnd = { activeLetter = null },
                        onDragCancel = { activeLetter = null }
                    ) { change, _ ->
                        change.consume()
                        selectBucketAt(change.position.y, size.height)
                    }
                }
        ) {
            allLetters.forEach { bucket ->
                val isSelected = bucket == activeLetter
                val isEnabled = bucket in activeBuckets
                val textColor = when {
                    isSelected -> MaterialTheme.colorScheme.primary
                    isEnabled -> MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                    else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
                }
                Text(
                    text = bucket,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = if (isSelected) 12.sp else 10.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = textColor,
                    modifier = Modifier.padding(vertical = MaodouDesign.Spacing.halfDp)
                )
            }
        }
    }
}
