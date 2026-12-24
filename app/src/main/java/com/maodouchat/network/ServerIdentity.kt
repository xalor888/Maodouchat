package com.maodouchat.network

import androidx.core.content.edit
import com.maodouchat.core.model.ServerInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 服务器身份（第三方服务器模式）。
 *
 * 通过公开端点 `GET {base}/api/server/info` 获取当前连接服务器的名称、简介、公告等品牌信息，
 * 供设置页与主界面展示「第三方服务器」身份。跨域切换服务器时旧身份必须清空，
 * 避免把 A 服务器的名称展示在 B 服务器的会话上。
 */
object ServerIdentity {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _current = MutableStateFlow<ServerInfo?>(null)
    val current: StateFlow<ServerInfo?> = _current.asStateFlow()

    /** 当前是否第三方服务器模式（运行时自定义地址，区别于编译期官方默认）。 */
    val isThirdPartyServer: Boolean get() = ApiConfig.isUsingRuntimeServer

    /** 异步刷新；App 启动与服务器切换后调用。 */
    fun refreshAsync() {
        scope.launch { refresh() }
    }

    suspend fun refresh(baseUrl: String = ApiConfig.BASE_URL): ServerInfo? = withContext(Dispatchers.IO) {
        val normalized = baseUrl.trim().trimEnd('/')
        // 域名已变化：先丢弃旧身份，避免跨服务器串显
        if (_current.value?.baseUrl != normalized) _current.value = null
        fetch(normalized)?.also { info -> _current.value = info }
    }

    fun clear() {
        _current.value = null
    }

    // 首页第三方服务器提醒「我知道了」记录，按服务器地址隔离，
    // 换到另一个第三方服务器会重新提醒
    private const val ACK_PREF_NAME = "server_identity_ack_prefs"
    private const val ACK_KEY = "acknowledged_base_urls"

    fun isWarningAcknowledged(context: android.content.Context, baseUrl: String): Boolean {
        val normalized = baseUrl.trim().trimEnd('/')
        val prefs = context.applicationContext.getSharedPreferences(ACK_PREF_NAME, android.content.Context.MODE_PRIVATE)
        return prefs.getStringSet(ACK_KEY, emptySet()).orEmpty().contains(normalized)
    }

    fun acknowledgeWarning(context: android.content.Context, baseUrl: String) {
        val normalized = baseUrl.trim().trimEnd('/')
        val prefs = context.applicationContext.getSharedPreferences(ACK_PREF_NAME, android.content.Context.MODE_PRIVATE)
        val set = prefs.getStringSet(ACK_KEY, emptySet()).orEmpty().toMutableSet()
        set.add(normalized)
        prefs.edit { putStringSet(ACK_KEY, set) }
    }

    /** 拉取指定地址的服务器身份；网络失败/非 Maodouchat 服务返回 null。 */
    fun fetch(baseUrl: String): ServerInfo? = runCatching {
        val normalized = baseUrl.trim().trimEnd('/')
        val connection = URL("$normalized/api/server/info").openConnection() as HttpURLConnection
        connection.connectTimeout = 5_000
        connection.readTimeout = 5_000
        connection.requestMethod = "GET"
        try {
            if (connection.responseCode !in 200..299) return@runCatching null
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            ServerInfo(
                name = json.optString("name", "").take(60).ifBlank { "Maodouchat Server" },
                description = json.optString("description", "").take(500),
                announcement = json.optString("announcement", "").take(1000),
                contactUrl = json.optString("contactUrl", "").take(300),
                version = json.optString("version", "").take(40),
                registrationOpen = json.optBoolean("registrationOpen", true),
                // 旧服务端没有 features → 全部按可用处理（不能因为字段缺失就隐藏功能）
                botFeaturesAvailable = json.optJSONObject("features")?.optBoolean("bots", true) ?: true,
                developerFeaturesAvailable = json.optJSONObject("features")?.optBoolean("developer", true) ?: true,
                adminFeaturesAvailable = json.optJSONObject("features")?.optBoolean("admin", true) ?: true,
                baseUrl = normalized
            )
        } finally {
            connection.disconnect()
        }
    }.getOrNull()
}
