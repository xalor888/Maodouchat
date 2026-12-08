package com.maodouchat.ui.screen.ai

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect

/**
 * 轻量重组计数器：只统计所在 Composable 作用域的进入次数（含首次组合）。
 *
 * 用于量化列表滚动与流式输出时的重组次数，不引入额外依赖。
 */
internal class RecompositionCounter {
    var entries: Int = 0
        private set

    var commits: Int = 0
        private set

    val recompositions: Int
        get() = (entries - 1).coerceAtLeast(0)

    fun enter() {
        entries++
    }

    @Composable
    fun Track() {
        enter()
        SideEffect { commits++ }
    }

    fun reset() {
        entries = 0
        commits = 0
    }
}
