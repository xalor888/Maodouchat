package com.maodouchat.server.plugins

import com.maodouchat.server.config.ServerConfig
import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.ChannelDirectorySort
import com.maodouchat.server.repository.ChannelVisibilityState
import com.maodouchat.server.repository.PublicChannelMetadata
import com.maodouchat.server.service.CacheService
import com.maodouchat.server.service.ChannelDirectoryService
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isChannelDirectoryEnabled
import com.maodouchat.server.service.isChannelsEnabled
import com.maodouchat.server.service.isIpBlocked
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val PUBLIC_CHANNEL_API_CACHE_SECONDS = 30
private const val PUBLIC_CHANNEL_HTML_CACHE_SECONDS = 60
private const val PUBLIC_CHANNEL_RATE_LIMIT = 60
private const val PUBLIC_DIRECTORY_RATE_LIMIT = 30
private const val PUBLIC_DIRECTORY_MAX_PAGE = 500
private const val RATE_LIMIT_RETRY_AFTER_SECONDS = 60

private fun PublicChannelMetadata.toPublicJson(): JsonObject = buildJsonObject {
    put("id", id)
    put("username", username)
    put("name", name)
    put("description", description)
    put("avatar", avatar)
    put("subscriberCount", subscriberCount)
    put("isEncrypted", isEncrypted)
}

private fun weakEtag(body: String): String = "W/\"${computeETag(body)}\""

private fun matchesIfNoneMatch(header: String?, etag: String): Boolean {
    if (header.isNullOrBlank()) return false
    val normalized = etag.removePrefix("W/").trim()
    return header.split(',').any { candidate ->
        val token = candidate.trim()
        token == "*" || token == etag || token.removePrefix("W/").trim() == normalized
    }
}

private suspend fun ApplicationCall.respondWithEtag(
    body: String,
    contentType: ContentType,
    cacheControl: String,
    robotsTag: String? = null,
) {
    val etag = weakEtag(body)
    response.header(HttpHeaders.CacheControl, cacheControl)
    response.header(HttpHeaders.ETag, etag)
    if (robotsTag != null) response.header("X-Robots-Tag", robotsTag)
    if (matchesIfNoneMatch(request.headers[HttpHeaders.IfNoneMatch], etag)) {
        respond(HttpStatusCode.NotModified)
        return
    }
    respondText(body, contentType, HttpStatusCode.OK)
}

private fun ApplicationCall.applyNoStoreErrorHeaders(retryAfterSeconds: Int? = null) {
    response.header(HttpHeaders.CacheControl, "no-store")
    response.header("X-Robots-Tag", "noindex, nofollow")
    if (retryAfterSeconds != null) {
        response.header(HttpHeaders.RetryAfter, retryAfterSeconds.toString())
    }
}

