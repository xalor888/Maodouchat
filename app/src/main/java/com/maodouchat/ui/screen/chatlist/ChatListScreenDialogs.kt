package com.maodouchat.ui.screen.chatlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.Chat
import com.maodouchat.core.session.SensitiveAction
import com.maodouchat.domain.conversation.ChatListMenuPolicy
import com.maodouchat.domain.conversation.ChatPeerPolicy
import com.maodouchat.domain.conversation.SecretChatPolicy
import com.maodouchat.domain.conversation.copyableName
import com.maodouchat.security.SensitiveActionGate
import com.maodouchat.security.SensitiveClipboard
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import ui.feice.mochi.basic.MochiToastState

/**
 * 会话列表的对话框组（G136 从 `ChatListScreen.kt` 拆出，原 174 行）。
 *
 * 四个语句：`menuChat?.let { }`（长按会话的菜单：置顶/未读/静音/归档/建密聊/清空/删除）、
 * `if (showThirdPartyServerDialog)`（第三方服务器信任提醒）、
 * `if (showBatchDeleteConfirm)`（批量删除已选会话确认）、
 * `clearHistoryChat?.let { }`（清空本地历史确认）。
 *
 * 六个可变状态以「值 + setter」成对传入，不抓全局单例、不读数据库。
 * 纯搬移，不改判断。
 */
