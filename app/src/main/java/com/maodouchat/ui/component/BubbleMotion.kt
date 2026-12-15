package com.maodouchat.ui.component

import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf

/**
 * 列表级气泡动效的**单一驱动**。
 *
 * 改前 `MessageStatusIcon` / `StickerBubble` / 位置气泡 / 语音转写各自持有一份
 * `animateFloatAsState` / `rememberInfiniteTransition`，一行气泡动一次就多一份逐帧
 * 动画状态；滚动时每个可见行都在跑自己的动画，正是主人点名的「动画卡顿」。
 *
 * 现在改为：整个聊天列表只创建一个 [BubbleMotionState]（一条 infinite transition），
 * 所有气泡通过 [LocalBubbleMotion] 读同一个 [sendingPulse]，且只在 `graphicsLayer`
 * 的**绘制阶段**读值——组合期一次都不读，滚动的行不会因为动画状态而重组。
 *
 * 贴纸入场复用行级已有的单一入场 `Animatable`（由行传入 `entryProgress` lambda），
 * 不再为每个贴纸新建 `animateFloatAsState`。
 */
@Stable
class BubbleMotionState(
    /** 发送中脉冲 0..1 往返（列表级唯一一条 infinite transition）。 */
    val sendingPulse: State<Float>,
)

/** 聊天时间线提供的列表级动效驱动；预览/单行调用点没有时退回静态值。 */
internal val LocalBubbleMotion = compositionLocalOf<BubbleMotionState?> { null }
