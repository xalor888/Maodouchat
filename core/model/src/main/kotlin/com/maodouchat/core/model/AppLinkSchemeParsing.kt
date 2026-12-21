package com.maodouchat.core.model

// ---- 内部解析 ----

fun AppLinkRouter.parseMaodouScheme(afterScheme: String): AppLinkParseResult {
    val pathAndQuery = afterScheme
    val path = pathAndQuery.substringBefore('?')
    val query = pathAndQuery.substringAfter('?', "")
    val segments = path.split('/').filter { it.isNotEmpty() }
    if (segments.isEmpty()) return AppLinkParseResult.Rejected("empty_path")
    return when (segments[0]) {
        "u" -> {
            val username = sanitizeUsername(segments.drop(1).firstOrNull().orEmpty())
                ?: return AppLinkParseResult.Rejected("bad_username")
            if (segments.size > 2) return AppLinkParseResult.Rejected("bad_username")
            AppLinkParseResult.Accepted(AppLinkDestination.PublicProfile(username))
        }
        "ch" -> {
            val username = sanitizeUsername(segments.drop(1).firstOrNull().orEmpty())
                ?: return AppLinkParseResult.Rejected("bad_channel")
            if (segments.size > 2) return AppLinkParseResult.Rejected("bad_channel")
            AppLinkParseResult.Accepted(AppLinkDestination.PublicChannel(username))
        }
        "chat" -> {
            val chatId = sanitizeChatId(segments.drop(1).firstOrNull().orEmpty())
                ?: return AppLinkParseResult.Rejected("bad_chat")
            if (segments.size > 2) return AppLinkParseResult.Rejected("bad_chat")
            val messageId = parseQueryParam(query, "messageId")?.let {
                sanitizeMessageId(it) ?: return AppLinkParseResult.Rejected("bad_message")
            }
            AppLinkParseResult.Accepted(AppLinkDestination.ChatDetail(chatId, messageId))
        }
        "post" -> {
            val postId = sanitizePostId(segments.drop(1).firstOrNull().orEmpty())
                ?: return AppLinkParseResult.Rejected("bad_post")
            if (segments.size > 2) return AppLinkParseResult.Rejected("bad_post")
            val comment = parseQueryParam(query, "comment")?.let {
                sanitizeMessageId(it) ?: return AppLinkParseResult.Rejected("bad_comment")
            }
            AppLinkParseResult.Accepted(AppLinkDestination.PostDetail(postId, comment))
        }
        "invite" -> {
            val code = sanitizeInviteCode(segments.drop(1).firstOrNull().orEmpty())
                ?: return AppLinkParseResult.Rejected("bad_invite")
            if (segments.size > 2) return AppLinkParseResult.Rejected("bad_invite")
            AppLinkParseResult.Accepted(AppLinkDestination.GroupInvite(code))
        }
        "oidc" -> {
            if (path != "oidc" || segments.size != 1) {
                return AppLinkParseResult.Rejected("bad_oidc")
            }
            if (query.contains('#')) return AppLinkParseResult.Rejected("bad_oidc")
            // 严格 allowlist：只接受唯一的 oidc_code 参数，拒绝额外/重复参数（防参数走私与歧义）。
            val queryPairs = query.split('&')
            if (queryPairs.size != 1 || queryPairs.single().substringBefore('=') != "oidc_code") {
                return AppLinkParseResult.Rejected("bad_oidc")
            }
            val rawCode = parseQueryParam(query, "oidc_code")
                ?: return AppLinkParseResult.Rejected("bad_oidc_code")
            val code = sanitizeOidcCode(rawCode)
                ?: return AppLinkParseResult.Rejected("bad_oidc_code")
            AppLinkParseResult.Accepted(AppLinkDestination.OidcCallback(code))
        }
        else -> AppLinkParseResult.Rejected("unsupported")
    }
}

fun AppLinkRouter.parseHttpsChatMdou(pathAndQuery: String): AppLinkParseResult {
    val path = pathAndQuery.substringBefore('?')
    val segments = path.split('/').filter { it.isNotEmpty() }
    if (segments.isEmpty()) return AppLinkParseResult.Rejected("empty_path")
    return when (segments[0]) {
        "u" -> {
            val username = sanitizeUsername(segments.drop(1).firstOrNull().orEmpty())
                ?: return AppLinkParseResult.Rejected("bad_username")
            if (segments.size > 2) return AppLinkParseResult.Rejected("bad_username")
            AppLinkParseResult.Accepted(AppLinkDestination.PublicProfile(username))
        }
        "ch" -> {
            val username = sanitizeUsername(segments.drop(1).firstOrNull().orEmpty())
                ?: return AppLinkParseResult.Rejected("bad_channel")
            if (segments.size > 2) return AppLinkParseResult.Rejected("bad_channel")
            AppLinkParseResult.Accepted(AppLinkDestination.PublicChannel(username))
        }
        "c" -> {
            val chatId = sanitizeChatId(segments.drop(1).firstOrNull().orEmpty())
                ?: return AppLinkParseResult.Rejected("bad_chat")
            if (segments.size > 2) return AppLinkParseResult.Rejected("bad_chat")
            AppLinkParseResult.Accepted(AppLinkDestination.ChatDetail(chatId))
        }
        "join" -> {
            val code = sanitizeInviteCode(segments.drop(1).firstOrNull().orEmpty())
                ?: return AppLinkParseResult.Rejected("bad_invite")
            if (segments.size > 2) return AppLinkParseResult.Rejected("bad_invite")
            AppLinkParseResult.Accepted(AppLinkDestination.GroupInvite(code))
        }
        else -> AppLinkParseResult.Rejected("unsupported")
    }
}

fun AppLinkRouter.parseQueryParam(query: String, key: String): String? {
    if (query.isEmpty()) return null
    for (pair in query.split('&')) {
        val eq = pair.indexOf('=')
        if (eq <= 0) continue
        if (pair.substring(0, eq) == key) {
            return decodeComponent(pair.substring(eq + 1)).takeIf { it.isNotEmpty() }
        }
    }
    return null
}
