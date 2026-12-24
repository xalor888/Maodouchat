package com.maodouchat.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import android.widget.RemoteViews
import androidx.core.content.edit
import androidx.core.net.toUri
import com.maodouchat.MaodouchatApp
import com.maodouchat.R
import com.maodouchat.core.model.ConversationWidgetContract
import com.maodouchat.data.repository.ChatRepository
import com.maodouchat.domain.conversation.WidgetChatInput
import com.maodouchat.domain.conversation.WidgetConfig
import com.maodouchat.domain.conversation.WidgetConfigJsonPolicy
import com.maodouchat.domain.conversation.WidgetRow
import com.maodouchat.domain.conversation.WidgetRowLabels
import com.maodouchat.domain.conversation.WidgetSnapshot
import com.maodouchat.domain.conversation.buildWidgetRows
import com.maodouchat.domain.messaging.ConversationPrivacyPolicy
import com.maodouchat.domain.messaging.PrivacyAction
import com.maodouchat.network.TokenManager
import com.maodouchat.security.AppLockManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * B5 主屏小组件 · 数据提供者与 RemoteViews 渲染。
 *
 * - 配置（钉住的会话 / 未读角标 / 紧凑）与快照（已脱敏）以 JSON 存 SharedPreferences；
 * - 快照在 IO 线程加载并完成脱敏：密聊会话直接剔除；App 锁开启时标题替换为应用名、
 *   预览替换为通用加密文案、未读角标隐藏；会话 PIN 锁行替换为「已锁定会话」；
 * - 更新由 ConversationWidgetSyncService（AlarmManager 周期）与
 *   requestPushUpdate（去抖后 startService）驱动。
 */
object ConversationWidgetData {
    /** 行点击凭据：首次生成后存私有 prefs，**只有本应用进程能读到**（外部广播伪造不出来）。 */
    fun intentToken(context: android.content.Context): String {
        val prefs = context.getSharedPreferences("conversation_widget", android.content.Context.MODE_PRIVATE)
        prefs.getString(KEY_INTENT_TOKEN, null)?.let { return it }
        val token = java.util.UUID.randomUUID().toString()
        prefs.edit().putString(KEY_INTENT_TOKEN, token).apply()
        return token
    }

    private const val KEY_INTENT_TOKEN = "intent_token"



    // ---- 配置读写 ----
    fun widgetConfig(context: Context, widgetId: Int): WidgetConfig {
        val json = prefs(context).getString(configKey(widgetId), null) ?: return WidgetConfig()
        return WidgetConfigJsonPolicy.decodeConfig(json)
    }

    fun saveConfig(context: Context, widgetId: Int, config: WidgetConfig) {
        // 保存配置即置「已配置」标记，onUpdate 不再无条件抹掉既有实例配置
        prefs(context).edit {
            putString(configKey(widgetId), WidgetConfigJsonPolicy.encodeConfig(config))
            putBoolean(configuredKey(widgetId), true)
        }
    }

    /** 该实例是否已由配置页保存过配置（未配置 = 全新实例，onUpdate 可清理）。 */
    fun isConfigured(context: Context, widgetId: Int): Boolean =
        prefs(context).getBoolean(configuredKey(widgetId), false)

    fun removeWidget(context: Context, widgetId: Int) {
        prefs(context).edit {
            remove(configKey(widgetId))
            remove(configuredKey(widgetId))
        }
    }

    fun allWidgetIds(context: Context): List<Int> =
        AppWidgetManager.getInstance(context).getAppWidgetIds(
            android.content.ComponentName(context, ConversationWidgetProvider::class.java)
        ).toList()

