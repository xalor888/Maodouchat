package com.maodouchat.ui.navigation

/**
 * P0-12：来电页的 BackHandler、断线延迟返回、挂断按钮可能在同一帧竞争 pop。
 * NavController.popBackStack() 不是幂等的，二次 pop 会把来电页下面的页面也弹掉；
 * 这里保证本次路由生命周期只执行一次退出。
 */
internal class IncomingCallExitGuard {
    private var exited = false

    fun exit(block: () -> Unit) {
        if (exited) return
        exited = true
        block()
    }
}
