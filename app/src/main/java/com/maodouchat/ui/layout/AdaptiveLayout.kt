package com.maodouchat.ui.layout

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.compose.material3.MaterialTheme

/**
 * B5 平板双栏布局（AdaptiveLayout）。
 *
 * - 窗口宽度落进 [WindowWidthClass.Expanded] 档时启用左右双栏：
 *   左 = [listPane]，右 = [detailPane]；
 * - 否则回退为 [narrowContent]（单栏，由调用方决定显示列表还是详情）；
 * - 分隔条可拖拽调节左栏宽度（手势优化：拖动即时更新、双击重置默认、边界夹持），
 *   宽度比例持久化到 SharedPreferences（设备级偏好，不随账号切换）。
 *
 * 宽度分级见 [WindowWidthClass]：断点与主容器共用，手机横屏不会误开双栏。
 */

object AdaptiveLayoutConstants {
    /** 进入双栏的最小宽度 */
    const val TWO_PANE_MIN_WIDTH_DP = WindowWidthClassThresholds.EXPANDED_MIN_WIDTH_DP

    const val MIN_LIST_FRACTION = 0.28f
    const val MAX_LIST_FRACTION = 0.50f
    const val DEFAULT_LIST_FRACTION = 0.32f

    const val DIVIDER_WIDTH_DP = 4

    private const val PREFS = "adaptive_layout"
    private const val KEY_FRACTION = "list_fraction"

    internal fun savedFraction(context: Context): Float {
        return runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getFloat(KEY_FRACTION, DEFAULT_LIST_FRACTION)
        }.getOrDefault(DEFAULT_LIST_FRACTION).coerceIn(MIN_LIST_FRACTION, MAX_LIST_FRACTION)
    }

    internal fun saveFraction(context: Context, fraction: Float) {
        runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit {
                putFloat(KEY_FRACTION, fraction.coerceIn(MIN_LIST_FRACTION, MAX_LIST_FRACTION))
            }
        }
    }
}

/** 双栏状态（含可持久化的左栏宽度比例） */
class AdaptiveLayoutState internal constructor(
    val isTwoPane: Boolean,
    private val fractionState: androidx.compose.runtime.MutableFloatState,
    val onListPaneFractionChange: (Float) -> Unit,
    val onResetFraction: () -> Unit,
) {
    /**
     * 左栏宽度比例。
     *
     * 实时读快照状态（而不是构造时冻结一个数值）——拖拽分隔条时
     * `fractionState` 变化会触发重组，双栏宽度才会跟着动。
     */
    val listPaneFraction: Float
        get() = fractionState.floatValue.coerceIn(
            AdaptiveLayoutConstants.MIN_LIST_FRACTION,
            AdaptiveLayoutConstants.MAX_LIST_FRACTION,
        )
}

/**
 * 依据当前窗口宽度判定是否启用双栏。
 *
 * 断点与宽度分级同源（Expanded 档 ≥ 840dp）；手机横屏被「又宽又矮」的降级规则
 * 排除在外，所以手机横屏不会误开双栏。
 */
fun isTwoPaneEligible(configuration: android.content.res.Configuration): Boolean =
    effectiveWindowWidthClass(
        widthDp = configuration.screenWidthDp,
        heightDp = configuration.screenHeightDp,
    ).supportsTwoPane

@Composable
fun rememberAdaptiveLayoutState(): AdaptiveLayoutState {
    val configuration = LocalConfiguration.current
    return rememberAdaptiveLayoutState(isTwoPane = isTwoPaneEligible(configuration))
}

/**
 * 记住双栏状态。
 *
 * @param isTwoPane 由调用方按宽度分级决定（MainContainer 用 `WindowWidthClass` 驱动）。
 */
