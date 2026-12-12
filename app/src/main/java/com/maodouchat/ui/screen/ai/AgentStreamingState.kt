package com.maodouchat.ui.screen.ai

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import com.maodouchat.ai.agent.MaodouAgentService
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * 只订阅「是否在流式」这一个布尔，流式 token 每帧变化也不让宿主重组。
 *
 * 不能用 `derivedStateOf`：本仓 compose-runtime 1.11.1 里它在依赖每次写入时都会
 * 让读者失效（不管布尔值是否变化），于是每个 token 仍然重组整屏。这里用
 * `snapshotFlow` + 普通 state：值不变就不写、不重组；流式气泡自己再去读文本。
 */
@Composable
internal fun rememberStreamingActive(): Boolean {
    val active = remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        snapshotFlow { MaodouAgentService.streamingText.value.isNotBlank() }
            .distinctUntilChanged()
            .collect { active.value = it }
    }
    return active.value
}
