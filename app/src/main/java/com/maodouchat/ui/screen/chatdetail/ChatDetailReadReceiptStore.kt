package com.maodouchat.ui.screen.chatdetail

/**
 * [ChatDetailViewModel] 的已读回执/阅读进度记账委托属性（原位搬移自 ChatDetailViewModel.kt）。
 * 通过同包扩展属性读写 `deps.readReceiptBookkeeping`，保持原有可见性不变。
 */
private var ChatDetailViewModel.lastMessagesSeen
    get() = deps.readReceiptBookkeeping.lastMessagesSeen
    set(value) { deps.readReceiptBookkeeping.lastMessagesSeen = value }