    // ---- 快照加载（IO，含脱敏） ----
    suspend fun loadSnapshot(context: Context, config: WidgetConfig): WidgetSnapshot {
        val tokenManager = TokenManager.getInstance(context)
        val ownerUserId = tokenManager.getUserId().orEmpty()
        val token = tokenManager.getToken()
        if (com.maodouchat.security.SecureSessionManager.isPurgeInProgress() ||
            ownerUserId.isBlank() || token.isNullOrBlank() ||
            !com.maodouchat.security.BackgroundSessionGate.mayContinue(ownerUserId, token, ownerUserId)
        ) {
            return WidgetSnapshot(rows = emptyList(), totalUnread = 0, ownerUserId = "", signedOut = true, updatedAt = System.currentTimeMillis())
        }
        return withContext(Dispatchers.IO) {
            try {
                val app = context.applicationContext as? MaodouchatApp
                    ?: return@withContext WidgetSnapshot(emptyList(), 0, ownerUserId, false, System.currentTimeMillis())
                val chatRepo = ChatRepository(app.database.chatDao(), app.database.userDao())
                val secretController = app.secretConversationController
                val appLockOn = AppLockManager.isEnabled(context)
                val appName = context.getString(R.string.app_name)
                val genericPreview = context.getString(R.string.notification_encrypted_message)
                val lockedPreview = context.getString(R.string.chat_lock_list_preview)
                val attachmentLabel = context.getString(R.string.widget_attachment_label)
                val maxRows = if (config.compact) ConversationWidgetContract.MAX_ROWS_COMPACT else ConversationWidgetContract.MAX_ROWS
                // 行组装决策收敛至 WidgetRowPolicy（隐私门禁/脱敏/角标/上限），此处只做 DB 查询与字符串供给。
                val preloaded = config.chatIds.mapNotNull { chatId ->
                    if (chatId.isBlank()) return@mapNotNull null
                    val caps = secretController.capabilities(chatId)
                    val chat = chatRepo.getChatById(chatId) ?: return@mapNotNull null
                    WidgetChatInput(
                        chat,
                        previewAllowed = ConversationPrivacyPolicy.allows(caps, PrivacyAction.NOTIFICATION_PREVIEW),
                        isLocked = caps.isLocked,
                    )
                }
                val built = buildWidgetRows(
                    inputs = preloaded,
                    ownerUserId = ownerUserId,
                    showUnreadBadge = config.showUnreadBadge,
                    appLockOn = appLockOn,
                    labels = WidgetRowLabels(
                        appName = appName,
                        genericPreview = genericPreview,
                        lockedPreview = lockedPreview,
                        attachmentLabel = attachmentLabel,
                    ),
                    maxRows = maxRows,
                    timeLabel = ::relativeTime,
                )
                val rows = built.rows
                var totalUnread = built.totalUnread
                WidgetSnapshot(
                    rows = rows,
                    totalUnread = totalUnread,
                    ownerUserId = ownerUserId,
                    signedOut = false,
                    updatedAt = System.currentTimeMillis(),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                WidgetSnapshot(emptyList(), 0, ownerUserId, false, System.currentTimeMillis())
            }
        }
    }

    // ---- RemoteViews 渲染 ----
    fun renderViews(
        context: Context,
        config: WidgetConfig,
        snapshot: WidgetSnapshot,
        widgetId: Int,
    ): RemoteViews {
        val layoutId = if (config.compact) R.layout.conversation_widget_compact else R.layout.conversation_widget
        val views = RemoteViews(context.packageName, layoutId)
        views.setTextViewText(R.id.widgetHeaderTitle, context.getString(R.string.widget_header_title))
        val headerUnread = snapshot.totalUnread.coerceAtMost(99)
        views.setTextViewText(R.id.widgetHeaderUnread, if (headerUnread > 0) "$headerUnread" else "")
        views.setViewVisibility(R.id.widgetHeaderUnread, if (headerUnread > 0) android.view.View.VISIBLE else android.view.View.GONE)
        views.removeAllViews(R.id.widgetRowsContainer)

        val maxRows = if (config.compact) ConversationWidgetContract.MAX_ROWS_COMPACT else ConversationWidgetContract.MAX_ROWS
        val rows = snapshot.rows.take(maxRows)
        // 行 intent 带快照的 owner：渲染不再现取 TokenManager。
        if (snapshot.signedOut) {
            addRow(context, views, widgetId, rowIndex = 0, widgetRow = null, emptyLabel = context.getString(R.string.widget_signed_out), ownerUserId = snapshot.ownerUserId)
        } else if (rows.isEmpty()) {
            views.setViewVisibility(R.id.widgetEmptyHint, android.view.View.VISIBLE)
        } else {
            views.setViewVisibility(R.id.widgetEmptyHint, android.view.View.GONE)
            rows.forEachIndexed { index, row -> addRow(context, views, widgetId, index, row, null, snapshot.ownerUserId) }
        }
        return views
    }

    // ---- 显式刷新 ----
    fun refresh(context: Context, widgetIds: List<Int>) {
        val app = context.applicationContext as? MaodouchatApp ?: return
        app.applicationScope.launchSafe {
            val ids = widgetIds.ifEmpty { allWidgetIds(context) }
            ids.forEach { widgetId ->
                val config = widgetConfig(context, widgetId)
                val snapshot = loadSnapshot(context, config)
                val views = renderViews(context, config, snapshot, widgetId)
                AppWidgetManager.getInstance(context).updateAppWidget(widgetId, views)
            }
        }
    }

    fun refreshAll(context: Context) = refresh(context, allWidgetIds(context))

    /** 去抖后触发一次后台同步（新消息 / 前台恢复 / 交互后调用） */
    fun requestPushUpdate(context: Context) {
        val prefs = prefs(context)
        val now = System.currentTimeMillis()
        val last = prefs.getLong(KEY_LAST_PUSH_MS, 0L)
        if (now - last < ConversationWidgetContract.PUSH_WINDOW_MS) return
        prefs.edit { putLong(KEY_LAST_PUSH_MS, now) }
        // Android 8+ 后台 startService 抛 IllegalStateException（被吞掉后小组件静默不更新）。
        // refreshAll 在 applicationScope 协程内跑（本地 DB 读取 + RemoteViews 更新），
        // 无需服务进程；进程被杀场景由 AlarmManager 周期同步回退。
        refreshAll(context)
    }

    // ---- 周期同步（AlarmManager） ----
    fun startSync(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = syncPendingIntent(context)
        val interval = ConversationWidgetContract.KEY_SYNC_PERIOD_MIN * 60_000L
        am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME, interval, interval, pi)
    }

