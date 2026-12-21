package com.maodouchat.domain.conversation


object NotificationTargetReplayPolicy {

    /**
     * PublicProfile / GroupInvite 在登录前到达时 owner 可能为空，
     * 登录后不得因 owner 校验丢弃（与 MainActivity 历史语义一致）。
     */
    fun bypassesOwnerCheck(target: NotificationTarget): Boolean =
        target is NotificationTarget.PublicProfile ||
            target is NotificationTarget.PublicChannel ||
            target is NotificationTarget.GroupInvite

    fun evaluate(
        target: NotificationTarget,
        isLoggedIn: Boolean,
        currentRoute: String?,
        loginRoute: String,
        liveSessionGeneration: Long,
        liveUserId: String?,
    ): NotificationTargetReplayDecision {
        if (target.sessionGeneration != liveSessionGeneration) {
            return NotificationTargetReplayDecision.Drop
        }

        val navReady = isLoggedIn &&
            currentRoute != null &&
            currentRoute != loginRoute
        // 空 owner 表示「登录前入队的 pending 深链」：登录前不知道归属账号，
        // 登录后由当前账号回放，不能按 owner 不匹配丢弃（通知目标始终带非空 owner）。
        val ownerKnown = target.ownerUserId.isNotBlank()

        if (!navReady) {
            if (!bypassesOwnerCheck(target) && ownerKnown) {
                val uid = liveUserId?.takeIf(String::isNotBlank)
                if (uid != null && target.ownerUserId != uid) {
                    return NotificationTargetReplayDecision.Drop
                }
            }
            return NotificationTargetReplayDecision.ContinueWaiting
        }

        if (!bypassesOwnerCheck(target) && ownerKnown && target.ownerUserId != liveUserId) {
            return NotificationTargetReplayDecision.Drop
        }
        return NotificationTargetReplayDecision.Navigate
    }
}
