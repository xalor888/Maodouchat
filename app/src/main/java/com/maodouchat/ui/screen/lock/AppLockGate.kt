package com.maodouchat.ui.screen.lock

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import com.maodouchat.security.AppLockRecovery
import kotlinx.coroutines.launch

/**
 * Shows [PasscodeLockScreen] until the current account is authenticated, then
 * composes [content]. [content] is deliberately not composed while locked, so
 * callers must keep all chat/database loading inside it.
 */
@Composable
fun AppLockGate(
    locked: Boolean,
    onUnlocked: () -> Unit = {},
    onForgotPin: (() -> Unit)? = null,
    forgotPinInProgress: Boolean = false,
    errorMessage: String? = null,
    content: @Composable () -> Unit,
) {
    // 解锁只属于当前 composition/进程：rememberSaveable 会把 unlocked=true 写入
    // Activity saved state；进程死亡后 gate 以 locked=true 重建时会直接展开 content。
    var unlocked by remember(locked) { mutableStateOf(!locked) }
    if (locked && !unlocked) {
        PasscodeLockScreen(
            onUnlocked = {
                unlocked = true
                onUnlocked()
            },
            onForgotPin = onForgotPin,
            forgotPinInProgress = forgotPinInProgress,
            externalError = errorMessage,
        )
    } else {
        content()
    }
}

/**
 * [AppLockGate] for the main task, where "Forgot PIN" must leave the lock
 * surface entirely: erase local data via [AppLockRecovery], then recreate the
 * activity so navigation starts from the login destination.
 */
@Composable
fun AppLockGateWithRecovery(
    activity: FragmentActivity,
    locked: Boolean = true,
    onUnlocked: () -> Unit,
    onRecovered: () -> Unit = { activity.recreate() },
    recovery: suspend () -> Boolean = { AppLockRecovery.signOutAndEraseLocalData(activity) },
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var recovering by remember { mutableStateOf(false) }
    var recoveryError by remember { mutableStateOf<String?>(null) }
    val recoveryFailedMessage = androidx.compose.ui.res.stringResource(
        com.maodouchat.R.string.lock_forgot_pin_failed
    )
    AppLockGate(
        locked = locked,
        onUnlocked = onUnlocked,
        onForgotPin = {
            if (!recovering) {
                recovering = true
                recoveryError = null
                scope.launch {
                    val erased = recovery()
                    if (erased) {
                        onRecovered()
                    } else {
                        // Purge refused: the encrypted store is still on disk and the
                        // app lock must stay on. Surface the error instead of leaving.
                        recovering = false
                        recoveryError = recoveryFailedMessage
                    }
                }
            }
        },
        forgotPinInProgress = recovering,
        errorMessage = recoveryError,
        content = content,
    )
}