/** Anonymous public channel directory, metadata discovery, and lightweight HTML preview endpoints. */
internal fun Route.configurePublicChannelRoutes(
    rateLimiter: BoundedRateLimiter,
    cacheService: CacheService? = null,
    channelDirectoryService: ChannelDirectoryService = ChannelDirectoryService(),
    baseUrlProvider: () -> String = { ServerConfig.baseUrl.trimEnd('/') },
) {
    get("/api/public/channels") {
        if (!rateLimiter.acquire("channel_dir:${call.remoteHost()}", maxPerMinute = PUBLIC_DIRECTORY_RATE_LIMIT)) {
            call.applyNoStoreErrorHeaders(retryAfterSeconds = RATE_LIMIT_RETRY_AFTER_SECONDS)
            call.respond(
                HttpStatusCode.TooManyRequests,
                ErrorResponse(
                    "请求过于频繁，请稍后再试",
                    code = "RATE_LIMITED",
                    retryAfterSeconds = RATE_LIMIT_RETRY_AFTER_SECONDS.toLong(),
                ),
            )
            return@get
        }
        if (!RuntimeConfigService.isChannelsEnabled()) {
            call.applyNoStoreErrorHeaders()
            call.respond(
                HttpStatusCode.Forbidden,
                ErrorResponse("频道功能已关闭，请联系管理员", code = "CHANNELS_DISABLED"),
            )
            return@get
        }
        if (!RuntimeConfigService.isChannelDirectoryEnabled()) {
            call.applyNoStoreErrorHeaders()
            call.respond(
                HttpStatusCode.Forbidden,
                ErrorResponse("公开频道目录已关闭", code = "CHANNEL_DIRECTORY_DISABLED"),
            )
            return@get
        }
        val query = channelDirectoryService.normalizeQuery(call.request.queryParameters["q"])
        if (query == null) {
            call.applyNoStoreErrorHeaders()
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("搜索关键词无效"))
            return@get
        }
        val sort = channelDirectoryService.parseSort(call.request.queryParameters["sort"])
        if (sort == null) {
            call.applyNoStoreErrorHeaders()
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("排序参数无效"))
            return@get
        }
        val limit = (call.request.queryParameters["limit"]?.toIntOrNull()
            ?: ChannelDirectoryService.DEFAULT_DIRECTORY_LIMIT)
            .coerceIn(1, ChannelDirectoryService.MAX_DIRECTORY_LIMIT)
        val offset = (call.request.queryParameters["offset"]?.toIntOrNull() ?: 0)
            .coerceIn(0, ChannelDirectoryService.MAX_DIRECTORY_OFFSET)
        val page = channelDirectoryService.listPublicChannels(
            query = query,
            sort = sort,
            limit = limit,
            offset = offset,
            cacheService = cacheService,
        )
        val payload = buildJsonObject {
            put("ok", true)
            put("channels", buildJsonArray {
                page.channels.forEach { add(it.toPublicJson()) }
            })
            put("total", page.total)
            put("limit", page.limit)
            put("offset", page.offset)
            put("query", page.query)
            put("sort", page.sort.wireValue)
        }.toString()
        call.respondWithEtag(
            body = payload,
            contentType = ContentType.Application.Json,
            cacheControl = "public, max-age=$PUBLIC_CHANNEL_API_CACHE_SECONDS",
        )
    }

    get("/api/public/channel/{username}") {
        if (!rateLimiter.acquire("channel:${call.remoteHost()}", maxPerMinute = PUBLIC_CHANNEL_RATE_LIMIT)) {
            call.applyNoStoreErrorHeaders(retryAfterSeconds = RATE_LIMIT_RETRY_AFTER_SECONDS)
            call.respond(
                HttpStatusCode.TooManyRequests,
                ErrorResponse(
                    "请求过于频繁，请稍后再试",
                    code = "RATE_LIMITED",
                    retryAfterSeconds = RATE_LIMIT_RETRY_AFTER_SECONDS.toLong(),
                ),
            )
            return@get
        }
        if (!RuntimeConfigService.isChannelsEnabled()) {
            call.applyNoStoreErrorHeaders()
            call.respond(
                HttpStatusCode.Forbidden,
                ErrorResponse("频道功能已关闭，请联系管理员", code = "CHANNELS_DISABLED"),
            )
            return@get
        }
        val username = parseProfileUsername(call.parameters, "username")
        if (!channelDirectoryService.isValidUsername(username)) {
            call.applyNoStoreErrorHeaders()
            call.respond(HttpStatusCode.BadRequest, ErrorResponse("用户名无效"))
            return@get
        }
        val record = channelDirectoryService.findPublicChannelRecord(username, cacheService = cacheService)
        if (record == null) {
            call.applyNoStoreErrorHeaders()
            call.respond(HttpStatusCode.NotFound, ErrorResponse("频道不存在"))
            return@get
        }
        val payload = buildJsonObject {
            put("ok", true)
            put("channel", record.metadata.toPublicJson())
        }.toString()
        val isHidden = record.visibility == ChannelVisibilityState.HIDDEN
        call.respondWithEtag(
            body = payload,
            contentType = ContentType.Application.Json,
            cacheControl = if (isHidden) "private, no-cache" else "public, max-age=$PUBLIC_CHANNEL_API_CACHE_SECONDS",
            robotsTag = if (isHidden) "noindex, nofollow" else null,
        )
    }

    get("/channels") {
        val baseUrl = baseUrlProvider()
        if (RuntimeConfigService.isIpBlocked(call.remoteHost())) {
            call.applyNoStoreErrorHeaders()
            call.respondText(
                buildChannelDirectoryPage(null, baseUrl, "", ChannelDirectorySort.POPULAR, 1, "禁止访问"),
                ContentType.Text.Html,
                HttpStatusCode.Forbidden,
            )
            return@get
        }
        if (!rateLimiter.acquire("channel_dir_page:${call.remoteHost()}", maxPerMinute = PUBLIC_DIRECTORY_RATE_LIMIT)) {
            call.applyNoStoreErrorHeaders(retryAfterSeconds = RATE_LIMIT_RETRY_AFTER_SECONDS)
            call.respondText(
                buildChannelDirectoryPage(null, baseUrl, "", ChannelDirectorySort.POPULAR, 1, "请求过于频繁，请稍后再试"),
                ContentType.Text.Html,
                HttpStatusCode.TooManyRequests,
            )
            return@get
        }
        if (!RuntimeConfigService.isChannelsEnabled()) {
            call.applyNoStoreErrorHeaders()
            call.respondText(
                buildChannelDirectoryPage(null, baseUrl, "", ChannelDirectorySort.POPULAR, 1, "频道功能已关闭"),
                ContentType.Text.Html,
                HttpStatusCode.Forbidden,
            )
            return@get
        }
        if (!RuntimeConfigService.isChannelDirectoryEnabled()) {
            call.applyNoStoreErrorHeaders()
            call.respondText(
                buildChannelDirectoryPage(null, baseUrl, "", ChannelDirectorySort.POPULAR, 1, "频道目录已关闭"),
                ContentType.Text.Html,
                HttpStatusCode.Forbidden,
            )
            return@get
        }
        val query = channelDirectoryService.normalizeQuery(call.request.queryParameters["q"])
        val sort = channelDirectoryService.parseSort(call.request.queryParameters["sort"])
        if (query == null || sort == null) {
            call.applyNoStoreErrorHeaders()
            call.respondText(
                buildChannelDirectoryPage(null, baseUrl, "", ChannelDirectorySort.POPULAR, 1, "参数无效"),
                ContentType.Text.Html,
                HttpStatusCode.BadRequest,
            )
            return@get
        }
        val currentPage = (call.request.queryParameters["page"]?.toIntOrNull() ?: 1)
            .coerceIn(1, PUBLIC_DIRECTORY_MAX_PAGE)
        val limit = ChannelDirectoryService.DEFAULT_DIRECTORY_LIMIT
        val offset = (currentPage - 1) * limit
        val page = channelDirectoryService.listPublicChannels(
            query = query,
            sort = sort,
            limit = limit,
            offset = offset,
            cacheService = cacheService,
        )
        val html = buildChannelDirectoryPage(
            page = page,
            baseUrl = baseUrl,
            query = query,
            sort = sort,
            currentPage = currentPage,
            error = null,
        )
        call.respondWithEtag(
            body = html,
            contentType = ContentType.Text.Html,
            cacheControl = "public, max-age=$PUBLIC_CHANNEL_HTML_CACHE_SECONDS",
            robotsTag = if (query.isNotBlank() || currentPage > 1) "noindex, follow" else null,
        )
    }

    get("/ch/{username}") {
        val baseUrl = baseUrlProvider()
        if (RuntimeConfigService.isIpBlocked(call.remoteHost())) {
            call.applyNoStoreErrorHeaders()
            call.respondText(
                buildChannelPage(null, baseUrl, "禁止访问", noIndex = true),
                ContentType.Text.Html,
                HttpStatusCode.Forbidden,
            )
            return@get
        }
        if (!rateLimiter.acquire("channel_page:${call.remoteHost()}", maxPerMinute = PUBLIC_CHANNEL_RATE_LIMIT)) {
            call.applyNoStoreErrorHeaders(retryAfterSeconds = RATE_LIMIT_RETRY_AFTER_SECONDS)
            call.respondText(
                buildChannelPage(null, baseUrl, "请求过于频繁，请稍后再试", noIndex = true),
                ContentType.Text.Html,
                HttpStatusCode.TooManyRequests,
            )
            return@get
        }
        if (!RuntimeConfigService.isChannelsEnabled()) {
            call.applyNoStoreErrorHeaders()
            call.respondText(
                buildChannelPage(null, baseUrl, "频道功能已关闭", noIndex = true),
                ContentType.Text.Html,
                HttpStatusCode.Forbidden,
            )
            return@get
        }
        val username = parseProfileUsername(call.parameters, "username")
        if (!channelDirectoryService.isValidUsername(username)) {
            call.applyNoStoreErrorHeaders()
            call.respondText(
                buildChannelPage(null, baseUrl, "频道用户名无效", noIndex = true),
                ContentType.Text.Html,
                HttpStatusCode.BadRequest,
            )
            return@get
        }
        val record = channelDirectoryService.findPublicChannelRecord(username, cacheService = cacheService)
        if (record == null) {
            call.applyNoStoreErrorHeaders()
            call.respondText(
                buildChannelPage(null, baseUrl, "频道不存在", noIndex = true),
                ContentType.Text.Html,
                HttpStatusCode.NotFound,
            )
            return@get
        }
        val isHidden = record.visibility == ChannelVisibilityState.HIDDEN
        val html = buildChannelPage(
            channel = record.metadata,
            baseUrl = baseUrl,
            error = null,
            noIndex = isHidden,
        )
        call.respondWithEtag(
            body = html,
            contentType = ContentType.Text.Html,
            cacheControl = if (isHidden) "private, no-cache" else "public, max-age=$PUBLIC_CHANNEL_HTML_CACHE_SECONDS",
            robotsTag = if (isHidden) "noindex, nofollow" else null,
        )
    }
}
