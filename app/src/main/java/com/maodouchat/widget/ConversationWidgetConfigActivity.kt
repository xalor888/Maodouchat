package com.maodouchat.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import com.maodouchat.MaodouchatApp
import com.maodouchat.R
import com.maodouchat.core.model.ConversationWidgetContract
import com.maodouchat.data.repository.ChatRepository
import com.maodouchat.domain.conversation.WidgetConfig
import com.maodouchat.network.TokenManager
import com.maodouchat.security.AppLockEntryPolicy
import com.maodouchat.security.AppLockManager
import com.maodouchat.security.AppLockRecovery
import com.maodouchat.ui.screen.lock.AppLockGate
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

/**
 * B5 主屏小组件 · 实例配置页（manifest 声明见 AndroidManifest.xml 追加段）。
 *
 * 功能：
 * - 从会话列表勾选至多 MAX_CONFIG_CHATS 个会话；
 * - 顶部未读总数角标开关；
 * - 紧凑布局开关（至多 3 行，无头部）；
 * - 保存后立即按配置渲染该实例并启动周期同步。
 */
class ConversationWidgetConfigActivity : FragmentActivity() {

    private var widgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    private var requiresUnlock by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val tokenManager = TokenManager.getInstance(this)
        if (tokenManager.getUserId().isNullOrBlank() || tokenManager.getToken().isNullOrBlank()) {
            Toast.makeText(this, R.string.widget_config_requires_login, Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        // Exported entry point: the main task may be locked/backgrounded. Decide the
        // app-lock gate before composing anything that touches the chat database.
        val initialConfig = ConversationWidgetData.widgetConfig(this, widgetId)
        requiresUnlock = AppLockEntryPolicy.requiresUnlock(this)
        setContent {
            AppLockGate(
                locked = requiresUnlock,
                onUnlocked = {
                    requiresUnlock = false
                    AppLockEntryPolicy.noteUnlocked(this)
                },
                onForgotPin = {
                    lifecycleScope.launch {
                        AppLockRecovery.signOutAndEraseLocalData(this@ConversationWidgetConfigActivity)
                        finish()
                    }
                },
            ) {
                // Only composed once unlocked: the chat list (titles/unread) must not
                // be queried or rendered before the app-lock gate passes.
                val chatRepository = remember {
                    (application as? MaodouchatApp)?.let { app ->
                        ChatRepository(app.database.chatDao(), app.database.userDao())
                    }
                }
                ConversationWidgetConfigContent(
                    initial = initialConfig,
                    ownerUserId = tokenManager.getUserId().orEmpty(),
                    chatRepository = chatRepository,
                    onSave = { chatIds, badge, compact -> saveAndFinish(chatIds, badge, compact) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Re-lock if this exported surface stayed open beyond the configured timeout.
        if (!requiresUnlock && AppLockEntryPolicy.requiresUnlock(this)) {
            requiresUnlock = true
        }
    }

    override fun onPause() {
        super.onPause()
        // Keep the lock timeout meaningful when the main task never sees this pause.
        if (AppLockManager.isEnabled(this)) {
            AppLockManager.noteBackground(this)
        }
    }

    private fun saveAndFinish(chatIds: List<String>, badge: Boolean, compact: Boolean) {
        ConversationWidgetData.saveConfig(
            this,
            widgetId,
            WidgetConfig(
                chatIds = chatIds.take(ConversationWidgetContract.MAX_CONFIG_CHATS),
                showUnreadBadge = badge,
                compact = compact,
            )
        )
        ConversationWidgetData.refresh(this, listOf(widgetId))
        ConversationWidgetData.startSync(this)
        setResult(
            RESULT_OK,
            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        )
        finish()
    }
}
