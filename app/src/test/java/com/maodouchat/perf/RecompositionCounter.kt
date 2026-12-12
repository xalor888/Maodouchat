package com.maodouchat.perf

import androidx.compose.runtime.ExperimentalComposeRuntimeApi
import androidx.compose.runtime.RecomposeScope
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.tooling.CompositionObserver
import androidx.compose.runtime.tooling.CompositionObserverHandle
import androidx.compose.runtime.tooling.CompositionRegistrationObserver
import androidx.compose.runtime.tooling.ObservableComposition
import androidx.compose.runtime.tooling.observe
import androidx.compose.ui.test.junit4.ComposeTestRule
import java.util.concurrent.atomic.AtomicInteger

/**
 * GPU 无关的重组计数器：直接读 Compose 自己的 `CompositionObserver` 回调。
 *
 * 为什么需要它：`dumpsys gfxinfo` 量的是「帧有没有在 16ms 内画完」，受 GPU 后端和宿主机
 * 负载支配。`emulator-5558` 用 SwiftShader 软件 GL 时，连静态设置页都 99% janky，
 * 数字没有分辨力（见 `docs/render-performance.md` §4）。这里换一个不受 GPU 影响的指标：
 * 一段组合体在给定状态变化下实际重新进入多少个 `RecomposeScope`。
 *
 * 口径（来自 `androidx.compose.runtime.tooling.CompositionObserver` 的契约）：
 * - `scopeEnters`：`onScopeEnter` 次数。状态变化触发的重组、父级参数变化引起的子级重组，
 *   都会让对应 scope 重新进入，所以它衡量的是「这次改动让多少 composable 真的重跑了」。
 * - `invalidations`：`onScopeInvalidated` 次数。被标脏但（因跳过）没有真正重跑的 scope
 *   也会记一次，用来区分「标脏」与「实跑」。
 * - `compositions`：`onBeginComposition` 次数，即真正开始了多少次组合（含首次）。
 *
 * 用法：
 * ```
 * val counter = RecompositionCounter()
 * compose.setContent { ... }
 * compose.waitForIdle()
 * counter.attach(compose)     // 必须在 setContent 之后：需要 Recomposer 已注册
 * counter.reset()
 * // ... 触发状态变化
 * compose.waitForIdle()
 * val enters = counter.scopeEnters
 * counter.close()
 * ```
 */
@OptIn(ExperimentalComposeRuntimeApi::class)
internal class RecompositionCounter : AutoCloseable {

    private val enterCount = AtomicInteger()
    private val invalidateCount = AtomicInteger()
    private val compositionCount = AtomicInteger()

    private var registrationHandle: CompositionObserverHandle? = null
    private val compositionHandles = mutableListOf<CompositionObserverHandle>()

    /**
     * 只统计这些 scope（默认全部）。用于「场景里还有别的会重组的节点（LazyColumn 新行）
     * 时，单独量某个探针节点的重组」——例如把探针 scope 用 `currentRecomposeScope` 捕获。
     */
    var scopeFilter: ((RecomposeScope) -> Boolean)? = null

    /** 重新进入的 `RecomposeScope` 次数（= 实际重跑的 composable 数量）。 */
    val scopeEnters: Int get() = enterCount.get()

    /** 被标脏的 `RecomposeScope` 次数（含被跳过、没有重跑的那些）。 */
    val invalidations: Int get() = invalidateCount.get()

    /** 开始的组合次数（含首次组合）。 */
    val compositions: Int get() = compositionCount.get()

    private val observer = object : CompositionObserver {
        override fun onBeginComposition(composition: ObservableComposition) {
            compositionCount.incrementAndGet()
        }

        override fun onScopeEnter(scope: RecomposeScope) {
            if (scopeFilter?.invoke(scope) == false) return
            enterCount.incrementAndGet()
        }

        override fun onReadInScope(scope: RecomposeScope, value: Any) = Unit

        override fun onScopeExit(scope: RecomposeScope) = Unit

        override fun onEndComposition(composition: ObservableComposition) = Unit

        override fun onScopeInvalidated(scope: RecomposeScope, value: Any?) {
            if (scopeFilter?.invoke(scope) == false) return
            invalidateCount.incrementAndGet()
        }

        override fun onScopeDisposed(scope: RecomposeScope) = Unit
    }

    private val registrationObserver = object : CompositionRegistrationObserver {
        override fun onCompositionRegistered(composition: ObservableComposition) {
            composition.setObserver(observer)?.let { compositionHandles += it }
        }

        override fun onCompositionUnregistered(composition: ObservableComposition) = Unit
    }

    /**
     * 挂到当前测试的 Recomposer 上。必须在 `setContent` 之后调用：Recomposer 是在首次
     * 组合时才注册进 `Recomposer.runningRecomposers` 的。
     */
    fun attach(compose: ComposeTestRule) {
        val info = Recomposer.runningRecomposers.value.firstOrNull()
            ?: error("没有正在运行的 Recomposer：先 compose.setContent{…} 并 waitForIdle()")
        registrationHandle = info.observe(registrationObserver)
    }

    /** 归零，用于只统计某一段状态变化的窗口。 */
    fun reset() {
        enterCount.set(0)
        invalidateCount.set(0)
        compositionCount.set(0)
    }

    override fun close() {
        registrationHandle?.dispose()
        registrationHandle = null
        compositionHandles.forEach { it.dispose() }
        compositionHandles.clear()
    }
}
