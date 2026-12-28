package com.maodouchat.server.plugins

import com.maodouchat.server.repository.ChannelDirectorySort
import com.maodouchat.server.repository.PublicChannelDirectoryPage
import com.maodouchat.server.repository.PublicChannelMetadata
import java.net.URLEncoder
import java.time.Year

private const val MAX_PREVIEW_DESCRIPTION_CHARS = 1200
private const val MAX_DIRECTORY_SNIPPET_CHARS = 160

private val channelPageTokens = Regex("\\{\\{([A-Z0-9_]+)\\}\\}")

private val channelPreviewTemplate: String by lazy {
    loadPublicHtmlTemplate("public/channel.html")
}

private val channelDirectoryTemplate: String by lazy {
    loadPublicHtmlTemplate("public/channels.html")
}

private fun loadPublicHtmlTemplate(resource: String): String =
    Thread.currentThread().contextClassLoader?.getResource(resource)?.readText()
        ?: object {}.javaClass.classLoader.getResource(resource)?.readText()
        ?: ""

/** 完整 HTML 属性/文本转义（& < > " '），公开频道模板必须全量使用。 */
private fun escapeChannelHtml(value: String): String {
    val sb = StringBuilder(value.length + 16)
    for (char in value) {
        when (char) {
            '&' -> sb.append("&amp;")
            '<' -> sb.append("&lt;")
            '>' -> sb.append("&gt;")
            '"' -> sb.append("&quot;")
            '\'' -> sb.append("&#39;")
            else -> sb.append(char)
        }
    }
    return sb.toString()
}

private fun resolveChannelPublicBaseUrl(baseUrl: String?): String {
    val raw = baseUrl?.trim().orEmpty()
    return when {
        raw == "/" || raw.startsWith("http://") || raw.startsWith("https://") -> raw.trimEnd('/')
        else -> ""
    }.ifBlank { "/" }
}

private fun resolveSafeChannelAvatarUrl(rawAvatar: String?, rawBase: String): String {
    val candidate = rawAvatar.orEmpty().trim()
    val isHttp = candidate.startsWith("http://") || candidate.startsWith("https://")
    val isSameOriginPath = candidate.startsWith("/") && !candidate.startsWith("//")
    val resolved = when {
        isHttp -> candidate
        isSameOriginPath && rawBase != "/" -> "$rawBase$candidate"
        isSameOriginPath -> candidate
        else -> ""
    }
    return if (resolved.isNotBlank()) escapeChannelHtml(resolved) else ""
}

private fun renderTemplate(template: String, values: Map<String, String>): String {
    if (template.isBlank()) {
        val title = values["TITLE"].orEmpty()
        val description = values["DESCRIPTION"].orEmpty()
        return "<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"UTF-8\"><title>$title</title></head><body><p>$description</p></body></html>"
    }
    return channelPageTokens.replace(template) { match ->
        values[match.groupValues[1]].orEmpty()
    }
}

private fun channelErrorDescription(error: String): String = when (error) {
    "频道不存在" -> "该公开频道不存在、未公开、已隐藏封禁或暂时不可用。"
    "频道用户名无效" -> "这个公开频道链接的用户名格式不正确。"
    "频道功能已关闭" -> "当前站点已暂停公开频道访问。"
    "频道目录已关闭" -> "当前站点已关闭公开频道目录，你仍可通过已知的 @username 访问频道。"
    "请求过于频繁，请稍后再试" -> "访问过于频繁，请稍后再试。"
    "参数无效" -> "搜索关键词或排序参数不正确，请检查后重试。"
    "禁止访问" -> "当前来源暂时无法访问此页面。"
    else -> "暂时无法打开该公开频道页面。"
}

private fun formatSnippet(raw: String?): String {
    val collapsed = raw.orEmpty()
        .replace(Regex("\\s+"), " ")
        .trim()
    if (collapsed.isEmpty()) return ""
    return if (collapsed.length <= MAX_DIRECTORY_SNIPPET_CHARS) {
        collapsed
    } else {
        collapsed.take(MAX_DIRECTORY_SNIPPET_CHARS).trimEnd() + "…"
    }
}

