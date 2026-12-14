package com.maodouchat.ui.screen.chatlist

import android.annotation.SuppressLint
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.NotificationCenterItem
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import ui.feice.mochi.basic.MochiToastState

/** 通知中心对话框簇：清空全部确认 / 清除会话通知 / 长按操作菜单（从 NotificationCenterScreen 尾部纯搬移）。 */
@Composable
@SuppressLint("LocalContextGetResourceValueCall") // 资源字符串均在回调内读取，非组合作用域
internal fun NotificationCenterDialogs(
    showClearConfirm: Boolean,
    clearChatId: String?,
    notifyMenuFor: Pair<NotificationCenterItem, String?>?,
    viewModel: NotificationCenterViewModel,
    toastState: MochiToastState,
    onShowClearConfirmChange: (Boolean) -> Unit,
    onClearChatIdChange: (String?) -> Unit,
    onNotifyMenuForChange: (Pair<NotificationCenterItem, String?>?) -> Unit
) {
    val context = LocalContext.current

    if (showClearConfirm) {
        MaodouDialog(
            onDismissRequest = { onShowClearConfirmChange(false) },
            title = stringResource(R.string.notif_center_clear_all),
            message = stringResource(R.string.notif_center_clear_confirm),
            confirmButton = {
                TextButton(onClick = { viewModel.clearAll(); onShowClearConfirmChange(false) }) {
                    Text(stringResource(R.string.notif_center_clear_confirm_ok), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { onShowClearConfirmChange(false) }) {
                    Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                }
            }
        )
    }

    // 1.170：清除某个会话的全部通知
    clearChatId?.let { chatId ->
        MaodouDialog(
            onDismissRequest = { onClearChatIdChange(null) },
            title = stringResource(R.string.notif_center_clear_chat_title),
            message = stringResource(R.string.notif_center_clear_chat_confirm),
            confirmButton = {
                TextButton(onClick = {
                    viewModel.removeChat(chatId)
                    onClearChatIdChange(null)
                }) {
                    Text(stringResource(R.string.notif_center_clear_chat_ok), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { onClearChatIdChange(null) }) {
                    Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                }
            }
        )
    }

    // 1.268：长按操作菜单（复制通知内容 / 清除该会话通知）
    notifyMenuFor?.let { (item, chatId) ->
        MaodouDialog(
            onDismissRequest = { onNotifyMenuForChange(null) },
            title = stringResource(R.string.notif_center_actions),
            content = {
                Column {
                    TextButton(onClick = {
                        val copyText = buildString {
                            append(item.title)
                            if (item.preview?.isNotBlank() == true) {
                                if (isNotEmpty()) append("\n")
                                append(item.preview)
                            }
                        }
                        SensitiveClipboard.copyNonSensitive(
                            context = context,
                            label = context.getString(R.string.notif_center_actions),
                            text = copyText,
                            reason = SensitiveClipboard.NonSensitiveReason.NOTIFICATION_TEXT,
                        )
                        toastState.show(context.getString(R.string.chat_copied))
                        onNotifyMenuForChange(null)
                    }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.chat_copy), modifier = Modifier.fillMaxWidth())
                    }
                    if (!chatId.isNullOrBlank()) {
                        TextButton(onClick = {
                            onNotifyMenuForChange(null)
                            onClearChatIdChange(chatId)
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.notif_center_clear_chat_title), modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (item.read) {
                        TextButton(onClick = {
                            viewModel.markUnread(item.id, item)
                            onNotifyMenuForChange(null)
                        }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.notif_center_mark_unread), modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { onNotifyMenuForChange(null) }) {
                    Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                }
            }
        )
    }
}