@Composable
internal fun ChatListScreenDialogs(
    state: ChatListUiState,
    viewModel: ChatListViewModel,
    menuChat: Chat?,
    clearHistoryChat: Chat?,
    silentUntilChat: Chat?,
    folderMoveChat: Chat?,
    showBatchDeleteConfirm: Boolean,
    showThirdPartyServerDialog: Boolean,
    toastState: MochiToastState,
    onMenuChatChange: (Chat?) -> Unit,
    onClearHistoryChatChange: (Chat?) -> Unit,
    onSilentUntilChatChange: (Chat?) -> Unit,
    onFolderMoveChatChange: (Chat?) -> Unit,
    onShowBatchDeleteConfirmChange: (Boolean) -> Unit,
    onShowThirdPartyServerDialogChange: (Boolean) -> Unit,
    onOpenMediaCenter: (String) -> Unit = {},
    onOpenStarredMessages: (String) -> Unit = {},
    onOpenProfile: (String) -> Unit = {},
    onOpenGroupDetail: (String) -> Unit = {},
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val copyChatNameLabel = stringResource(R.string.chat_copy_chat_name)
    val copiedTip = stringResource(R.string.chat_copied)
    val copyChatIdLabel = stringResource(R.string.chat_copy_chat_id)
    val silentUntilSetTip = stringResource(R.string.chat_silent_until_set)
    val sensitiveAuthTitle = stringResource(R.string.sensitive_auth_title)
    val sensitiveAuthClearHistory = stringResource(R.string.sensitive_auth_clear_chat)
    val sensitiveAuthFailed = stringResource(R.string.sensitive_auth_failed)

    menuChat?.let { menuSnapshot ->
        // 9.150：菜单文案与动作均以 state.chats 最新快照为准，避免长按瞬间的 Chat 快照在 WS 刷新后陈旧
        val chat = state.chats.firstOrNull { it.id == menuSnapshot.id } ?: menuSnapshot
        // P1-PRIV-06：密聊 / PIN 锁定会话收敛菜单，禁止复制真实名称、查看真实资料、直接清空历史。
        val menuVisibility = ChatListMenuPolicy.visibility(
            isSecret = chat.id in state.secretChatIds,
            isLocked = chat.id in state.lockedChatIds,
        )
        // 第 16 轮：TG 长按菜单的顺序是「加入文件夹 → 标记已读 → 置顶 → 免打扰 → 删除」
        // （DialogsActivity.java:8660/8689/8809/8830/8844 的 addView 顺序），每项
        // setMinimumWidth(160)（:8656/:8680/:8758/:8819/:8839）。MD 保留 17 项超集，
        // 把 TG 的前 4 个非破坏性项按原顺序排最前；「删除」仍留末位——TG 自己也把它放在最后，
        // 前移会把危险操作夹在中间。
        DropdownMenu(
            expanded = true,
            onDismissRequest = { onMenuChatChange(null) },
            modifier = Modifier.widthIn(min = MaodouDesign.Size.chatListMenuMinWidth),
        ) {
            // TG FilterAddTo：文件夹动作在第一位
            DropdownMenuItem(text = { Text(stringResource(R.string.chat_folder_manage)) }, onClick = { onFolderMoveChatChange(chat); onMenuChatChange(null)})
            // TG MarkAsRead / MarkAsUnread
            DropdownMenuItem(text = { Text(stringResource(if (chat.markedUnread || chat.unreadCount > 0) R.string.chat_mark_read else R.string.chat_mark_unread)) }, onClick = { viewModel.toggleMarkedUnread(chat.id); onMenuChatChange(null)})
            // TG Pin / Unpin
            DropdownMenuItem(text = { Text(stringResource(if (chat.pinnedAt > 0) R.string.chat_unpin else R.string.chat_pin)) }, onClick = { viewModel.togglePinned(chat.id); onMenuChatChange(null)})
            // TG Mute / Unmute
            DropdownMenuItem(text = { Text(stringResource(if (chat.notificationsMuted) R.string.chat_unmute_notifications else R.string.chat_mute_notifications)) }, onClick = { viewModel.toggleNotificationsMuted(chat.id); onMenuChatChange(null)})
            // 1.31：临时静音至快捷项（本地，1/8/24 小时），跟在免打扰后面
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_silent_until_menu)) },
                onClick = { onSilentUntilChatChange(chat); onMenuChatChange(null)}
            )
            // 1.368：多选（长按菜单进入批量模式，先勾选当前会话）
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_multi_select)) },
                onClick = {
                    onMenuChatChange(null)
                    viewModel.enterSelectionMode()
                    viewModel.toggleSelectChat(chat.id)
                }
            )
            // 1.267：全部已读（所有未读会话）
            if (state.unreadChatCount > 0) {
                DropdownMenuItem(text = { Text(stringResource(R.string.chat_mark_all_read)) }, onClick = { viewModel.markAllUnreadChatsRead(); onMenuChatChange(null)})
            }
            if (
                SecretChatPolicy.canStartFromDirect(
                    isGroup = chat.isGroup,
                    chatType = chat.chatType
                )
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.secret_chat_menu_start)) },
                    onClick = {
                        val peerId = ChatPeerPolicy.peer(chat, com.maodouchat.session.CurrentSession.ownerUserId())?.id.orEmpty()
                        onMenuChatChange(null)
                        viewModel.startSecretChatWithPeer(peerId)
                    }
                )
            }
            DropdownMenuItem(text = { Text(stringResource(if (chat.archived) R.string.chat_unarchive else R.string.chat_archive)) }, onClick = { viewModel.toggleArchived(chat.id); onMenuChatChange(null)})
            // 1.142：有草稿时清除草稿（本地）
            if (state.drafts[chat.id]?.text?.isNotBlank() == true) {
                DropdownMenuItem(text = { Text(stringResource(R.string.chat_clear_draft)) }, onClick = { viewModel.clearChatDraft(chat.id); onMenuChatChange(null)})
            }
            // 1.171：清空本地聊天记录（保留会话）——密聊 / PIN 会话不提供列表直清入口
            if (menuVisibility.canClearHistory) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_clear_local_history), color = LocalChatPalette.current.unreadRed) },
                    onClick = { onClearHistoryChatChange(chat); onMenuChatChange(null)}
                )
            }
            // 1.185：查看共享媒体
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_view_shared_media)) },
                onClick = { onOpenMediaCenter(chat.id); onMenuChatChange(null)}
            )
            // 1.223：复制会话名称——密聊 / PIN 会话禁止复制真实姓名
            if (menuVisibility.canCopyName) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_copy_chat_name)) },
                    onClick = {
                        val name = chat.copyableName()
                        if (name.isNotBlank()) {
                            SensitiveClipboard.copyNonSensitive(
                                context = context,
                                label = copyChatNameLabel,
                                text = name,
                                reason = SensitiveClipboard.NonSensitiveReason.CHAT_NAME,
                            )
                            toastState.show(copiedTip)
                        }
                        onMenuChatChange(null)
                    }
                )
            }
            // 1.249：复制会话 ID（便于反馈/排查）
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_copy_chat_id)) },
                onClick = {
                    SensitiveClipboard.copyNonSensitive(
                        context = context,
                        label = copyChatIdLabel,
                        text = chat.id,
                        reason = SensitiveClipboard.NonSensitiveReason.MESSAGE_ID,
                    )
                    toastState.show(copiedTip)
                    onMenuChatChange(null)
                }
            )
            // 1.251：查看资料（群聊进群详情，单聊进作者主页）——密聊 / PIN 会话禁止直达真实资料
            if (menuVisibility.canViewProfile) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_view_profile)) },
                    onClick = {
                        if (chat.isGroup || chat.isChannel) {
                            onOpenGroupDetail(chat.id)
                        } else {
                            ChatPeerPolicy.peer(chat, com.maodouchat.session.CurrentSession.ownerUserId())?.id?.takeIf(String::isNotBlank)?.let(onOpenProfile)
                        }
                        onMenuChatChange(null)
                    }
                )
            }
            // 1.215：查看收藏
            DropdownMenuItem(
                text = { Text(stringResource(R.string.chat_view_starred)) },
                onClick = { onOpenStarredMessages(chat.id); onMenuChatChange(null)}
            )
            // 危险操作保持末位（TG Delete 也在最后）
            DropdownMenuItem(text = {
                Text(
                    stringResource(
                        when {
                            chat.isChannel -> R.string.chat_channel_leave
                            chat.isGroup -> R.string.chat_leave_group
                            else -> R.string.chat_delete
                        }
                    )
                )
            }, onClick = { viewModel.deleteChat(chat.id); onMenuChatChange(null)})
        }
    }

    // 1.373：多选批量删除确认（显示选中数，确认后才执行）
    // 9.286：第三方服务器提醒弹窗——确认名/地址与信任提示，「我知道了」后不再显示
    if (showThirdPartyServerDialog) {
        val thirdPartyInfo by com.maodouchat.network.ServerIdentity.current.collectAsState()
        MaodouDialog(
            onDismissRequest = { onShowThirdPartyServerDialogChange(false)},
            title = stringResource(R.string.home_third_server_title),
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm)) {
                    Text(
                        stringResource(
                            R.string.home_third_server_body,
                            thirdPartyInfo?.name?.takeIf { it.isNotBlank() }
                                ?: com.maodouchat.network.ApiConfig.BASE_URL
                        )
                    )
                    Text(
                        com.maodouchat.network.ApiConfig.BASE_URL,
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalChatPalette.current.textHint
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    com.maodouchat.network.ServerIdentity.acknowledgeWarning(context, com.maodouchat.network.ApiConfig.BASE_URL)
                    onShowThirdPartyServerDialogChange(false)
                }) { Text(stringResource(R.string.home_third_server_ack), color = MaterialTheme.colorScheme.primary) }
            }
        )
    }

    if (showBatchDeleteConfirm) {
        MaodouDialog(
            onDismissRequest = { onShowBatchDeleteConfirmChange(false)},
            title = stringResource(R.string.chat_delete_title),
            message = stringResource(R.string.chat_list_batch_delete_confirm, state.selectedChatIds.size),
            confirmButton = {
                TextButton(onClick = {
                    onShowBatchDeleteConfirmChange(false)
                    viewModel.batchDeleteSelected()
                }) { Text(stringResource(R.string.chat_delete), color = LocalChatPalette.current.unreadRed) }
            },
            dismissButton = {
                TextButton(onClick = { onShowBatchDeleteConfirmChange(false)}) {
                    Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                }
            }
        )
    }

    // 1.171：清空本地聊天记录确认——P1-PRIV-06：密聊/PIN 会话不提供；其余会话须过 SensitiveActionGate
    clearHistoryChat?.let { chat ->
        val canClearHistory = ChatListMenuPolicy.visibility(
            isSecret = chat.id in state.secretChatIds,
            isLocked = chat.id in state.lockedChatIds,
        ).canClearHistory
        if (!canClearHistory) {
            LaunchedEffect(chat.id) { onClearHistoryChatChange(null) }
        } else {
            val clearHistoryGate = ChatListClearHistoryGate(
                confirmSensitive = { onSuccess, onFailure ->
                    SensitiveActionGate.confirm(
                        context = context,
                        action = SensitiveAction.CLEAR_CHAT_HISTORY,
                        title = sensitiveAuthTitle,
                        subtitle = sensitiveAuthClearHistory,
                        onSuccess = onSuccess,
                        onFailure = { msg ->
                            toastState.show(msg?.takeIf { it.isNotBlank() } ?: sensitiveAuthFailed)
                        },
                    )
                },
                clearHistory = viewModel::clearLocalChatHistory,
            )
            MaodouDialog(
                onDismissRequest = { onClearHistoryChatChange(null)},
                title = stringResource(R.string.chat_clear_local_history),
                message = stringResource(
                    R.string.chat_clear_local_history_confirm,
                    chat.groupName?.takeIf(String::isNotBlank)
                        ?: ChatPeerPolicy.peer(chat, state.currentUserId)?.displayName.orEmpty(),
                ),
                confirmButton = {
                    TextButton(onClick = {
                        onClearHistoryChatChange(null)
                        clearHistoryGate.request(
                            chatId = chat.id,
                            isSecret = chat.id in state.secretChatIds,
                            isLocked = chat.id in state.lockedChatIds,
                        )
                    }) { Text(stringResource(R.string.chat_clear_history_yes), color = LocalChatPalette.current.unreadRed) }
                },
                dismissButton = {
                    TextButton(onClick = { onClearHistoryChatChange(null)}) {
                        Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                    }
                }
            )
        }
    }}
