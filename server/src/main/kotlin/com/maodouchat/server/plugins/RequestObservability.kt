package com.maodouchat.server.plugins

import com.maodouchat.server.config.ServerConfig
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.install
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.util.AttributeKey
import org.slf4j.LoggerFactory
import java.util.UUID

internal const val REQUEST_ID_HEADER = "X-Request-Id"

/** 只接受客户端回传的干净 trace id：8~64 位字母数字与 `._-`，拒绝换行/空格/超长，防日志注入。 */
private val REQUEST_ID_PATTERN = Regex("^[A-Za-z0-9._-]{8,64}$")
private val logger = LoggerFactory.getLogger("RequestObservability")

private val RequestIdAttribute = AttributeKey<String>("MaodouchatRequestId")
private val RequestStartNanosAttribute = AttributeKey<Long>("MaodouchatRequestStartNanos")

internal fun newCorrelationId(): String = UUID.randomUUID().toString()

internal fun sanitizeRequestId(raw: String?): String? = raw?.trim()?.takeIf { REQUEST_ID_PATTERN.matches(it) }

/** 慢请求判定：阈值 <=0 表示关闭；等于阈值也算慢（告警不滞后一毫秒）。 */
internal fun isSlowRequest(durationMs: Long, thresholdMs: Int): Boolean =
    thresholdMs > 0 && durationMs >= thresholdMs

/** 访问日志采样：所有 /api 请求、所有慢请求、所有 4xx/5xx 都记；健康检查与静态资源不记。 */
internal fun shouldLogRequest(isApi: Boolean, slow: Boolean, status: Int): Boolean =
    isApi || slow || status >= 400

/**
 * 当前请求的关联 id：优先用 [RequestObservability] 在 `onCall` 里定好的值，
 * 未安装该插件时（例如只装配 StatusPages 的测试）退化为即时生成。
 * StatusPages 的 500 响应 `code=internal_error:<id>` 与响应头、访问日志因此是同一个 id。
 */
internal fun ApplicationCall.correlationId(): String =
    attributes.getOrNull(RequestIdAttribute) ?: newCorrelationId().also { attributes.put(RequestIdAttribute, it) }

/**
 * 请求级可观测性：trace id + 结构化访问日志 + 慢请求告警。
 *
 * - 每个响应都带 `X-Request-Id`；客户端回传合法值时透传，便于跨端串起一次调用。
 * - 500/4xx 与所有 `/api/` 请求记一行 key=value 日志；健康检查与静态资源不记，避免刷屏。
 * - 超过 [ServerConfig.requestSlowMs] 记 WARN（`http_slow_request`），5xx 额外记 ERROR。
 * - 日志不写查询串与请求头，避免 token/验证码进日志；路径本身与 StatusPages 现有口径一致。
 */
val RequestObservability = createApplicationPlugin("RequestObservability") {
    onCall { call ->
        val requestId = sanitizeRequestId(call.request.headers[REQUEST_ID_HEADER]) ?: newCorrelationId()
        call.attributes.put(RequestIdAttribute, requestId)
        call.attributes.put(RequestStartNanosAttribute, System.nanoTime())
        call.response.headers.append(REQUEST_ID_HEADER, requestId)
    }
    onCallRespond { call, _ ->
        val startedNanos = call.attributes.getOrNull(RequestStartNanosAttribute) ?: return@onCallRespond
        val durationMs = (System.nanoTime() - startedNanos) / 1_000_000
        val status = call.response.status()?.value ?: 200
        // 101 是 WebSocket 握手，真正的长连接不占 handler，不参与耗时统计。
        if (status == 101) return@onCallRespond

        val method = call.request.httpMethod.value
        val path = call.request.path()
        val requestId = call.correlationId()
        val slowThresholdMs = ServerConfig.requestSlowMs
        val slow = isSlowRequest(durationMs, slowThresholdMs)
        val isApi = path.startsWith("/api/")

        if (ServerConfig.requestLogEnabled && shouldLogRequest(isApi, slow, status)) {
            logger.info(
                "http_request method={} path={} status={} durationMs={} requestId={} slow={}",
                method, path, status, durationMs, requestId, slow,
            )
        }
        if (slow) {
            logger.warn(
                "http_slow_request method={} path={} status={} durationMs={} thresholdMs={} requestId={}",
                method, path, status, durationMs, slowThresholdMs, requestId,
            )
        }
        if (status >= 500) {
            logger.error(
                "http_server_error method={} path={} status={} durationMs={} requestId={}",
                method, path, status, durationMs, requestId,
            )
        }
    }
}

fun Application.configureRequestObservability() {
    install(RequestObservability)
}
