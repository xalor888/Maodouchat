package com.maodouchat.ui.screen.settings

import android.annotation.SuppressLint
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import com.maodouchat.R
import com.maodouchat.core.model.BotMiniAppPolicy
import com.maodouchat.core.model.MiniAppBridgePolicy
import com.maodouchat.session.CurrentSession
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * **Bot Mini App 客户端容器**（WebView）。
 *
 * 服务端只负责签发 `initData` 与给出入口 `webAppUrl`；这里做三件事：
 * 1. `POST /api/bots/{botId}/webapp-session` 取会话；
 * 2. `BotMiniAppPolicy.buildLaunchUrl` 把 `initData` 放进 **fragment**（`#initData=…`）——
 *    fragment 不会随 HTTP 请求发给站点，也不会进服务端访问日志；
 * 3. 用 `AndroidView + WebView` 加载。
 *
 * 入口地址只认 https（`BotMiniAppPolicy.isLaunchableUrl`）；未配置入口（`webAppUrl == null`）
 * 是"该 bot 没有小程序"，与"会话签发失败"分开提示。
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BotMiniAppScreen(
    botId: String,
    botName: String = "",
    onBack: () -> Unit,
) {
    var phase by remember(botId) { mutableStateOf<MiniAppPhase>(MiniAppPhase.Loading) }
    // 页面可通过 bridge 的 `setTitle` 改标题；null = 用 bot 名（或默认标题）。
    var titleOverride by remember(botId) { mutableStateOf<String?>(null) }

    LaunchedEffect(botId) {
        phase = MiniAppPhase.Loading
        try {
            if (!CurrentSession.hasSession()) {
                phase = MiniAppPhase.Failed(MiniAppFailure.SESSION)
                return@LaunchedEffect
            }
            val result = withContext(Dispatchers.IO) {
                com.maodouchat.data.repository.BotNetworkRepository().createWebAppSession(botId = botId)
            }
            result.onSuccess { raw ->
                val session = BotMiniAppPolicy.parseSession(raw)
                if (session == null) {
                    phase = MiniAppPhase.Failed(MiniAppFailure.PARSE)
                } else if (session.webAppUrl == null) {
                    phase = MiniAppPhase.NoEntry
                } else {
                    val launch = BotMiniAppPolicy.buildLaunchUrl(session.webAppUrl, session.initData)
                    phase = if (launch == null) MiniAppPhase.Failed(MiniAppFailure.BAD_URL) else MiniAppPhase.Ready(launch)
                }
            }.onFailure {
                phase = MiniAppPhase.Failed(MiniAppFailure.NETWORK)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            phase = MiniAppPhase.Failed(MiniAppFailure.NETWORK)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(titleOverride ?: botName.ifBlank { stringResource(R.string.bot_miniapp_title) }) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.common_back),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
    ) { padding ->
        when (val current = phase) {
            MiniAppPhase.Loading -> Column(
                modifier = Modifier.fillMaxSize().padding(padding).padding(MaodouDesign.Spacing.lg),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Text(
                    stringResource(R.string.bot_miniapp_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            MiniAppPhase.NoEntry -> MiniAppMessage(
                padding = padding,
                text = stringResource(R.string.bot_miniapp_no_entry),
                actionLabel = stringResource(R.string.common_back),
                onAction = onBack,
            )

            is MiniAppPhase.Failed -> MiniAppMessage(
                padding = padding,
                text = stringResource(
                    when (current.reason) {
                        MiniAppFailure.SESSION -> R.string.bot_miniapp_failed_session
                        MiniAppFailure.PARSE -> R.string.bot_miniapp_failed_parse
                        MiniAppFailure.BAD_URL -> R.string.bot_miniapp_failed_bad_url
                        MiniAppFailure.NETWORK -> R.string.bot_miniapp_failed_network
                    },
                ),
                actionLabel = stringResource(R.string.common_back),
                onAction = onBack,
            )

            is MiniAppPhase.Ready -> {
                // **只加载一次**：不能用 `web.url != launchUrl` 判断——页面内跳转/重定向后
                // `web.url` 会变，那样每次重组都会把用户拽回入口页（来回弹）。
                // 用 remembered 的 `loadedUrl` 记住"已经为哪个地址调用过 loadUrl"。
                val loadedUrl = remember { mutableStateOf<String?>(null) }
                val webRef = remember { mutableStateOf<WebView?>(null) }
                val currentScheme = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) "dark" else "light"
                val latestScheme = remember { mutableStateOf(currentScheme) }
                latestScheme.value = currentScheme
                LaunchedEffect(currentScheme, webRef.value) {
                    val web = webRef.value ?: return@LaunchedEffect
                    if (BotMiniAppPolicy.isNavigationAllowed(current.launchUrl, web.url)) {
                        web.evaluateJavascript(
                            MiniAppBridgePolicy.buildHostEventScript(
                                MiniAppBridgePolicy.ClientEvent.ThemeChanged(currentScheme),
                            ),
                            null,
                        )
                    }
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    factory = { context ->
                        WebView(context).apply {
                            webRef.value = this
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            // **容器内只允许同 host 的 https 导航**（`BotMiniAppPolicy.isNavigationAllowed`）：
                            // 此前只判 `https://` 前缀，任何第三方 https 页面都能在带着会话的容器里打开。
                            // 外链一律拦下（返回 true = 由宿主接管；宿主不打开，保持当前页）。
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: android.webkit.WebResourceRequest?,
                                ): Boolean {
                                    val target = request?.url?.toString()
                                    return !BotMiniAppPolicy.isNavigationAllowed(current.launchUrl, target)
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    // 仅在仍停留在入口 host 时下发 ready（含当前亮暗主题，不含任何敏感数据）
                                    if (view != null && BotMiniAppPolicy.isNavigationAllowed(current.launchUrl, url)) {
                                        view.evaluateJavascript(
                                            MiniAppBridgePolicy.buildHostEventScript(
                                                MiniAppBridgePolicy.ClientEvent.Ready(latestScheme.value),
                                            ),
                                            null,
                                        )
                                    }
                                }
                            }
                            // **页面 → 宿主的最小 `postMessage` bridge**：只认 `close` 与 `setTitle`
                            // （`MiniAppBridgePolicy` 白名单 + 消毒），不回传任何宿主数据。
                            // 回调跑在 WebView 的 JavaBridge 线程上 → 切回主线程再改 Compose 状态。
                            val host = this
                            addJavascriptInterface(
                                object {
                                    @android.webkit.JavascriptInterface
                                    fun postMessage(raw: String?) {
                                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                                            // 来源校验：只认顶层文档仍在入口 host 上的消息
                                            if (!BotMiniAppPolicy.isNavigationAllowed(current.launchUrl, host.url)) {
                                                return@post
                                            }
                                            when (val msg = MiniAppBridgePolicy.parseHostMessage(raw)) {
                                                is MiniAppBridgePolicy.HostMessage.Close -> onBack()
                                                is MiniAppBridgePolicy.HostMessage.SetTitle -> titleOverride = msg.title
                                                null -> Unit
                                            }
                                        }
                                    }
                                },
                                MiniAppBridgePolicy.BRIDGE_NAME,
                            )
                        }
                    },
                    update = { web ->
                        if (loadedUrl.value != current.launchUrl) {
                            loadedUrl.value = current.launchUrl
                            web.loadUrl(current.launchUrl)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun MiniAppMessage(
    padding: androidx.compose.foundation.layout.PaddingValues,
    text: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(padding).padding(MaodouDesign.Spacing.lg),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onAction) { Text(actionLabel) }
    }
}

internal sealed class MiniAppPhase {
    data object Loading : MiniAppPhase()
    data object NoEntry : MiniAppPhase()
    data class Ready(val launchUrl: String) : MiniAppPhase()
    data class Failed(val reason: MiniAppFailure) : MiniAppPhase()
}

internal enum class MiniAppFailure { SESSION, PARSE, BAD_URL, NETWORK }