private fun urlEncode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

internal fun buildChannelPage(
    channel: PublicChannelMetadata?,
    baseUrl: String?,
    error: String?,
    noIndex: Boolean = false,
): String {
    val rawBase = resolveChannelPublicBaseUrl(baseUrl)
    val escapedBase = escapeChannelHtml(rawBase)
    val directoryUrl = if (rawBase == "/") "/channels" else "$escapedBase/channels"
    val year = escapeChannelHtml(Year.now().value.toString())
    val bodyClass = if (error != null) "state-error" else if (channel != null) "state-channel" else "state-empty"
    val escapedError = error?.let(::escapeChannelHtml).orEmpty()
    val errorDesc = error?.let { escapeChannelHtml(channelErrorDescription(it)) }.orEmpty()
    val safeUsername = channel?.username?.let(::escapeChannelHtml).orEmpty()
    val displayName = channel?.name?.trim()?.takeIf(String::isNotEmpty) ?: channel?.username?.let { "@$it" }.orEmpty()
    val safeName = escapeChannelHtml(displayName)
    val trimmedDesc = channel?.description?.trim()?.take(MAX_PREVIEW_DESCRIPTION_CHARS).orEmpty()
    val safeChannelDescription = escapeChannelHtml(trimmedDesc)
    val safeAvatarUrl = resolveSafeChannelAvatarUrl(channel?.avatar, rawBase)
    val avatarImg = if (safeAvatarUrl.isNotBlank()) """<img src="$safeAvatarUrl" alt="$safeName">""" else ""
    val subscriberCount = (channel?.subscriberCount ?: 0).coerceAtLeast(0)
    val subscriberLabel = "$subscriberCount 位订阅者"
    val title = when {
        channel != null -> "$safeName (@$safeUsername) — 毛豆聊天"
        error != null -> "$escapedError — 毛豆聊天"
        else -> "公开频道 — 毛豆聊天"
    }
    val metaDescription = when {
        channel != null -> {
            val body = formatSnippet(trimmedDesc).takeIf(String::isNotBlank) ?: "毛豆聊天公开频道"
            "${escapeChannelHtml(body)} · @$safeUsername · $subscriberLabel"
        }
        error != null -> errorDesc
        else -> "毛豆聊天公开频道预览，端到端加密，仅展示公开元数据。"
    }
    val channelUrl = if (channel != null && safeUsername.isNotBlank()) {
        if (rawBase == "/") "/ch/$safeUsername" else "$escapedBase/ch/$safeUsername"
    } else {
        escapedBase
    }
    val ogImageTags = if (safeAvatarUrl.isNotBlank()) {
        """<meta property="og:image" content="$safeAvatarUrl">"""
    } else ""
    val twitterCard = if (safeAvatarUrl.isNotBlank()) "summary_large_image" else "summary"
    val twitterImageTag = if (safeAvatarUrl.isNotBlank()) {
        """<meta name="twitter:image" content="$safeAvatarUrl">"""
    } else ""
    val classes = buildList {
        add(bodyClass)
        if (safeAvatarUrl.isBlank()) add("no-avatar")
        if (safeChannelDescription.isNotBlank()) add("has-description")
    }.joinToString(" ")
    val initialRaw = channel?.name?.trim()?.firstOrNull()?.uppercaseChar()?.toString()
        ?: channel?.username?.firstOrNull()?.uppercaseChar()?.toString()
        ?: "#"
    val initial = escapeChannelHtml(initialRaw)
    val deepLink = if (safeUsername.isNotBlank()) "maodouchat://ch/$safeUsername" else "maodouchat://"
    val intentLink = if (safeUsername.isNotBlank()) {
        "intent://ch/$safeUsername#Intent;scheme=maodouchat;package=com.maodouchat;end"
    } else escapedBase
    val robots = if (noIndex || error != null || channel == null) "noindex, nofollow" else "index, follow"

    return renderTemplate(
        channelPreviewTemplate,
        mapOf(
            "TITLE" to title,
            "DESCRIPTION" to metaDescription,
            "CANONICAL" to channelUrl,
            "OG_URL" to channelUrl,
            "OG_IMAGE_TAGS" to ogImageTags,
            "TWITTER_CARD" to twitterCard,
            "TWITTER_IMAGE_TAG" to twitterImageTag,
            "ROBOTS" to robots,
            "BODY_CLASS" to classes,
            "BASE_HREF" to escapedBase,
            "DIRECTORY_URL" to directoryUrl,
            "INITIAL" to initial,
            "AVATAR_IMG" to avatarImg,
            "NAME" to safeName,
            "USERNAME" to safeUsername,
            "SUBSCRIBER_COUNT" to escapeChannelHtml(subscriberLabel),
            "CHANNEL_DESCRIPTION" to safeChannelDescription,
            "DEEP_LINK" to deepLink,
            "INTENT_LINK" to intentLink,
            "ERROR_TITLE" to escapedError,
            "ERROR_DESC" to errorDesc,
            "YEAR" to year,
        ),
    )
}

