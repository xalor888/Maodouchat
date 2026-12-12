package com.maodouchat.ui.screen.ai

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.maodouchat.ai.agent.AiSettingsSync
import com.maodouchat.ai.agent.MaodouAgentService

/** AI 页进入顺序：先拉账号级设置（模型/采样/系统提示词），再初始化会话。 */
@Composable
internal fun AgentScreenBootstrap(context: Context) {
    LaunchedEffect(Unit) {
        AiSettingsSync.hydrate(context)
        runCatching { AiSettingsSync.pullAndApply(context) }
        MaodouAgentService.init(context)
    }
}
