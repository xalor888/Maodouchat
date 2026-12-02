package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.core.model.UserFacingErrorPolicy
import kotlinx.coroutines.CancellationException

/**
 * 出错提示只给用户能理解的一句话，绝不把 `Throwable.message` 原样贴到横幅上。
 *
 * `ApiException.message` 就是服务端错误体的 `error` 字段（`ApiExceptionModels.kt` 构造时
 * `Exception(serverMessage)`），可能是 `secret_chat_disabled` 这类内部码，也可能是开发环境
 * StatusPages 拼进去的异常细节；AI 链路则是 `模型接口 400: {原始 JSON}`。这些都不是文案。
 * D2 的教训：内部码直出会与同一屏的其它提示互相矛盾。
 */
internal fun userFacingErrorCopy(error: Throwable, fallback: String): String =
    UserFacingErrorPolicy.resolve(error, fallback)

/**
 * `ChatPinStarController` 把 `error.message` 直接写进横幅；domain/conversation 不在本轮
 * 可改边界内，因此在 app 侧网关统一过滤：内部码/异常细节换成无 message 的异常，让
 * controller 落到它自己的本地化兜底；中文人话保留。
 */
internal fun sanitizePinStarFailure(error: Throwable): Throwable {
    if (error is CancellationException) return error
    val raw = error.message?.trim()
    if (raw.isNullOrEmpty() || UserFacingErrorPolicy.isSafeUserCopy(raw)) return error
    return Exception().apply { initCause(error) }
}

internal fun <T> Result<T>.sanitizePinStarFailure(): Result<T> {
    val failure = exceptionOrNull() ?: return this
    val sanitized = sanitizePinStarFailure(failure)
    return if (sanitized === failure) this else Result.failure(sanitized)
}
