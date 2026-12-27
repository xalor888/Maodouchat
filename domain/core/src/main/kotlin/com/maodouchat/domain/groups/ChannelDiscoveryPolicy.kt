package com.maodouchat.domain.groups

import com.maodouchat.core.model.AppLinkDestination
import com.maodouchat.core.model.AppLinkParseResult
import com.maodouchat.core.model.AppLinkRouter
import com.maodouchat.core.model.PublicChannelPolicy
import com.maodouchat.core.model.parseDeepLink
import java.net.URI

data class ResolvedChannelLookup(
    val username: String,
    val isExplicit: Boolean,
)

object ChannelDiscoveryPolicy {
    const val MAX_RECENT_CHANNELS = 6

    fun resolveLookup(
        raw: String,
        trustedBaseUrl: String? = null,
    ): ResolvedChannelLookup? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > AppLinkRouter.MAX_USER_FACING_URL_LENGTH) return null
        if (trimmed.any { char -> char.isISOControl() || char.isWhitespace() }) return null

        if (trimmed.contains("://")) {
            val username = resolveFromUri(trimmed, trustedBaseUrl) ?: return null
            return ResolvedChannelLookup(username = username, isExplicit = true)
        }

        val pathOnly = trimmed.substringBefore('#').substringBefore('?')
        val normalizedPath = pathOnly.removePrefix("/")
        if (normalizedPath.startsWith("ch/", ignoreCase = true)) {
            val segments = normalizedPath.trimEnd('/').split('/')
            if (segments.size != 2 || !segments[0].equals("ch", ignoreCase = true)) return null
            val username = validateHandleSegment(segments[1]) ?: return null
            return ResolvedChannelLookup(username = username, isExplicit = true)
        }

        if (trimmed.startsWith("@")) {
            val body = trimmed.drop(1)
            if (body.isEmpty() || body.startsWith("@")) return null
            val username = validateHandleSegment(body) ?: return null
            return ResolvedChannelLookup(username = username, isExplicit = true)
        }

        val username = validateHandleSegment(trimmed) ?: return null
        return ResolvedChannelLookup(username = username, isExplicit = false)
    }

    fun resolveLookupUsername(
        raw: String,
        trustedBaseUrl: String? = null,
    ): String? = resolveLookup(raw, trustedBaseUrl)?.username

    fun resolveExplicitLookupUsername(
        raw: String,
        trustedBaseUrl: String? = null,
    ): String? = resolveLookup(raw, trustedBaseUrl)?.takeIf { it.isExplicit }?.username

    fun shouldShowSearchChannelShortcut(
        rawQuery: String,
        hasLocalMatches: Boolean,
        trustedBaseUrl: String? = null,
    ): ResolvedChannelLookup? {
        val resolved = resolveLookup(rawQuery, trustedBaseUrl) ?: return null
        return if (resolved.isExplicit || !hasLocalMatches) resolved else null
    }

    fun pushRecentChannel(
        existing: List<String>,
        username: String,
        maxCount: Int = MAX_RECENT_CHANNELS,
    ): List<String> {
        if (maxCount <= 0) return emptyList()
        val normalized = validateHandleSegment(username.trim().removePrefix("@")) ?: return normalizeRecentList(existing, maxCount)
        return (listOf(normalized) + normalizeRecentList(existing, maxCount).filterNot { it == normalized })
            .take(maxCount)
    }

    fun normalizeRecentList(
        existing: List<String>,
        maxCount: Int = MAX_RECENT_CHANNELS,
    ): List<String> {
        if (maxCount <= 0) return emptyList()
        return existing
            .asSequence()
            .mapNotNull { entry -> validateHandleSegment(entry.trim().removePrefix("@")) }
            .distinct()
            .take(maxCount)
            .toList()
    }

    private fun resolveFromUri(
        trimmed: String,
        trustedBaseUrl: String?,
    ): String? {
        val withoutFragment = trimmed.substringBefore('#')
        val withoutTrailingSlash = if (withoutFragment.contains('?')) {
            withoutFragment
        } else {
            withoutFragment.trimEnd('/')
        }
        val canonical = AppLinkRouter.parseDeepLink(withoutTrailingSlash)
        if (canonical is AppLinkParseResult.Accepted) {
            val channelDest = canonical.destination as? AppLinkDestination.PublicChannel ?: return null
            return validateHandleSegment(channelDest.username)
        }
        if (trustedBaseUrl.isNullOrBlank()) return null
        val uri = runCatching { URI(withoutFragment) }.getOrNull() ?: return null
        val trustedUri = runCatching { URI(trustedBaseUrl.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.userInfo != null) return null
        val host = uri.host?.lowercase() ?: return null
        val trustedHost = trustedUri.host?.lowercase() ?: return null
        if (host != trustedHost) return null
        val path = uri.rawPath ?: return null
        val segments = path.removePrefix("/").trimEnd('/').split('/')
        if (segments.size != 2 || !segments[0].equals("ch", ignoreCase = true)) return null
        return validateHandleSegment(segments[1])
    }

    private fun validateHandleSegment(raw: String): String? {
        val candidate = raw.lowercase()
        return candidate.takeIf(PublicChannelPolicy::isValidUsername)
    }
}
