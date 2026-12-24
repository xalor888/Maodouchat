package com.maodouchat.quickreply

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.app.RemoteInput
import com.maodouchat.MaodouchatApp
import com.maodouchat.R
import com.maodouchat.domain.conversation.NotificationIntentPolicy
import com.maodouchat.domain.messaging.QuickReplyRequest
import com.maodouchat.domain.messaging.SyncVerdict
import com.maodouchat.notification.NotificationIntents
import com.maodouchat.security.SecureSessionManager

import com.maodouchat.widget.launchSafe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** `Process.INVALID_UID`（@hide）的字面值：发送方未 opt-in 分享身份时的 sentFromUid。 */
private const val INVALID_UID = -1

/**
 * M11 系统通知 RemoteInput 行内快捷回复与通知动作 Receiver。
 *
 * 职责：
 * 1. 验证系统调用来源与账号隔离（拒绝跨账号/已注销会话的伪造输入）；
 * 2. 提取 RemoteInput 输入并进行基础前置校验；
 * 3. 委派 [com.maodouchat.domain.messaging.QuickReplyUseCase] 入队发送，不直接操作底层存储；
 * 4. 委派 [com.maodouchat.conversation.ConversationReadReceiptCoordinator] 处理通知标记已读动作。
 */
class NotificationQuickReplyReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != ACTION_REPLY && action != ACTION_MARK_READ) return

        // 发送者 UID 校验：由系统通知服务或本应用发起
        val senderUid = runCatching {
            val method = runCatching {
                javaClass.getMethod("getSentFromUid")
            }.getOrElse {
                javaClass.getMethod("getSendingUid")
            }
            method.invoke(this) as? Int
        }.getOrNull() ?: INVALID_UID

        // G338/P0-14：API 34+ 只有发送方显式 setShareIdentityEnabled(true) 时才携带真实 uid；
        // 本应用自己的 PendingIntent 实测恒为 INVALID_UID(-1)。放行 -1，仅拒绝能解析出的真实第三方 uid。
        //
        // ⚠️ 更正（Round 313 仪器测试实测）：旧注释还写着「manifest exported=false 已在系统层拦截
        // 第三方伪造」。**该结论是错的** —— API 36 上 `am broadcast -n` 能送达 exported=false 的组件
        // （小组件那条用例抓到伪造广播真的拉起界面）。因此"放行 -1"必须有**与 uid 无关**的第二道门，
        // 就是下面的 token 校验；不能把 exported 当作安全依据。
        val isForeignSender = senderUid != INVALID_UID &&
            senderUid != android.os.Process.myUid() &&
            senderUid != android.os.Process.SYSTEM_UID
        if (isForeignSender) {
            return
        }

        // **与 uid 无关的第二道门**：本组件 exported=false，但实测（API 36）对 `am broadcast -n`
        // 并不构成拦截——`ConversationWidgetProvider` 那边就抓到过伪造广播真的拉起界面的案例。
        // 而快捷回复的副作用更重（**会发出一条消息**），所以必须要求只有本应用能产出的 token。
        if (!com.maodouchat.security.InternalIntentToken.matches(context, intent)) {
            android.util.Log.w("QuickReply", "丢弃缺少/错误 intent token 的通知动作：$action")
            return
        }

        val chatId = intent.getStringExtra(EXTRA_CHAT_ID).orEmpty()
        val expectedOwnerUserId = intent.getStringExtra(NotificationIntents.EXTRA_NOTIFICATION_OWNER_USER_ID).orEmpty()
        val currentUserId = com.maodouchat.network.TokenManager.getInstance(context).getUserId()

        if (!NotificationIntentPolicy.belongsToCurrentAccount(
                notificationOwnerUserId = expectedOwnerUserId,
                currentUserId = currentUserId,
                sessionPurgeInProgress = SecureSessionManager.isPurgeInProgress(),
            )
        ) {
            return
        }

        val app = context.applicationContext as? MaodouchatApp ?: return

        // 广播返回后进程/协程可被冻结；用 goAsync 把生命周期绑定到异步处理，finally 必达 finish。
        val pendingResult = runCatching { goAsync() }.getOrNull()
        app.applicationScope.launchSafe {
            try {
                when (action) {
                    ACTION_MARK_READ -> {
                        app.conversationReadReceiptCoordinator.markRead(
                            chatId,
                            expectedOwnerUserId.ifBlank { null },
                        )
                    }
                    ACTION_REPLY -> handleReply(context, app, intent, chatId)
                }
            } finally {
                pendingResult?.finish()
            }
        }
    }

    private suspend fun handleReply(
        context: Context,
        app: MaodouchatApp,
        intent: Intent,
        chatId: String,
    ) {
        val remoteInput = RemoteInput.getResultsFromIntent(intent)
        val rawText = remoteInput?.getCharSequence(KEY_TEXT_REPLY)?.toString()
        val verdict = QuickReplyPolicy.canAttemptReply(context, chatId, rawText)
        if (verdict !is SyncVerdict.Allowed) {
            toastOnMain(context, R.string.quick_reply_rejected)
            return
        }

        val text = verdict.text
        val idempotencyKey = QuickReplyPolicy.dedupeKey(verdict.ownerUserId, chatId, text)
        val result = app.quickReplyUseCase.reply(
            QuickReplyRequest(
                conversationId = chatId,
                text = text,
                idempotencyKey = idempotencyKey,
            )
        )
        if (result.isFailure) {
            toastOnMain(app, R.string.quick_reply_rejected)
        }
    }

    private suspend fun toastOnMain(context: Context, resId: Int) {
        withContext(Dispatchers.Main.immediate) {
            toast(context, resId)
        }
    }

    private fun toast(context: Context, resId: Int) {
        runCatching {
            Toast.makeText(context, context.getString(resId), Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        const val ACTION_REPLY = "com.maodouchat.action.NOTIFICATION_QUICK_REPLY"
        const val ACTION_MARK_READ = "com.maodouchat.action.NOTIFICATION_MARK_READ"
        const val KEY_TEXT_REPLY = "key_text_reply"
        const val EXTRA_CHAT_ID = "extra_chat_id"
    }
}
