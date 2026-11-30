package com.maodouchat.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * D4：会话列表「+ → 开始建群 / 新建频道」的语义是「切到联系人 Tab **并**打开对应对话框」。
 * 原来只做了前半步，用户被丢在联系人列表里还得自己再找入口。
 *
 * 这里放一个一次性意图槽：会话列表写入，联系人页消费后立刻清空（否则每次回到 Tab 都会重弹）。
 * 用 Compose 快照状态而非 Flow：联系人页在 pager 里会被预组合，快照状态能保证它在
 * 首帧就看到迟到的意图。
 */
object ContactsCreateIntent {

    enum class Kind { NEW_GROUP, NEW_CHANNEL }

    var pending by mutableStateOf<Kind?>(null)
        private set

    fun request(kind: Kind) {
        pending = kind
    }

    /** 取走待处理意图（取即清空）；null 表示没有。 */
    fun consume(): Kind? = pending.also { pending = null }
}