internal fun buildChannelDirectoryPage(
    page: PublicChannelDirectoryPage?,
    baseUrl: String?,
    query: String,
    sort: ChannelDirectorySort,
    currentPage: Int,
    error: String?,
): String {
    val rawBase = resolveChannelPublicBaseUrl(baseUrl)
    val escapedBase = escapeChannelHtml(rawBase)
    val directoryPath = if (rawBase == "/") "/channels" else "$rawBase/channels"
    val escapedDirectoryPath = escapeChannelHtml(directoryPath)
    val year = escapeChannelHtml(Year.now().value.toString())
    val safeQuery = escapeChannelHtml(query)
    val escapedError = error?.let(::escapeChannelHtml).orEmpty()
    val errorDesc = error?.let { escapeChannelHtml(channelErrorDescription(it)) }.orEmpty()
    val total = page?.total ?: 0
    val limit = (page?.limit ?: 20).coerceAtLeast(1)
    val totalPages = if (total == 0) 1 else ((total - 1) / limit) + 1
    val safePage = currentPage.coerceIn(1, totalPages)
    val items = page?.channels.orEmpty()
    val bodyClass = when {
        error != null -> "state-error"
        items.isEmpty() -> "state-empty"
        else -> "state-list"
    }
    val title = when {
        error != null -> "$escapedError — 公开频道目录 — 毛豆聊天"
        query.isNotBlank() -> "搜索“$safeQuery” — 公开频道目录 — 毛豆聊天"
        else -> "公开频道目录 — 毛豆聊天"
    }
    val description = when {
        error != null -> errorDesc
        query.isNotBlank() -> "在毛豆聊天公开频道目录中搜索“$safeQuery”，仅展示公开元数据。"
        else -> "浏览毛豆聊天公开频道目录，仅展示频道名称、简介与订阅人数，不包含消息内容。"
    }
    val robots = when {
        error != null -> "noindex, nofollow"
        query.isNotBlank() || safePage > 1 -> "noindex, follow"
        else -> "index, follow"
    }
    val sortLinks = listOf(
        ChannelDirectorySort.POPULAR to "热门",
        ChannelDirectorySort.NAME to "名称",
        ChannelDirectorySort.USERNAME to "用户名",
    ).joinToString("") { (option, label) ->
        val href = buildDirectoryHref(directoryPath, query, option, 1)
        val activeClass = if (option == sort) " active" else ""
        val ariaCurrent = if (option == sort) """ aria-current="true"""" else ""
        """<a class="pill$activeClass" href="${escapeChannelHtml(href)}"$ariaCurrent>$label</a>"""
    }
    val resultSummary = when {
        error != null -> ""
        query.isNotBlank() -> "找到 $total 个与“$safeQuery”相关的公开频道"
        else -> "共 $total 个公开频道"
    }
    val channelCards = items.joinToString("") { channel ->
        val usernameEsc = escapeChannelHtml(channel.username)
        val rawName = channel.name.trim().ifEmpty { "@${channel.username}" }
        val nameEsc = escapeChannelHtml(rawName)
        val initialEsc = escapeChannelHtml(rawName.firstOrNull()?.uppercaseChar()?.toString() ?: "#")
        val avatarUrlEsc = resolveSafeChannelAvatarUrl(channel.avatar, rawBase)
        val avatarContent = if (avatarUrlEsc.isNotBlank()) {
            """<img src="$avatarUrlEsc" alt="$nameEsc">"""
        } else {
            "<span>$initialEsc</span>"
        }
        val snippetEsc = escapeChannelHtml(formatSnippet(channel.description))
        val snippetTag = if (snippetEsc.isNotBlank()) """<p class="dir-desc">$snippetEsc</p>""" else ""
        val channelHref = if (rawBase == "/") "/ch/$usernameEsc" else "$escapedBase/ch/$usernameEsc"
        val subCount = channel.subscriberCount.coerceAtLeast(0)
        """<a class="dir-card" href="$channelHref">""" +
            """<div class="dir-avatar" aria-hidden="true">$avatarContent</div>""" +
            """<div class="dir-body">""" +
            """<div class="dir-head"><span class="dir-name">$nameEsc</span><span class="dir-subs">$subCount 订阅</span></div>""" +
            """<p class="dir-handle">@$usernameEsc</p>""" +
            snippetTag +
            """</div></a>"""
    }
    val pagination = if (error == null && totalPages > 1) {
        val prev = if (safePage > 1) {
            val prevHref = escapeChannelHtml(buildDirectoryHref(directoryPath, query, sort, safePage - 1))
            """<a class="btn btn-secondary btn-sm" href="$prevHref">上一页</a>"""
        } else {
            """<span class="page-disabled">上一页</span>"""
        }
        val next = if (safePage < totalPages) {
            val nextHref = escapeChannelHtml(buildDirectoryHref(directoryPath, query, sort, safePage + 1))
            """<a class="btn btn-secondary btn-sm" href="$nextHref">下一页</a>"""
        } else {
            """<span class="page-disabled">下一页</span>"""
        }
        """$prev<span class="page-indicator">第 $safePage / $totalPages 页</span>$next"""
    } else ""

    return renderTemplate(
        channelDirectoryTemplate,
        mapOf(
            "TITLE" to title,
            "DESCRIPTION" to description,
            "CANONICAL" to escapedDirectoryPath,
            "ROBOTS" to robots,
            "BASE_HREF" to escapedBase,
            "BODY_CLASS" to bodyClass,
            "SEARCH_ACTION" to escapedDirectoryPath,
            "QUERY" to safeQuery,
            "SORT_VALUE" to escapeChannelHtml(sort.wireValue),
            "SORT_LINKS" to sortLinks,
            "RESULT_SUMMARY" to resultSummary,
            "CHANNEL_CARDS" to channelCards,
            "PAGINATION" to pagination,
            "ERROR_TITLE" to escapedError,
            "ERROR_DESC" to errorDesc,
            "YEAR" to year,
        ),
    )
}

private fun buildDirectoryHref(
    directoryPath: String,
    query: String,
    sort: ChannelDirectorySort,
    page: Int,
): String {
    val params = buildList {
        if (query.isNotBlank()) add("q=${urlEncode(query)}")
        if (sort != ChannelDirectorySort.POPULAR) add("sort=${urlEncode(sort.wireValue)}")
        if (page > 1) add("page=$page")
    }
    return if (params.isEmpty()) directoryPath else "$directoryPath?${params.joinToString("&")}"
}
