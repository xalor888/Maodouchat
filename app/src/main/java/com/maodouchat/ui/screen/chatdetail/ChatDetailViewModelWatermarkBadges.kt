package com.maodouchat.ui.screen.chatdetail

import android.app.Application
import android.content.Context
import androidx.lifecycle.viewModelScope
import com.maodouchat.core.model.Message
import com.maodouchat.watermark.InboundTextWatermarkInspector
import com.maodouchat.watermark.InboundWatermarkBadgeResolver
import com.maodouchat.watermark.WatermarkInspection
import com.maodouchat.watermark.WatermarkKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 构造惰性打开本机 [WatermarkKeyStore] 的接收侧水印徽标解析器。
 *
 * 与 `TextWatermarkPolicyFactory` 保持同一性能口径：不在装配期打开 Keystore / `EncryptedSharedPreferences`，
 * 只有当消息正文确实包含 `mw/1` 零宽帧并触发 `kid` 查询时才初始化加密存储。
 */
internal fun createInboundWatermarkBadgeResolver(context: Context): InboundWatermarkBadgeResolver {
    val appContext = context.applicationContext
    val keyStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        WatermarkKeyStore.create(appContext)
    }
    val inspector = InboundTextWatermarkInspector(keyResolver = { kid -> keyStore.getKey(kid) })
    return InboundWatermarkBadgeResolver(inspector)
}

/**
 * 在后台线程批量解析时间线消息的可验证溯源水印元数据。
 *
 * 过滤规则复用 [pluginBadgePlainText]：仅检验 `TEXT` / `MARKDOWN` 且非空、非 Signal 密文信封、
 * 非解密失败占位的明文消息。
 */
internal fun computeWatermarkBadges(
    messages: List<Message>,
    resolver: InboundWatermarkBadgeResolver,
): Map<String, WatermarkInspection> {
    if (messages.isEmpty()) return emptyMap()
    val result = LinkedHashMap<String, WatermarkInspection>()
    for (message in messages) {
        val plainText = pluginBadgePlainText(message) ?: continue
        val inspection = resolver.resolveInspection(message.id, plainText) ?: continue
        result[message.id] = inspection
    }
    return if (result.isEmpty()) emptyMap() else result
}

/**
 * 订阅消息列表，在 [Dispatchers.Default] 后台线程按 `(messageId, contentHash)` 增量校验
 * `mw/1` 文本水印并写入 `watermarkBadges` StateFlow。
 *
 * 组合期仅读只读快照字段，零重算、零持锁、零主线程解码或 Keystore I/O。
 *
 * 当前无独立「显示水印徽标」设置项（既有 `TextWatermarkPreferences` 仅控制出站水印嵌入），
 * 因此默认始终检验并展示本机密钥可验证的水印徽标。
 */
internal fun ChatDetailViewModel.observeWatermarkBadges() {
    val resolver = createInboundWatermarkBadgeResolver(getApplication<Application>())
    viewModelScope.launch {
        combine(
            uiState.map { it.messages }.distinctUntilChanged(),
            InboundWatermarkBadgeResolver.peerKeyUpdates
                .onEach { resolver.clear() }
                .onStart { emit(Unit) },
        ) { messages, _ -> messages }
            .map { messages -> computeWatermarkBadges(messages, resolver) }
            .flowOn(Dispatchers.Default)
            .distinctUntilChanged()
            .collect { badges ->
                _watermarkBadges.update { current ->
                    if (current == badges) current else badges
                }
            }
    }
}
