package com.maodouchat.core.model

import org.json.JSONObject

/**
 * Mini App **页面 → 宿主**的最小 `postMessage` bridge 的纯逻辑（白名单 + 输入消毒）。
 *
 * 设计边界（刻意收得很窄）：
 * - 只认两种消息：`{"type":"close"}`（关闭小程序）与 `{"type":"setTitle","title":"…"}`（改标题）；
 * - 其它 type 一律忽略；消息体有长度上限；标题剥控制字符并截断；
 * - **不回传任何宿主数据**，也不做任何求值——页面对宿主的全部影响力就是这两个动作。
 *
 * 宿主在 WebView 里以 `MaodouchatMiniApp.postMessage(json)` 暴露，调用前还会校验
 * 顶层文档仍在入口 host 上（`BotMiniAppPolicy.isNavigationAllowed`）。
 */
object MiniAppBridgePolicy {
    const val BRIDGE_NAME = "MaodouchatMiniApp"
    const val MAX_MESSAGE_CHARS = 2_048
    const val MAX_TITLE_CHARS = 40

    sealed interface HostMessage {
        data object Close : HostMessage
        data class SetTitle(val title: String) : HostMessage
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

    /** 剥控制字符、压空白、截断到 [MAX_TITLE_CHARS]。 */
    fun sanitizeTitle(raw: String?): String =
        raw.orEmpty().filterNot { it.isISOControl() }.trim().take(MAX_TITLE_CHARS)
}
