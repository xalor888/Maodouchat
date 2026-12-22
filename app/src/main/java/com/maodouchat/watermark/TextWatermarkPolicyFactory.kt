package com.maodouchat.watermark

import android.content.Context
import com.maodouchat.util.TextWatermarkPreferences

/**
 * 按用户开关构造出站 `mw/1` 文本水印策略 [OutboundTextWatermarkPolicy] 的工厂。
 *
 * ## 性能与主线程约束
 * - 开关关闭时直接返回 `null`，不读取 `keyId`，也不触碰 Keystore。
 * - 开关开启时仅从普通 `SharedPreferences` 读取/生成非秘密的 `keyId`（`w1-<hex>`），
 *   **不在装配期调用 [WatermarkKeyStore.create] / `EncryptedSharedPreferences`**，
 *   避免在主线程触发 Android Keystore 同步 I/O。
 * - `WatermarkKeyStore` 实例包裹在 `by lazy(LazyThreadSafetyMode.SYNCHRONIZED)` 闭包中，
 *   推迟到**首次真正发送消息**（调用 `keyProvider`）时才创建并获取/生成 32 字节 HMAC 密钥。
 *
 * ## 开关语义
 * - 默认关闭（[TextWatermarkPreferences.isEnabled] 默认 `false`）。
 * - `keyProvider` 每次执行时再次检查开关状态；即使用户在已缓存网关存活期间关闭开关，
 *   后续消息也会立即跳过嵌入并回退原文，且不会删除已生成的本机密钥。
 */
object TextWatermarkPolicyFactory {

    /**
     * 按当前账号的水印开关构造策略；关闭或无有效 `keyId` 时返回 `null`。
     */
    fun create(context: Context): OutboundTextWatermarkPolicy? = create(
        context = context,
        isEnabled = TextWatermarkPreferences::isEnabled,
        keyIdProvider = TextWatermarkPreferences::getOrCreateActiveKeyId,
        keyStoreFactory = WatermarkKeyStore::create,
        distributionStoreFactory = WatermarkKeyDistributionStore::create,
    )

    /**
     * 可注入依赖的工厂重载，便于单测验证关闭返回 `null`、开启返回有效策略、
     * `keyStoreFactory` / `distributionStoreFactory` 的惰性创建行为以及首次 `kw/1` 分发。
     */
    internal fun create(
        context: Context,
        isEnabled: (Context) -> Boolean,
        keyIdProvider: (Context) -> String,
        keyStoreFactory: (Context) -> WatermarkKeyStore,
        distributionStoreFactory: (Context) -> WatermarkKeyDistributionStore = WatermarkKeyDistributionStore::create,
    ): OutboundTextWatermarkPolicy? {
        val appContext = context.applicationContext
        if (!isEnabled(appContext)) return null
        val keyId = keyIdProvider(appContext).takeIf { it.isNotBlank() } ?: return null
        val keyStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
            keyStoreFactory(appContext)
        }
        val distributionStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
            distributionStoreFactory(appContext)
        }
        return OutboundTextWatermarkPolicy(
            enabled = true,
            keyProvider = {
                if (!isEnabled(appContext)) null else keyStore.getOrCreateKey(keyId)
            },
            keyId = keyId,
            distributionStoreProvider = { distributionStore },
        )
    }
}
