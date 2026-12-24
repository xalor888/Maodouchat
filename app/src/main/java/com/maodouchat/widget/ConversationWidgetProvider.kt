package com.maodouchat.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.app.RemoteInput
import androidx.core.net.toUri
import com.maodouchat.MainActivity
import com.maodouchat.MaodouchatApp
import com.maodouchat.core.model.AppLinkRouter
import com.maodouchat.core.model.ConversationWidgetContract
import com.maodouchat.core.model.sanitizeChatIdStrict
import com.maodouchat.domain.conversation.NotificationIntentPolicy
import com.maodouchat.domain.messaging.QuickReplyCommand
import com.maodouchat.domain.messaging.QuickReplyCommandResult
import com.maodouchat.domain.messaging.SyncVerdict
import com.maodouchat.notification.NotificationIntents
import com.maodouchat.quickreply.QuickReplyPolicy

import kotlinx.coroutines.launch

/** `Process.INVALID_UID`（@hide）的字面值：发送方未 opt-in 分享身份时的 sentFromUid。 */
private const val INVALID_UID = -1

/**
 * B5 主屏小组件 Provider。
 *
 * 声明完整：Manifest 中带 APPWIDGET_UPDATE intent-filter 与
 * @xml/conversation_widget_info meta-data（见 AndroidManifest.xml 追加段）。
 *
 * 接收的 intent 协议（见 ConversationWidgetContract）：
 * - ACTION_SYNC_TICK / APPWIDGET_UPDATE：同步渲染；
 * - ACTION_OPEN_CHAT：行点击 → MainActivity 打开会话；
 * - ACTION_MARK_READ：标记会话已读并刷新；
 * - ACTION_REPLY_SENT：RemoteInput 快捷回复（先过 QuickReplyPolicy 门禁再加密发送）。
 */
class ConversationWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        // 只清理「未配置」的全新实例（launcher 重建/桌面刷新投递 APPWIDGET_UPDATE 时，
        // 无条件 removeWidget 会把用户钉住的会话/角标/紧凑配置抹掉）
        appWidgetIds
            .filterNot { ConversationWidgetData.isConfigured(context, it) }
            .forEach { ConversationWidgetData.removeWidget(context, it) }
        ConversationWidgetData.refresh(context, appWidgetIds.toList())
        ConversationWidgetData.startSync(context)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: android.os.Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        ConversationWidgetData.refresh(context, listOf(appWidgetId))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        // 发送者校验（第二道门；第一道是 manifest 的 exported=false）。
        //
        // 实测语义（API 36，判据见 ConversationWidgetProviderInstrumentedTest）：
        // `getSentFromUid()`（API 34+ 取代 getSendingUid）**只在发送方用
        // BroadcastOptions.setShareIdentityEnabled(true) 显式 opt-in 时才携带真实 uid**；
        // 本应用自己的 sendBroadcast / PendingIntent（行点击、标记已读、快捷回复）/
        // AlarmManager 周期同步，实测全部是 INVALID_UID(-1)。旧实现按
        // 「uid 必须等于自己或 system」判，于是把所有合法投递也拒了，小组件交互与
        // 周期同步在 API 34+ 上实际全死（G338 由仪器测试发现并修复）。
        //
        // 现在的判据：能解析出的“真实”第三方 uid 一律拒；-1（未 opt-in）放行，
        // 由下面那道**与 uid 无关的 token 门**兜底。
        //
        // ⚠️ 更正（Round 313 仪器测试实测）：这里的旧注释曾写「-1 依赖 exported=false 的系统级拦截，
        // 第三方广播进不来（实测：系统静默丢弃）」。**该结论是错的** —— API 36 上
        // `adb shell am broadcast -n <pkg>/<receiver>` **能送达** exported=false 的组件，
        // onReceive 会被调用（伪造的 OPEN_CHAT 真的拉起了 MainActivity）。
        // 所以「uid 解析失败 ⇒ 交给系统拦」这条推理是 fail-open 的，不能作为安全依据；
        // 现在的保证来自下面的 token 校验，而不是 exported。
        val senderUid = runCatching {
            val method = runCatching {
                javaClass.getMethod("getSentFromUid")
            }.getOrElse {
                javaClass.getMethod("getSendingUid")
            }
            method.invoke(this) as? Int
        }.getOrNull() ?: INVALID_UID
        val isForeignSender = senderUid != INVALID_UID &&
            senderUid != android.os.Process.myUid() &&
            senderUid != android.os.Process.SYSTEM_UID
        if (isForeignSender) {
            return
        }
        when (intent.action) {
            ConversationWidgetContract.ACTION_OPEN_CHAT -> {
                // **与 uid 无关的第二道门**（见 `InternalIntentToken` 的说明）：
                // exported=false 挡不住 shell uid 的显式广播（API 36 实测），
                // 而 getSentFromUid() 在发送方未 opt-in 时给 -1、天然 fail-open。
                // 因此凡是能**拉起界面**的动作，都必须带上本应用私有 prefs 里的随机 token。
                if (!com.maodouchat.security.InternalIntentToken.matches(context, intent)) {
                    android.util.Log.w(
                        "ConversationWidget",
                        "丢弃缺少/错误 intent token 的 OPEN_CHAT（来源不可信）",
                    )
                    return
                }
                handleOpenOrSync(context, intent)
            }
            ConversationWidgetContract.ACTION_SYNC_TICK -> {
                handleOpenOrSync(context, intent)
            }
            ConversationWidgetContract.ACTION_MARK_READ -> {
                handleMarkRead(context, intent)
            }
            ConversationWidgetContract.ACTION_REPLY_SENT -> {
                handleReplySent(context, intent)
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { ConversationWidgetData.removeWidget(context, it) }
        // 最后一个实例删除时停止周期同步
        if (ConversationWidgetData.allWidgetIds(context).isEmpty()) {
            ConversationWidgetData.stopSync(context)
        }
    }

    override fun onDisabled(context: Context) {
        ConversationWidgetData.stopSync(context)
    }

    private fun handleOpenOrSync(context: Context, intent: Intent) {
        val chatId = intent.getStringExtra(ConversationWidgetContract.EXTRA_CHAT_ID).orEmpty()
        val ownerUserId = intent.getStringExtra(ConversationWidgetContract.EXTRA_OWNER_USER_ID).orEmpty()
        // 生产侧清洗，非法 ID 直接走刷新分支，不构造 tap intent
        //（消费侧 MainActivity 同样会拒收；此处前置失败，避免坏 data URI 进 PendingIntent）。
        val cleanChatId = AppLinkRouter.sanitizeChatIdStrict(chatId)
        if (cleanChatId != null) {
            // 账号归属校验（与通知点击同一套策略）
            if (!NotificationIntentPolicy.belongsToCurrentAccount(
                    notificationOwnerUserId = ownerUserId,
                    currentUserId = com.maodouchat.network.TokenManager.getInstance(context).getUserId(),
                    sessionPurgeInProgress = com.maodouchat.security.SecureSessionManager.isPurgeInProgress(),
                )
            ) {
                return
            }
            val open = Intent(context, MainActivity::class.java).apply {
                // 补 FLAG_ACTIVITY_NEW_TASK，无前台 Activity 的广播/后台进程上下文下，
                // 缺 NEW_TASK 会抛 AndroidRuntimeException 被 runCatching 吞掉，点击小组件无反应
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(NotificationIntents.EXTRA_OPEN_CHAT_ID, cleanChatId)
                putExtra(NotificationIntents.EXTRA_NOTIFICATION_OWNER_USER_ID, ownerUserId)
                data = "maodouchat-widget://open/$cleanChatId".toUri()
            }
            val pi = PendingIntent.getActivity(
                context,
                cleanChatId.hashCode(),
                open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            runCatching { pi.send() }.onFailure {
                android.util.Log.w("ConversationWidgetProvider", "open chat broadcast failed", it)
            }
        } else {
            ConversationWidgetData.refreshAll(context)
        }
    }

    private fun handleMarkRead(context: Context, intent: Intent) {
        val chatId = intent.getStringExtra(ConversationWidgetContract.EXTRA_CHAT_ID).orEmpty()
        val ownerUserId = intent.getStringExtra(ConversationWidgetContract.EXTRA_OWNER_USER_ID).orEmpty()
        // 生产侧清洗与打开路径同口径。
        val cleanChatId = AppLinkRouter.sanitizeChatIdStrict(chatId)
            ?: return
        val app = context.applicationContext as? MaodouchatApp ?: return
        app.applicationScope.launchSafe {
            app.conversationReadReceiptCoordinator.markRead(cleanChatId, ownerUserId.ifBlank { null })
        }
    }

    private fun handleReplySent(context: Context, intent: Intent) {
        val chatId = intent.getStringExtra(ConversationWidgetContract.EXTRA_CHAT_ID).orEmpty()
        val widgetOwnerUserId = intent.getStringExtra(ConversationWidgetContract.EXTRA_OWNER_USER_ID).orEmpty()
        // 账号归属校验：旧账号残留 widget 不得用当前账号 token 发快捷回复。
        if (!NotificationIntentPolicy.belongsToCurrentAccount(
                notificationOwnerUserId = widgetOwnerUserId,
                currentUserId = com.maodouchat.network.TokenManager.getInstance(context).getUserId(),
                sessionPurgeInProgress = com.maodouchat.security.SecureSessionManager.isPurgeInProgress(),
            )
        ) {
            return
        }
        val rawText = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(ConversationWidgetContract.EXTRA_REPLY_TEXT)
            ?.toString()
        val verdict = QuickReplyPolicy.canAttemptReply(context, chatId, rawText)
        if (verdict !is SyncVerdict.Allowed) {
            toast(context, com.maodouchat.R.string.quick_reply_rejected)
            return
        }
        val app = context.applicationContext as? MaodouchatApp ?: return
        val ownerUserId = verdict.ownerUserId
        val text = verdict.text
        app.applicationScope.launch {
            try {
                val result = com.maodouchat.quickreply.androidQuickReplyCommandHandler(app).execute(
                    QuickReplyCommand(
                        ownerUserId = ownerUserId,
                        chatId = chatId,
                        text = text,
                    )
                )
                when (result) {
                    QuickReplyCommandResult.Sent,
                    QuickReplyCommandResult.Duplicate -> Unit
                    is QuickReplyCommandResult.Rejected,
                    QuickReplyCommandResult.Failed -> {
                        toast(app, com.maodouchat.R.string.quick_reply_rejected)
                    }
                }
                ConversationWidgetData.refreshAll(app)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // 发送路径异常：不打扰用户，下次同步可见失败行
            }
        }
    }

    private fun toast(context: Context, resId: Int) {
        runCatching {
            Toast.makeText(context, context.getString(resId), Toast.LENGTH_SHORT).show()
        }
    }
}
