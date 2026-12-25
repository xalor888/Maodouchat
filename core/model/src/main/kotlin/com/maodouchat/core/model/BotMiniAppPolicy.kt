package com.maodouchat.core.model

import org.json.JSONObject
import java.net.URLEncoder

/**
 * Bot Mini App 启动策略（纯函数，可单测）。
 *
 * 服务端 `POST /api/bots/{botId}/webapp-session` 签发 `initData` 并带出入口 `webAppUrl`；
 * 客户端要做的事只有两件：**解析响应**、**把 `initData` 挂到入口地址上**。
 */
object BotMiniAppPolicy {
    /** `initData` 放在 URL **fragment** 里（`#initData=…`）：fragment 不会随请求发到站点，
     *  只对页面 JS 可见，也不会进服务端访问日志。 */
    const val INIT_DATA_FRAGMENT_KEY = "initData"

    /** 与服务端 `web_app_url VARCHAR(500)` 对齐。 */
    const val MAX_URL_LENGTH = 500

    data class Session(
        val initData: String,
        val webAppUrl: String?,
        val expiresAt: Long,
    )

    /**
     * 解析 `webapp-session` 响应。
     *
     * 缺 `initData`（或 `ok != true`）→ null：没有票据的会话不能拿去开 WebView。
     * `webAppUrl` 可为 `null`（该 bot 未配置入口）——此时调用方应提示"未配置小程序"而不是当失败。
     */
    fun parseSession(raw: String): Session? {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (!obj.optBoolean("ok", false)) return null
        val initData = obj.optString("initData").trim()
        if (initData.isEmpty()) return null
        val url = if (obj.isNull("webAppUrl")) null else obj.optString("webAppUrl").trim().takeIf { it.isNotEmpty() }
        return Session(initData = initData, webAppUrl = url, expiresAt = obj.optLong("expiresAt", 0L))
    }

    /** 入口地址是否可交给 WebView：**只认 https**，长度有界，且不得已带 fragment（我们要拼 `#initData=`）。 */
    fun isLaunchableUrl(url: String?): Boolean {
        val u = url?.trim().orEmpty()
        if (u.isEmpty() || u.length > MAX_URL_LENGTH) return false
        if (!u.startsWith("https://", ignoreCase = true)) return false
        if (u.contains('#')) return false
        return true
    }

    /**
     * 拼出 WebView 要加载的地址：`<webAppUrl>#initData=<urlencoded>`。
     *
     * 入口不可用（非 https / 过长 / 自带 fragment）或 `initData` 为空 → null。
     */
    fun buildLaunchUrl(webAppUrl: String?, initData: String?): String? {
        if (!isLaunchableUrl(webAppUrl)) return null
        val data = initData?.trim().orEmpty()
        if (data.isEmpty()) return null
        val encoded = URLEncoder.encode(data, "UTF-8").replace("+", "%20")
        return "${webAppUrl!!.trim()}#$INIT_DATA_FRAGMENT_KEY=$encoded"
    }
}
