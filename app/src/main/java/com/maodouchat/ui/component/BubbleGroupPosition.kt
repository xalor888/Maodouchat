package com.maodouchat.ui.component

import androidx.compose.ui.unit.Dp
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 气泡在连发组里的位置。
 *
 * 放在 component 层（而不是 chatdetail）是因为文本/媒体/语音/文件/贴纸五种气泡都要读；
 * 由聊天详情行计算后经 [LocalBubbleGroupPosition] 下发，避免 component 反向依赖 screen。
 */
data class BubbleGroupPosition(
    val isFirstInGroup: Boolean,
    val isLastInGroup: Boolean,
) {
    val isSingle = isFirstInGroup && isLastInGroup

    companion object {
        /** 预览、单条消息或非时间线调用点：四角都保持大圆角。 */
        val Solo = BubbleGroupPosition(isFirstInGroup = true, isLastInGroup = true)
    }
}

/** 气泡行的上下留白：组内 0dp，组首/组尾各 2dp（跨组相邻两条合 4dp）。 */
internal data class BubbleVerticalPadding(val top: Dp, val bottom: Dp)

internal fun bubbleVerticalPaddingFor(groupPosition: BubbleGroupPosition): BubbleVerticalPadding =
    BubbleVerticalPadding(
        top = if (groupPosition.isFirstInGroup) MaodouDesign.Spacing.xxs else MaodouDesign.Elevation.none,
        bottom = if (groupPosition.isLastInGroup) MaodouDesign.Spacing.xxs else MaodouDesign.Elevation.none,
    )