    fun stopSync(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(syncPendingIntent(context))
    }

    private fun syncPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ConversationWidgetProvider::class.java)
            .setAction(ConversationWidgetContract.ACTION_SYNC_TICK)
            .setData("maodouchat-widget://sync".toUri())
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    // ---- 私有 ----
    private fun addRow(
        context: Context,
        views: RemoteViews,
        widgetId: Int,
        rowIndex: Int,
        widgetRow: WidgetRow?,
        emptyLabel: String?,
        ownerUserId: String,
    ) {
        val row = RemoteViews(context.packageName, R.layout.conversation_widget_row)
        if (widgetRow != null) {
            row.setTextViewText(R.id.widgetRowTitle, widgetRow.title)
            row.setTextViewText(R.id.widgetRowSubtitle, widgetRow.subtitle)
            row.setTextViewText(R.id.widgetRowTime, widgetRow.timeLabel)
            val badge = widgetRow.unread.coerceAtMost(99)
            row.setTextViewText(R.id.widgetRowBadge, if (badge > 0) "$badge" else "")
            row.setViewVisibility(R.id.widgetRowBadge, if (badge > 0) android.view.View.VISIBLE else android.view.View.GONE)

            // 行点击 → 打开会话（复用 MainActivity 的 EXTRA_OPEN_CHAT_ID 消费路径）
            val open = Intent(context, ConversationWidgetProvider::class.java)
                .setAction(ConversationWidgetContract.ACTION_OPEN_CHAT)
                .setData(ConversationWidgetContract.rowDataUri("open", widgetId, rowIndex).toUri())
                .putExtra(ConversationWidgetContract.EXTRA_WIDGET_ID, widgetId)
                .putExtra(ConversationWidgetContract.EXTRA_CHAT_ID, widgetRow.chatId)
                .putExtra(ConversationWidgetContract.EXTRA_OWNER_USER_ID, ownerUserId)
                .putExtra(ConversationWidgetContract.EXTRA_INTENT_TOKEN, intentToken(context))
            row.setOnClickPendingIntent(
                R.id.widgetRowRoot,
                PendingIntent.getBroadcast(
                    context,
                    ConversationWidgetContract.rowRequestCode(widgetId, rowIndex, 0),
                    open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )

            // 快捷回复入口：AppWidget 的 RemoteViews 不支持 RemoteInput（平台限制，
            // setRemoteInputs 不存在于 RemoteViews API），点击「回复」改为打开对应会话，
            // 由用户在聊天页完成回复（Provider 的 ACTION_REPLY_SENT 处理保留备用）。
            val reply = Intent(context, ConversationWidgetProvider::class.java)
                .setAction(ConversationWidgetContract.ACTION_OPEN_CHAT)
                .setData(ConversationWidgetContract.rowDataUri("reply", widgetId, rowIndex).toUri())
                .putExtra(ConversationWidgetContract.EXTRA_WIDGET_ID, widgetId)
                .putExtra(ConversationWidgetContract.EXTRA_CHAT_ID, widgetRow.chatId)
                .putExtra(ConversationWidgetContract.EXTRA_OWNER_USER_ID, ownerUserId)
                .putExtra(ConversationWidgetContract.EXTRA_INTENT_TOKEN, intentToken(context))
            val replyPi = PendingIntent.getBroadcast(
                context,
                ConversationWidgetContract.rowRequestCode(widgetId, rowIndex, 1),
                reply,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            row.setOnClickPendingIntent(R.id.widgetRowReply, replyPi)

            // 标记已读
            val read = Intent(context, ConversationWidgetProvider::class.java)
                .setAction(ConversationWidgetContract.ACTION_MARK_READ)
                .setData(ConversationWidgetContract.rowDataUri("read", widgetId, rowIndex).toUri())
                .putExtra(ConversationWidgetContract.EXTRA_WIDGET_ID, widgetId)
                .putExtra(ConversationWidgetContract.EXTRA_CHAT_ID, widgetRow.chatId)
                .putExtra(ConversationWidgetContract.EXTRA_OWNER_USER_ID, ownerUserId)
                .putExtra(ConversationWidgetContract.EXTRA_INTENT_TOKEN, intentToken(context))
            row.setOnClickPendingIntent(
                R.id.widgetRowMarkRead,
                PendingIntent.getBroadcast(
                    context,
                    ConversationWidgetContract.rowRequestCode(widgetId, rowIndex, 2),
                    read,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
        } else {
            // 空态行（如未登录）：整行打开 App
            row.setTextViewText(R.id.widgetRowTitle, emptyLabel.orEmpty())
            row.setViewVisibility(R.id.widgetRowSubtitle, android.view.View.GONE)
            row.setViewVisibility(R.id.widgetRowTime, android.view.View.GONE)
            row.setViewVisibility(R.id.widgetRowReply, android.view.View.GONE)
            row.setViewVisibility(R.id.widgetRowMarkRead, android.view.View.GONE)
            val open = Intent(context, ConversationWidgetProvider::class.java)
                .setAction(ConversationWidgetContract.ACTION_OPEN_CHAT)
                .setData(ConversationWidgetContract.rowDataUri("empty", widgetId, rowIndex).toUri())
                .putExtra(ConversationWidgetContract.EXTRA_WIDGET_ID, widgetId)
                .putExtra(ConversationWidgetContract.EXTRA_INTENT_TOKEN, intentToken(context))
            row.setOnClickPendingIntent(
                R.id.widgetRowRoot,
                PendingIntent.getBroadcast(
                    context,
                    ConversationWidgetContract.rowRequestCode(widgetId, rowIndex, 0),
                    open,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
        }
        views.addView(R.id.widgetRowsContainer, row)
    }

    private fun relativeTime(ts: Long): String {
        if (ts <= 0L) return ""
        return runCatching {
            DateUtils.getRelativeTimeSpanString(ts, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
        }.getOrDefault("")
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(ConversationWidgetContract.PREFS, Context.MODE_PRIVATE)

    private fun configKey(widgetId: Int): String = "config_$widgetId"

    private fun configuredKey(widgetId: Int): String = "configured_$widgetId"

    private const val KEY_LAST_PUSH_MS = "last_push_ms"
}

/** 应用作用域协程的轻量封装：失败静默，不中断其他任务 */
internal fun kotlinx.coroutines.CoroutineScope.launchSafe(block: suspend () -> Unit) {
    launch {
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // 后台刷新失败静默，下次同步重试
        }
    }
}
