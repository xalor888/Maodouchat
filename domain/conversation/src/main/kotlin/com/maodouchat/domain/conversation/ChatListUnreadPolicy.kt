package com.maodouchat.domain.conversation

/**
 * Merge server unread with local state so getChats cannot resurrect a badge the user
 * already cleared (open chat / emitChatRead) when mark-read is still in flight.
 */
object ChatListUnreadPolicy {

    /**
     * @param serverUnread unread from getChats
     * @param localUnread Room / previous UI unread (null if chat not cached)
     * @param isActiveChat user is currently viewing this conversation
     * @param localMarkedUnread user manually marked unread (must not be wiped by stale zero)
     * @param serverLastMessageTime server tail time
     * @param localLastMessageTime local tail time (0 if unknown)
     */
    fun mergeUnreadCount(
        serverUnread: Int,
        localUnread: Int?,
        isActiveChat: Boolean,
        localMarkedUnread: Boolean = false,
        serverLastMessageTime: Long = 0L,
        localLastMessageTime: Long = 0L
    ): Int {
        if (isActiveChat) return 0
        val server = serverUnread.coerceAtLeast(0)
        val local = localUnread?.coerceAtLeast(0)
        if (local == null) return server
        // Local already zero after open-chat/emitChatRead and server tail is not newer →
        // Keep zero so an in-flight read watermark cannot resurrect the badge.
        // Require localLastMessageTime > 0 so empty/stub local rows still accept server unread.
        if (local == 0 && !localMarkedUnread &&
            localLastMessageTime > 0L &&
            serverLastMessageTime <= localLastMessageTime
        ) {
            return 0
        }
        // Prefer the higher count when server is clearly ahead (new messages while offline).
        return maxOf(server, local)
    }

    /**
     * @param localSettingsUpdatedAt 本地乐观设置写入时刻；0 表示旧行没有时钟
     * @param serverSettingsUpdatedAt getChats 快照里的服务端设置更新时刻；0 表示服务端未提供
     */
    fun mergeMarkedUnread(
        serverMarked: Boolean,
        localMarked: Boolean?,
        isActiveChat: Boolean,
        localSettingsUpdatedAt: Long = 0L,
        serverSettingsUpdatedAt: Long = 0L,
    ): Boolean {
        if (isActiveChat) return false
        if (localMarked == null) return serverMarked
        if (!localMarked || serverMarked) return serverMarked
        // Optimistic toggle may not have reached the server yet. Keep the local true only
        // while its settings clock is not older than the server snapshot; otherwise another
        // device already cleared the manual mark and its newer state must win.
        if (localSettingsUpdatedAt == 0L && serverSettingsUpdatedAt == 0L) {
            // Legacy rows without either clock: stay conservative and keep the manual mark
            // instead of silently erasing a local intent we cannot order against the server.
            return true
        }
        return localSettingsUpdatedAt >= serverSettingsUpdatedAt
    }
}
