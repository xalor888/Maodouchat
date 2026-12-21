package com.maodouchat.core.realtime

/**
 * 本地统一同步游标（`user_pts`）存储端口。
 *
 * 实现必须保证 [write] 单调只增：写入小于等于当前值或负数时不得回退。
 */
interface SyncCursorStore {
    fun read(): Long
    fun write(pts: Long)
}
