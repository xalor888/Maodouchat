package com.maodouchat.crypto

import com.maodouchat.network.ApiService
import kotlinx.coroutines.flow.StateFlow

/**
 * D10：显式身份重置的客户端编排（服务端清空 → 本机丢弃旧身份 → 重新注册为首设备）。
 *
 * 独立成协调器而不是挂回 [SignalProtocol]：后者已在前 20 大源文件里，只许降不许涨。
 * 服务端凭证错误回 403（[com.maodouchat.core.model.ApiException]），不会触发 401 清库。
 */
object SignalIdentityResetCoordinator {

    /** 本机是否处于「PENDING 且无其它 CONFIRMED 设备」的死锁，供 UI 渲染恢复卡片。 */
    fun deviceResetRequiredFlow(protocol: SignalProtocol): StateFlow<Boolean> =
        protocol.context.deviceResetRequired

    suspend fun reset(
        protocol: SignalProtocol,
        token: String,
        password: String,
        userId: String,
    ): Result<Unit> {
        val reset = ApiService.keys.resetDeviceIdentity(token, password)
        if (reset.isFailure) return reset
        val reinitialized = protocol.accountBootstrapper
            .resetLocalIdentityAndReinitialize(token, userId)
        return if (reinitialized) {
            Result.success(Unit)
        } else {
            Result.failure(
                protocol.lastInitializationFailure()
                    ?: IllegalStateException("signal_identity_reset_reinitialize_failed")
            )
        }
    }
}
