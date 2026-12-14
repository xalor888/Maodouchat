package com.maodouchat.call

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.util.Rational
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import com.maodouchat.navigation.Routes

/**
 * P0-22：通话路由判定。`currentNavRoute` 是填充后的 URL（call/u1/Bob/VIDEO），
 * 不能拿它和 `Routes.CALL` 模式串做等值比较。
 */
internal object CallPictureInPicturePolicy {
    fun isCallRoute(route: String?): Boolean =
        route == Routes.INCOMING_CALL || route?.startsWith("call/") == true
}

/** Activity 没有公开的 PiP 参数 getter；记录最后一次实际下发的 autoEnter 供设备测试断言。 */
internal object CallPictureInPictureProbe {
    @Volatile
    var lastAppliedAutoEnter: Boolean? = null
        private set

    fun record(value: Boolean) {
        lastAppliedAutoEnter = value
    }

    fun reset() {
        lastAppliedAutoEnter = null
    }
}

private fun Activity.callPipParams(autoEnter: Boolean): PictureInPictureParams =
    PictureInPictureParams.Builder()
        .setAspectRatio(Rational(16, 9))
        .apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val rect = Rect()
                window.decorView.getGlobalVisibleRect(rect)
                setAutoEnterEnabled(autoEnter).setSourceRectHint(rect)
            }
        }
        .build()

private fun Activity.supportsCallPip(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

internal fun Activity.enterCallPictureInPicture() {
    if (!supportsCallPip()) return
    runCatching { enterPictureInPictureMode(callPipParams(autoEnter = true)) }
}

/** 随路由实时更新 autoEnter：只有通话页允许 HOME 自动进 PiP，其它页面必须复位 false。 */
internal fun Activity.updateCallPictureInPictureAutoEnter(inCall: Boolean) {
    if (!supportsCallPip() || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    runCatching { setPictureInPictureParams(callPipParams(autoEnter = inCall)) }
        .onSuccess { CallPictureInPictureProbe.record(inCall) }
}

/**
 * 挂断/离开通话页时关闭已经存在的 PiP 小窗。`setAutoEnterEnabled(false)` 只阻止下一次
 * HOME 自动进入，不会退出当前小窗；Activity 结束是系统提供的退出 PiP 途径。
 */
internal fun Activity.dismissCallPictureInPictureIfNeeded() {
    if (isInPictureInPictureMode) finishAndRemoveTask()
}

@Composable
internal fun CallPictureInPictureRouteEffect(route: String?) {
    val activity = LocalActivity.current ?: return
    val inCall = CallPictureInPicturePolicy.isCallRoute(route)
    LaunchedEffect(activity, inCall) {
        activity.updateCallPictureInPictureAutoEnter(inCall)
        if (!inCall) activity.dismissCallPictureInPictureIfNeeded()
    }
}

/** CallScreen 的显式 PiP 入口同样要在离开页面时复位，避免 autoEnter 残留。 */
@Composable
internal fun CallScreenPictureInPictureLifecycle() {
    val activity = LocalActivity.current ?: return
    DisposableEffect(activity) {
        onDispose { activity.updateCallPictureInPictureAutoEnter(false) }
    }
}
