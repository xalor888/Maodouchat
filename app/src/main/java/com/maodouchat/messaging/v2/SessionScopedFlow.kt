package com.maodouchat.messaging.v2

import com.maodouchat.core.session.SessionContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/**
 * 把账号计数流绑定到当前登录上下文：未登录直接发空值，绝不拿空 owner 查库；
 * 登录/切号时 flatMapLatest 取消旧查询并按新 owner 重订阅。
 */
internal fun <T> sessionScopedFlow(
    contexts: Flow<SessionContext?>,
    emptyValue: T,
    source: (ownerUserId: String) -> Flow<T>,
): Flow<T> = contexts.flatMapLatest { context ->
    val ownerUserId = context?.ownerUserId?.takeIf(String::isNotBlank)
    if (ownerUserId == null) flowOf(emptyValue) else source(ownerUserId)
}
