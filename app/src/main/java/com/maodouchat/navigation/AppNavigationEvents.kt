package com.maodouchat.navigation

import android.util.Log
import com.maodouchat.core.model.IncomingCallWake
import com.maodouchat.core.model.OpenContactsRequest
import com.maodouchat.core.model.OpenMissedCallsRequest
import com.maodouchat.MaodouchatApp
import com.maodouchat.consumeIfStale
import com.maodouchat.util.ClientPrefsSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

object AppNavigationEvents {

    // ---- 未接来电托盘点击 → 会话 Tab ----

    fun missedCallsEvents(): Flow<OpenMissedCallsRequest> = MaodouchatApp.openMissedCallsEvents

    /** 世代过期则消费丢弃并返回 true（调用方直接 return），语义同 [consumeIfStale]。 */
    fun missedCallsIsStale(request: OpenMissedCallsRequest): Boolean =
        consumeIfStale(request, MaodouchatApp::consumeOpenMissedCalls)

    fun consumeMissedCalls(request: OpenMissedCallsRequest) {
        MaodouchatApp.consumeOpenMissedCalls(request)
    }

    // ---- 好友请求/联系人深链 → 联系人 Tab ----

    fun contactsEvents(): Flow<OpenContactsRequest> = MaodouchatApp.openContactsEvents

    fun contactsIsStale(request: OpenContactsRequest): Boolean =
        consumeIfStale(request, MaodouchatApp::consumeOpenContacts)

    fun consumeContacts(request: OpenContactsRequest) {
        MaodouchatApp.consumeOpenContacts(request)
    }

    // ---- 来电唤醒（FCM/系统通知点击 → 触发待处理 offer 轮询） ----

    /** 原 `MaodouchatApp.incomingCallWakeEvents` 的非 ui 访问点。 */
    fun incomingCallWakeEvents(): Flow<IncomingCallWake> =
        MaodouchatApp.incomingCallWakeEvents

    /** 世代过期则消费丢弃并返回 true（调用方直接 return），语义同 [consumeIfStale]。 */
    fun incomingCallWakeIsStale(wake: IncomingCallWake): Boolean =
        consumeIfStale(wake, MaodouchatApp::consumeIncomingCallWake)

    fun consumeIncomingCallWake(wake: IncomingCallWake) {
        MaodouchatApp.consumeIncomingCallWake(wake)
    }

    // ---- 登录成功后的多端偏好同步 ----

    /**
     * 主壳绘制前先拉取多端 UX 偏好（主题/语言），避免用陈旧本地值先画一帧。
     * 原实现内联在 `AuthDestinations` 的 onLoginSuccess 里。
     */
    fun pullAndApplyClientPrefsAsync() {
        MaodouchatApp.instance.applicationScope.launch {
            try {
                ClientPrefsSync.pullAndApply(MaodouchatApp.instance)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("AppNavigationEvents", "post-login client prefs pull failed", error)
            }
        }
    }
}
