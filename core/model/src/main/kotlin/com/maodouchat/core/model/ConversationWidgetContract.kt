package com.maodouchat.core.model

/**
 * B5 主屏小组件 · 组件间契约（intent 协议 / extras / 常量）。
 *
 * 所有 PendingIntent 一律 FLAG_IMMUTABLE | FLAG_UPDATE_CURRENT，并按
 * (widgetId, rowIndex) 派生 requestCode + data URI，保证跨会话不串目标。
 */
object ConversationWidgetContract {

    // ---- 广播 action ----
    const val ACTION_SYNC_TICK = "com.maodouchat.widget.SYNC_TICK"           // AlarmManager 周期同步
    const val ACTION_REPLY_SENT = "com.maodouchat.widget.REPLY_SENT"         // 快捷回复（含 RemoteInput 结果）
    const val ACTION_MARK_READ = "com.maodouchat.widget.MARK_READ"           // 标记已读
    const val ACTION_OPEN_CHAT = "com.maodouchat.widget.OPEN_CHAT"           // 打开会话（行点击）
    const val ACTION_TOGGLE_BALL = "com.maodouchat.widget.TOGGLE_BALL"       // 切换悬浮球（设置项 action，不用于系统广播）

    // ---- RemoteInput 键 ----
    const val EXTRA_REPLY_TEXT = "maodouchat_widget_reply_text"

    // ---- extras ----
    const val EXTRA_WIDGET_ID = "maodouchat_widget_id"
    const val EXTRA_CHAT_ID = "maodouchat_widget_chat_id"
    const val EXTRA_OWNER_USER_ID = "maodouchat_widget_owner_user_id"

    /**
     * 行点击等「可拉起界面」动作的**不可伪造凭据**。
     *
     * 为什么需要：`ConversationWidgetProvider` 是 `exported=false`，本身是一道系统级门；
     * 但实测（API 36，`ConversationWidgetProviderInstrumentedTest`）**shell uid 的显式广播
     * 仍能送达**并拉起 MainActivity。同时 `getSentFromUid()` 只在发送方
     * `setShareIdentityEnabled(true)` 时才给真实 uid，未 opt-in 时返回 -1，
     * 于是"按 uid 判来源"天然是 **fail-open** 的。
     * 所以再加一道**与 uid 无关**的门：由本应用随机生成、存在私有 prefs 里的 token，
     * 外部发送者猜不到，也就伪造不出能拉起界面的广播。
     */
    const val EXTRA_INTENT_TOKEN = "maodouchat_widget_intent_token"

    // ---- 上限 ----
    const val MAX_ROWS = 4          // 标准布局最多显示行数
    const val MAX_ROWS_COMPACT = 3  // 紧凑布局最多显示行数
    const val MAX_CONFIG_CHATS = 6  // 配置中最多钉住的会话数
    const val MAX_REPLY_LENGTH = 2000

    // ---- 持久化 ----
    const val PREFS = "conversation_widget"
    const val KEY_ENABLED = "enabled"
    const val KEY_SYNC_PERIOD_MIN = 30L
    const val PUSH_WINDOW_MS = 2500L   // 去抖窗口：同进程内重复请求合并

    /** 行操作 PendingIntent 的唯一 requestCode（widgetId 前缀 + 行号） */
    fun rowRequestCode(widgetId: Int, rowIndex: Int, salt: Int): Int =
        widgetId * 1000 + rowIndex * 10 + salt

    /** 行操作 data URI，保证不同 (widgetId, row) 的 PendingIntent 身份互异 */
    fun rowDataUri(kind: String, widgetId: Int, rowIndex: Int): String =
        "maodouchat-widget://$kind/$widgetId/$rowIndex"
}
