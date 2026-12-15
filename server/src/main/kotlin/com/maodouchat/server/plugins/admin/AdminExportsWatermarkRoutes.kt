package com.maodouchat.server.plugins

import com.maodouchat.server.model.*
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/** B14：水印提取执行时间上限（毫秒），超时返回 504。 */
private const val WATERMARK_EXTRACT_TIMEOUT_MS = 30_000L

/** 管理后台运维域：盲水印提取（从 AdminExportsOpsRoutes 按域拆出）。 */
internal fun Route.configureAdminExportsWatermarkRoutes() {
post("/watermark/extract") {
    if (!call.isAdminUser()) return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("需要管理员权限"))
    val adminId = call.requireUserId()
    // receiveBoundedText 在 Content-Length 或实际读取超过上限时返回 null，这里必须回 413；
    // 原实现把 null 变成空串后再判 length > MAX，413 分支永远不可达。
    val bodyText = try {
        call.receiveBoundedText(MAX_ADMIN_WATERMARK_BODY_CHARS)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
    if (bodyText == null) {
        return@post call.respond(HttpStatusCode.PayloadTooLarge, ErrorResponse("请求体过大"))
    }
    val imageB64 = parseAdminWatermarkImageBase64(bodyText)
    if (imageB64.isBlank()) {
        return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("imageBase64_required"))
    }
    // B14：水印提取为 CPU 密集（DWT+SVD / DCT-QIM），异步到 Default 线程池，
    // 并用超时兜底，避免阻塞 Ktor 事件循环、恶意大图拖垮请求线程。
    val result = try {
        withContext(Dispatchers.Default) {
            withTimeout(WATERMARK_EXTRACT_TIMEOUT_MS) {
                com.maodouchat.server.watermark.AdminWatermarkExtractor.extractFromBase64(
                    imageB64,
                    currentCoroutineContext(),
                )
            }
        }
    } catch (_: TimeoutCancellationException) {
        return@post call.respond(HttpStatusCode.GatewayTimeout, ErrorResponse("水印提取超时，请重试"))
    } catch (cancelled: CancellationException) {
        throw cancelled
    }
    recordAdminAudit(
        actorId = adminId,
        action = "watermark_extract",
        detail = "found=${result.found};msg=${result.message};hex=${result.payloadHex.orEmpty().take(24)}"
    )
    call.respond(
        WatermarkExtractResponse(
            found = result.found,
            payloadHex = result.payloadHex.orEmpty(),
            width = result.width,
            height = result.height,
            message = result.message,
            notes = "payload is FNV-1a48 of userId|chatId|deviceHint; visible tiles also embed wall-clock time"
        )
    )
}
}
