package com.maodouchat.core.model

import org.json.JSONObject

/**
 * Mini App **双向最小 `postMessage` bridge** 的纯逻辑（白名单 + 输入消毒 + 安全事件脚本）。
 *
 * 设计边界（刻意收得很窄）：
 * - **页面 → 宿主**：只认两种消息：`{"type":"close"}`（关闭小程序）与 `{"type":"setTitle","title":"…"}`（改标题）；
 *   其它 type 一律忽略；消息体有长度上限；标题剥控制字符并截断；
 * - **宿主 → 页面**：只下发非敏感界面事件（`ready`、`themeChanged`，仅含 `"light"`/`"dark"`），
 *   通过 `window.dispatchEvent(new CustomEvent('maodouchat:host', { detail }))` 投递；
 *   不传 token、不传用户隐私数据。
 *
 * 宿主在 WebView 里以 `MaodouchatMiniApp.postMessage(json)` 暴露，双向收发前都会校验
 * 顶层文档仍在入口 host 上（`BotMiniAppPolicy.isNavigationAllowed`）。
 */
object MiniAppBridgePolicy {
    const val BRIDGE_NAME = "MaodouchatMiniApp"
    const val HOST_EVENT_NAME = "maodouchat:host"
    const val MAX_MESSAGE_CHARS = 2_048
    const val MAX_TITLE_CHARS = 40

    sealed interface HostMessage {
        data object Close : HostMessage
        data class SetTitle(val title: String) : HostMessage
    }

    sealed interface ClientEvent {
        data class Ready(val scheme: String) : ClientEvent
        data class ThemeChanged(val scheme: String) : ClientEvent
    }

    /** 解析页面发来的消息；不认识/超长/坏 JSON → null（宿主忽略）。 */
    fun parseHostMessage(raw: String?): HostMessage? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.length > MAX_MESSAGE_CHARS) return null
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        return when (obj.optString("type").trim()) {
            "close" -> HostMessage.Close
            "setTitle" -> {
                val title = sanitizeTitle(obj.optString("title"))
                if (title.isEmpty()) null else HostMessage.SetTitle(title)
            }
            else -> null
        }
    }

    /** 构造宿主 → 页面的 `CustomEvent` JS 脚本（白名单枚举值 + 确定性键序，无注入面）。 */
    fun buildHostEventScript(event: ClientEvent): String {
        val (type, scheme) = when (event) {
            is ClientEvent.Ready -> "ready" to sanitizeScheme(event.scheme)
            is ClientEvent.ThemeChanged -> "themeChanged" to sanitizeScheme(event.scheme)
        }
        return "window.dispatchEvent(new CustomEvent('$HOST_EVENT_NAME',{detail:{\"type\":\"$type\",\"scheme\":\"$scheme\"}}));"
    }

    /** 只接受 `"dark"` / `"light"`，其余一律回落 `"light"`。 */
    fun sanitizeScheme(raw: String?): String =
        if (raw?.trim()?.equals("dark", ignoreCase = true) == true) "dark" else "light"

    /** 剥控制字符、压空白、截断到 [MAX_TITLE_CHARS]。 */
    fun sanitizeTitle(raw: String?): String =
        raw.orEmpty().filterNot { it.isISOControl() }.trim().take(MAX_TITLE_CHARS)
}
