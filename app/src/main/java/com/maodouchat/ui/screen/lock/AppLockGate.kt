package com.maodouchat.ui.screen.lock

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
    content: @Composable () -> Unit,
) {
    var unlocked by rememberSaveable(locked) { mutableStateOf(!locked) }
    if (locked && !unlocked) {
        PasscodeLockScreen(
            onUnlocked = {
                unlocked = true
                onUnlocked()
            },
            onForgotPin = onForgotPin,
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
    onUnlocked: () -> Unit,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    AppLockGate(
        locked = true,
        onUnlocked = onUnlocked,
        onForgotPin = {
            scope.launch {
                AppLockRecovery.signOutAndEraseLocalData(activity)
                activity.recreate()
            }
        },
        content = content,
    )
}