@Composable
fun rememberAdaptiveLayoutState(isTwoPane: Boolean): AdaptiveLayoutState {
    val context = LocalContext.current
    val fractionState = rememberSaveable {
        mutableFloatStateOf(AdaptiveLayoutConstants.savedFraction(context))
    }

    fun clamp(f: Float): Float = f.coerceIn(
        AdaptiveLayoutConstants.MIN_LIST_FRACTION,
        AdaptiveLayoutConstants.MAX_LIST_FRACTION,
    )

    return remember(isTwoPane, fractionState) {
        AdaptiveLayoutState(
            isTwoPane = isTwoPane,
            fractionState = fractionState,
            onListPaneFractionChange = { f ->
                val c = clamp(f)
                fractionState.floatValue = c
                AdaptiveLayoutConstants.saveFraction(context, c)
            },
            onResetFraction = {
                fractionState.floatValue = AdaptiveLayoutConstants.DEFAULT_LIST_FRACTION
                AdaptiveLayoutConstants.saveFraction(context, AdaptiveLayoutConstants.DEFAULT_LIST_FRACTION)
            },
        )
    }
}

/**
 * 双栏布局主体。
 *
 * @param narrowContent 窄屏时渲染的内容（由调用方选择列表/详情）
 * @param listPane 左栏（列表）
 * @param detailPane 右栏（详情）
 */
@Composable
fun AdaptiveLayout(
    state: AdaptiveLayoutState,
    modifier: Modifier = Modifier,
    narrowContent: @Composable () -> Unit = {},
    listPane: @Composable () -> Unit,
    detailPane: @Composable () -> Unit,
) {
    if (!state.isTwoPane) {
        narrowContent()
        return
    }
    val fraction = state.listPaneFraction
    // 双栏整行宽度：拖拽分隔条时用它换算左栏比例。
    // （分隔条本身只有 4dp 宽，拿它当分母会让拖拽一动就顶到边界。）
    var rowWidthPx by remember { mutableIntStateOf(0) }
    Row(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { rowWidthPx = it.width },
    ) {
        Box(
            modifier = Modifier
                .weight(fraction)
                .fillMaxHeight()
        ) {
            listPane()
        }
        AdaptiveDivider(
            fractionProvider = { state.listPaneFraction },
            rowWidthPx = rowWidthPx,
            onFractionChange = state.onListPaneFractionChange,
            onReset = state.onResetFraction,
        )
        Box(
            modifier = Modifier
                .weight(1f - fraction)
                .fillMaxHeight()
        ) {
            detailPane()
        }
    }
}

/**
 * 拖拽分隔条后的左栏比例（纯函数，便于单测）。
 *
 * @param currentFraction 当前左栏比例
 * @param dragPx 本次拖动的水平位移（像素，向右为正）
 * @param rowWidthPx 双栏整行宽度（像素）
 */
fun fractionAfterDrag(currentFraction: Float, dragPx: Float, rowWidthPx: Int): Float {
    if (rowWidthPx <= 0) return currentFraction
    val next = currentFraction + dragPx / rowWidthPx
    return next.coerceIn(
        AdaptiveLayoutConstants.MIN_LIST_FRACTION,
        AdaptiveLayoutConstants.MAX_LIST_FRACTION,
    )
}

/** 可拖拽分隔条：拖动调宽、双击重置默认宽度 */
@Composable
private fun AdaptiveDivider(
    fractionProvider: () -> Float,
    rowWidthPx: Int,
    onFractionChange: (Float) -> Unit,
    onReset: () -> Unit,
) {
    val dividerWidth = AdaptiveLayoutConstants.DIVIDER_WIDTH_DP.dp
    val min = AdaptiveLayoutConstants.MIN_LIST_FRACTION
    val max = AdaptiveLayoutConstants.MAX_LIST_FRACTION
    Box(
        modifier = Modifier
            .width(dividerWidth)
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.outlineVariant)
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onReset() })
            }
            .pointerInput(rowWidthPx) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    // 比例按**整行宽度**换算：分隔条自己只有 4dp 宽，
                    // 拿它当分母会让左栏一动就被夹到边界。
                    onFractionChange(
                        fractionAfterDrag(
                            currentFraction = fractionProvider(),
                            dragPx = dragAmount.x,
                            rowWidthPx = rowWidthPx,
                        ),
                    )
                }
            }
    )
}
