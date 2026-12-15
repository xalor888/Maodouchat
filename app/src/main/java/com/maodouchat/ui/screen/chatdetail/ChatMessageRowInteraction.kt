package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import com.maodouchat.core.model.Message
import com.maodouchat.domain.conversation.shouldTriggerSwipeReply
import com.maodouchat.domain.messaging.MessageSwipeReplyPolicy
import com.maodouchat.ui.component.BubbleGroupPosition
import com.maodouchat.ui.component.bubbleVerticalPaddingFor

/**
 * 气泡行的手势/无障碍 modifier：左滑回复、双击表情、长按菜单、选中切换。
 *
 * 从 `ChatMessageRow` 抽出（热点文件先拆再改）；手势与无障碍行为保持原样。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
@androidx.compose.runtime.NonRestartableComposable
internal fun Modifier.rememberChatBubbleModifier(
    message: Message,
    selectionMode: Boolean,
    gestureEligible: Boolean,
    groupPosition: BubbleGroupPosition,
    swipeOffsetPx: MutableFloatState,
    swipeFeedbackUsed: MutableState<Boolean>,
    crossedReplyThreshold: MutableState<Boolean>,
    replyThresholdPx: Float,
    maxSwipePx: Float,
    hapticContext: Context,
    haptic: HapticFeedback,
    replyActionLabel: String,
    reactActionLabel: String,
    selectActionLabel: String,
    onReply: (Message) -> Unit,
    onQuickReaction: (Message) -> Unit,
    onToggleSelection: (Message) -> Unit,
    onLongPress: (Message) -> Unit,
): Modifier = remember(message.id, selectionMode, gestureEligible, replyThresholdPx, maxSwipePx, groupPosition) {
    val verticalPadding = bubbleVerticalPaddingFor(groupPosition)
    this
        .pointerInput(message.id, selectionMode, gestureEligible) {
            if (gestureEligible && !selectionMode) {
                detectHorizontalDragGestures(
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        swipeFeedbackUsed.value = true
                        swipeOffsetPx.floatValue = MessageSwipeReplyPolicy.clampSwipeOffset(
                            swipeOffsetPx.floatValue + dragAmount,
                            maxSwipePx,
                        )
                        val crossed = shouldTriggerSwipeReply(swipeOffsetPx.floatValue, replyThresholdPx)
                        if (crossed && !crossedReplyThreshold.value) {
                            com.maodouchat.util.HapticGate.perform(hapticContext, haptic, HapticFeedbackType.TextHandleMove)
                        }
                        crossedReplyThreshold.value = crossed
                    },
                    onDragCancel = {
                        swipeOffsetPx.floatValue = 0f
                        crossedReplyThreshold.value = false
                    },
                    onDragEnd = {
                        if (shouldTriggerSwipeReply(swipeOffsetPx.floatValue, replyThresholdPx)) {
                            com.maodouchat.util.HapticGate.perform(hapticContext, haptic, HapticFeedbackType.LongPress)
                            onReply(message)
                        }
                        swipeOffsetPx.floatValue = 0f
                        crossedReplyThreshold.value = false
                    }
                )
            }
        }
        // Murexide：组内 0dp、跨组上下各 2dp（相邻两条合 4dp）。
        .padding(top = verticalPadding.top, bottom = verticalPadding.bottom)
        .semantics {
            customActions = buildList {
                if (gestureEligible) {
                    add(CustomAccessibilityAction(replyActionLabel) { onReply(message); true })
                    add(CustomAccessibilityAction(reactActionLabel) { onQuickReaction(message); true })
                }
                add(CustomAccessibilityAction(selectActionLabel) { onToggleSelection(message); true })
            }
        }
        .combinedClickable(
            onClick = { if (selectionMode) onToggleSelection(message) },
            onDoubleClick = if (gestureEligible && !selectionMode) {
                { onQuickReaction(message) }
            } else null,
            onLongClick = {
                if (selectionMode) onToggleSelection(message) else onLongPress(message)
            }
        )
}
