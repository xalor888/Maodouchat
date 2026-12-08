package com.maodouchat.ai.agent

import android.content.Context
import androidx.compose.runtime.mutableStateOf

/**
 * AI 收件箱入口：把「未读摘要」与「@我 / 问题 / 时间约定」收在同一个面板里，
 * 避免 AI 页出现两个并列入口。两个页签共用 [AgentInboxReads] 的范围、预算与审计。
 */
object MaodouAiInbox {

    enum class Tab { DIGEST, EXTRACT }

    data class UiState(
        val open: Boolean = false,
        val tab: Tab = Tab.DIGEST,
    )

    val state = mutableStateOf(UiState())

    fun open(context: Context, tab: Tab = Tab.DIGEST) {
        state.value = UiState(open = true, tab = tab)
        load(context, tab)
    }

    fun select(context: Context, tab: Tab) {
        if (!state.value.open) return
        state.value = state.value.copy(tab = tab)
        load(context, tab)
    }

    fun close() {
        state.value = UiState()
        MaodouUnreadDigest.close()
        MaodouInboxExtract.close()
    }

    fun toggleHandled(context: Context, key: String) {
        MaodouInboxExtract.toggleHandled(context, key)
    }

    private fun load(context: Context, tab: Tab) {
        when (tab) {
            Tab.DIGEST -> {
                if (MaodouUnreadDigest.state.value is MaodouUnreadDigest.State.Idle) {
                    MaodouUnreadDigest.open(context)
                }
            }
            Tab.EXTRACT -> {
                if (MaodouInboxExtract.state.value is MaodouInboxExtract.State.Idle) {
                    MaodouInboxExtract.open(context)
                }
            }
        }
    }
}
