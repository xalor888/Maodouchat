@file:Suppress("DEPRECATION")

package com.maodouchat.ui.screen.contacts

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.domain.groups.QrScanFeedbackPolicy
import com.maodouchat.core.model.QrTarget
import com.maodouchat.core.model.UserFacingErrorPolicy
import com.maodouchat.ui.component.Avatar
import com.maodouchat.ui.component.AvatarSize
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.util.RuntimeFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 扫一扫页的结果弹窗簇：从 ScanScreen 拆出的纯 UI 文件。
 * 读写全部走 [ScanScreenUiState]，与原先内联在 ScanScreen 尾部的弹窗逻辑逐一对应。
 */
@Composable
internal fun ScanResultDialogs(state: ScanScreenUiState) {
    if (state.invalidQr) {
        MaodouDialog(
            onDismissRequest = { state.invalidQr = false },
            title = stringResource(R.string.contacts_invalid_qr_title),
            message = stringResource(R.string.contacts_invalid_qr_message),
            confirmButton = {
                TextButton(onClick = { state.invalidQr = false }) {
                    Text(stringResource(R.string.chat_acknowledge), color = MaterialTheme.colorScheme.primary)
                }
            }
        )
    }

    // 扫描结果弹窗：用户资料 / 加载中 / 查不到用户
    val user = state.scannedUser
    if (state.scannedTarget is QrTarget.User && user != null) {
        val context = state.context
        val ownerUserId = com.maodouchat.session.CurrentSession.ownerUserId()
        val alreadyFriend = remember(ownerUserId, user.id) {
            ownerUserId.isNotBlank() &&
                com.maodouchat.data.repository.FriendCacheStore.getFriendIds(context, ownerUserId).contains(user.id)
        }
        MaodouDialog(
            onDismissRequest = { state.scannedTarget = null; state.scannedUser = null; state.scannedUserFriendMessage = null },
            title = stringResource(R.string.contacts_found),
            content = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Avatar(name = user.name, avatarUrl = user.avatar, size = AvatarSize.LG, isOnline = user.isOnline)
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                    Text(user.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                    if (user.status.isNotBlank()) {
                        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.tinyGap))
                        Text(user.status, style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textSecondary)
                    }
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.smallGap))
                    Text(user.id, style = MaterialTheme.typography.bodySmall, color = LocalChatPalette.current.textSecondary)
                    state.scannedUserFriendMessage?.let { msg ->
                        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.smallGap))
                        val ok = msg == stringResource(R.string.contacts_friend_request_sent)
                        Text(
                            msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                Column(horizontalAlignment = Alignment.End) {
                    if (!alreadyFriend) {
                        TextButton(
                            enabled = !state.scannedUserFriendBusy,
                            onClick = {
                                if (!RuntimeFlags.isEnabled(context, RuntimeFlags.FRIEND_REQUESTS)) {
                                    state.scannedUserFriendMessage = context.getString(R.string.friend_requests_disabled)
                                    return@TextButton
                                }
                                val ownerUserId = com.maodouchat.session.CurrentSession.ownerUserId()
                                if (!com.maodouchat.session.CurrentSession.hasSession()) {
                                    state.scannedUserFriendMessage = state.qrScanMessage(context, QrScanFeedbackPolicy.forSessionExpired())
                                    return@TextButton
                                }
                                state.scannedUserFriendBusy = true
                                state.scannedUserFriendMessage = null
                                state.scope.launch {
                                    try {
                                        if (!com.maodouchat.security.BackgroundSessionGate.mayContinue(
                                            expectedUserId = ownerUserId,
                                        )
                                        ) {
                                            state.scannedUserFriendMessage = state.qrScanMessage(context, QrScanFeedbackPolicy.forSessionExpired())
                                            return@launch
                                        }
                                        com.maodouchat.data.repository.ContactNetworkRepository().sendFriendRequest(userId = user.id).fold(
                                            onSuccess = {
                                                state.scannedUserFriendMessage = context.getString(R.string.contacts_friend_request_sent)
                                            },
                                            onFailure = { error ->
                                                state.scannedUserFriendMessage = UserFacingErrorPolicy.resolve(
                                                    error = error,
                                                    fallback = context.getString(R.string.contacts_friend_request_failed)
                                                )
                                            }
                                        )
                                    } catch (error: kotlinx.coroutines.CancellationException) {
                                        throw error
                                    } catch (error: Exception) {
                                        state.scannedUserFriendMessage = UserFacingErrorPolicy.resolve(
                                            error = error,
                                            fallback = context.getString(R.string.contacts_friend_request_failed)
                                        )
                                    } finally {
                                        state.scannedUserFriendBusy = false
                                    }
                                }
                            }
                        ) { Text(stringResource(R.string.contacts_add_friend), color = MaterialTheme.colorScheme.primary) }
                    }
                    TextButton(onClick = {
                        state.scannedTarget = null
                        state.onAddContact(user)
                    }) { Text(stringResource(R.string.contacts_start_chat), color = MaterialTheme.colorScheme.primary) }
                }
            },
            dismissButton = {
                TextButton(onClick = { state.scannedTarget = null; state.scannedUser = null; state.scannedUserFriendMessage = null }) {
                    Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary)
                }
            }
        )
    } else if (state.scannedTarget is QrTarget.User && state.loading) {
        MaodouDialog(
            onDismissRequest = {},
            title = stringResource(R.string.contacts_parsing),
            content = { Box(modifier = Modifier.fillMaxWidth().padding(MaodouDesign.Spacing.lg), contentAlignment = Alignment.Center) { CircularProgressIndicator() } },
            confirmButton = {}
        )
    } else if (state.scannedTarget is QrTarget.User) {
        // 查不到用户（或网络失败且无本地缓存）
        MaodouDialog(
            onDismissRequest = { state.scannedTarget = null },
            title = stringResource(R.string.contacts_user_not_found),
            content = {
                Text(
                    state.scannedUserError?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.contacts_user_not_found_hint)
                )
            },
            confirmButton = {
                TextButton(onClick = { state.scannedTarget = null }) {
                    Text(stringResource(R.string.chat_acknowledge), color = MaterialTheme.colorScheme.primary)
                }
            }
        )
    }

    // 安全码核验结果弹窗：已核验 / 核验中
    if (state.safetyScanResult != null) {
        val result = state.safetyScanResult!!
        MaodouDialog(
            onDismissRequest = { state.safetyScanResult = null; state.scannedTarget = null },
            title = if (result.matched) stringResource(R.string.contacts_safety_verified) else stringResource(R.string.contacts_safety_failed),
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.smallGap)) {
                    Text(state.safetyScanMessage(result))
                    Text(
                        stringResource(R.string.contacts_safety_peer_device, result.target.ownerUserId, result.target.ownerDeviceId),
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalChatPalette.current.textSecondary
                    )
                }
            },
            confirmButton = {
                if (result.matched) {
                    TextButton(onClick = {
                        val ownerUserId = result.target.ownerUserId
                        val ownerDeviceId = result.target.ownerDeviceId
                        // markIdentityVerified 内部调用阻塞式 Room 查询，必须在 IO 线程执行，
                        // 避免主线程磁盘 I/O 导致 UI 卡顿/ANR。
                        state.scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                com.maodouchat.security.SignalIdentityAccess.markIdentityVerified(ownerUserId, ownerDeviceId)
                            }
                            Toast.makeText(
                                state.context,
                                if (ok) state.safetyTrustedMsg else state.safetyTrustFailedMsg,
                                Toast.LENGTH_SHORT
                            ).show()
                            state.safetyScanResult = null
                            state.scannedTarget = null
                        }
                    }) { Text(stringResource(R.string.contacts_safety_mark_trusted), color = MaterialTheme.colorScheme.primary) }
                } else {
                    TextButton(onClick = { state.safetyScanResult = null; state.scannedTarget = null }) {
                        Text(stringResource(R.string.chat_acknowledge), color = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            dismissButton = {
                if (result.matched) {
                    TextButton(onClick = { state.safetyScanResult = null; state.scannedTarget = null }) { Text(stringResource(R.string.common_cancel), color = LocalChatPalette.current.textSecondary) }
                }
            }
        )
    } else if (state.scannedTarget is QrTarget.Safety && state.loading) {
        MaodouDialog(
            onDismissRequest = {},
            title = stringResource(R.string.contacts_safety_verifying),
            content = { Box(modifier = Modifier.fillMaxWidth().padding(MaodouDesign.Spacing.lg), contentAlignment = Alignment.Center) { CircularProgressIndicator() } },
            confirmButton = {}
        )
    }
}
