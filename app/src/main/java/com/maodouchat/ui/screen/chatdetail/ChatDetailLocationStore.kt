package com.maodouchat.ui.screen.chatdetail

/**
 * [ChatDetailViewModel] 的实时位置记账委托属性（原位搬移自 ChatDetailViewModel.kt）。
 * 通过同包扩展属性读写 `deps.liveLocationBookkeeping`，调用方无需修改 import 或调用方式。
 */
internal var ChatDetailViewModel.liveLocationJob
    get() = deps.liveLocationBookkeeping.liveLocationJob
    set(value) { deps.liveLocationBookkeeping.liveLocationJob = value }

internal var ChatDetailViewModel.liveLocationCancel
    get() = deps.liveLocationBookkeeping.liveLocationCancel
    set(value) { deps.liveLocationBookkeeping.liveLocationCancel = value }

internal val ChatDetailViewModel.liveLocationUpdateMutex
    get() = deps.liveLocationBookkeeping.liveLocationUpdateMutex

internal var ChatDetailViewModel.lastLiveLocationPayload
    get() = deps.liveLocationBookkeeping.lastLiveLocationPayload
    set(value) { deps.liveLocationBookkeeping.lastLiveLocationPayload = value }
