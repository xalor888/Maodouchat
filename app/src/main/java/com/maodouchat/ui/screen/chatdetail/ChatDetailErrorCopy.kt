package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.core.model.UserFacingErrorPolicy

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
