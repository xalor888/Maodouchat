package com.maodouchat.ai.agent

import android.content.Context

/** AI 账号本地数据清理入口：登出/换号只调这一处，避免 security 层逐个依赖 agent 簇。 */
object MaodouAgentAccountCleanup {
    fun clearForUser(context: Context, ownerUserId: String) {
        MaodouInboxHandledStore.clearForUser(context, ownerUserId)
        MaodouAgentApprovalPersistence.clearForUser(context, ownerUserId)
    }
}
