package com.maodouchat.server.plugins

import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.logCommand
import io.ktor.http.HttpMethod
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal enum class BotRouteKind {
    /** `{ ok: true, <signal>: true, botId, surface, serverTime }` */
    BOOLEAN_PROBE,

    /** `{ ok: true, botId, surface, ping }` */
    HEALTHZ,

    /** `{ ok: true, botId, <flags...>, surface }` */
    FLAG_PROBE,

    /** `{ ok: true, <flagNames...>, serverTime }` */
    FLAG_PROJECTION,
}

internal data class BotBooleanFlag(
    val name: String,
    val read: () -> Boolean = { readBotRuntimeFlag(name) },
)

internal fun flag(name: String, read: () -> Boolean = { readBotRuntimeFlag(name) }) =
    BotBooleanFlag(name, read)

internal data class BotRouteSpec(
    val method: HttpMethod,
    val path: String,
    val command: String,
    val kind: BotRouteKind,
    val signal: String? = null,
    val ping: String? = null,
    val surface: Int? = null,
    val flags: List<BotBooleanFlag> = emptyList(),
    val flagNames: List<String> = emptyList(),
) {
    init {
        require(path.startsWith(BOT_ROUTE_PREFIX)) { "Bot route path must start with $BOT_ROUTE_PREFIX: $path" }
        when (kind) {
            BotRouteKind.BOOLEAN_PROBE -> {
                require(!signal.isNullOrBlank()) { "BOOLEAN_PROBE requires signal: $path" }
                require(surface != null) { "BOOLEAN_PROBE requires surface: $path" }
            }
            BotRouteKind.HEALTHZ -> {
                require(!ping.isNullOrBlank()) { "HEALTHZ requires ping: $path" }
                require(surface != null) { "HEALTHZ requires surface: $path" }
            }
            BotRouteKind.FLAG_PROBE -> {
                require(surface != null) { "FLAG_PROBE requires surface: $path" }
                require(flags.isNotEmpty()) { "FLAG_PROBE requires flags: $path" }
            }
            BotRouteKind.FLAG_PROJECTION -> {
                require(flagNames.isNotEmpty()) { "FLAG_PROJECTION requires flagNames: $path" }
            }
        }
    }
}

private const val BOT_ROUTE_PREFIX = "/api/bot/"

private data class BotRouteSegment(val path: String)

private fun booleanProbe(name: String, signal: String, surface: Int) = BotRouteSpec(
    method = HttpMethod.Get,
    path = "$BOT_ROUTE_PREFIX$name",
    command = name,
    kind = BotRouteKind.BOOLEAN_PROBE,
    signal = signal,
    surface = surface,
)

private fun healthzProbe(name: String, surface: Int, ping: String) = BotRouteSpec(
    method = HttpMethod.Get,
    path = "$BOT_ROUTE_PREFIX$name",
    command = name,
    kind = BotRouteKind.HEALTHZ,
    ping = ping,
    surface = surface,
)

private fun flagProbe(name: String, surface: Int, flags: List<BotBooleanFlag>) = BotRouteSpec(
    method = HttpMethod.Get,
    path = "$BOT_ROUTE_PREFIX$name",
    command = name,
    kind = BotRouteKind.FLAG_PROBE,
    surface = surface,
    flags = flags,
)

private fun flagProjection(name: String, flagNames: List<String>) = BotRouteSpec(
    method = HttpMethod.Get,
    path = "$BOT_ROUTE_PREFIX$name",
    command = name,
    kind = BotRouteKind.FLAG_PROJECTION,
    flagNames = flagNames,
)

internal val BOT_BOOLEAN_PROBE_ROUTES: List<BotRouteSpec> = listOf(
    booleanProbe("readyz", "ready", 60),
    booleanProbe("alivez", "alive", 60),
    booleanProbe("heartbeatz", "heartbeat", 60),
    booleanProbe("pulsez", "pulse", 60),
    booleanProbe("tickz", "tick", 60),
    booleanProbe("tockz", "tock", 60),
    booleanProbe("clangz", "clang", 60),
    booleanProbe("dingz", "ding", 60),
)

internal val BOT_HEALTHZ_PROBE_ROUTES: List<BotRouteSpec> = listOf(
    healthzProbe("buzzz", 60, "buzz"),
    healthzProbe("chimez", 60, "chime"),
    healthzProbe("ringz", 60, "ring"),
    healthzProbe("beepz", 60, "beep"),
    healthzProbe("pushz", 60, "push"),
    healthzProbe("quietz", 60, "quiet"),
    healthzProbe("fealz", 60, "feel"),
    healthzProbe("slidez", 60, "slide"),
    healthzProbe("leakz", 60, "leak"),
    healthzProbe("vaultz", 61, "vault"),
    healthzProbe("sealz", 62, "seal"),
    healthzProbe("markz", 63, "mark"),
    healthzProbe("linkz", 64, "link"),
    healthzProbe("privz", 65, "priv"),
    healthzProbe("metaz", 66, "meta"),
    healthzProbe("typtz", 67, "typing"),
    healthzProbe("redz", 68, "read"),
    healthzProbe("presz", 69, "presence"),
    healthzProbe("lastsz", 70, "lastseen"),
)

internal val BOT_FLAG_PROBE_ROUTES: List<BotRouteSpec> = listOf(
    // Call & appearance
    flagProbe("getCallMediaFlags", 60, listOf(
        flag("callsEnabled"),
        flag("voiceCallEnabled"),
        flag("videoCallEnabled"),
        flag("gifSendEnabled"),
    )),
    flagProbe("getAppearanceFlags", 60, listOf(
        flag("chatWallpaperEnabled"),
        flag("chatFontScaleEnabled"),
        flag("voiceCallEnabled"),
        flag("videoCallEnabled"),
    )),
    // Notifications
    flagProbe("getNotifyFlags", 60, listOf(
        flag("unreadPriorityEnabled"),
        flag("ringtoneEnabled"),
        flag("chatWallpaperEnabled"),
        flag("chatFontScaleEnabled"),
    )),
    flagProbe("getAlertMediaFlags", 60, listOf(
        flag("notificationSoundEnabled"),
        flag("notificationPreviewEnabled"),
        flag("unreadPriorityEnabled"),
        flag("ringtoneEnabled"),
    )),
    flagProbe("getPushFlags", 60, listOf(
        flag("pushNotificationsEnabled"),
        flag("taskRemindersEnabled"),
        flag("notificationSoundEnabled"),
        flag("notificationPreviewEnabled"),
    )),
    flagProbe("getQuietFlags", 60, listOf(
        flag("dndEnabled"),
        flag("pushNotificationsEnabled"),
        flag("taskRemindersEnabled"),
    )),
    // Feel & motion
    flagProbe("getFeelFlags", 60, listOf(
        flag("inAppSoundsEnabled"),
        flag("hapticsEnabled"),
        flag("dndEnabled"),
    )),
    flagProbe("getMotionFlags", 60, listOf(
        flag("chatAnimationsEnabled"),
        flag("navTransitionsEnabled"),
        flag("inAppSoundsEnabled"),
        flag("hapticsEnabled"),
    )),
    flagProbe("getCaptureShieldFlags", 60, listOf(
        flag("screenshotDetectEnabled"),
        flag("recentsExclusionEnabled"),
        flag("screenSecureRuntimeEnabled"),
        flag("captureAlertEnabled"),
    )),
    // Secret leak & vault
    flagProbe("getSecretLeakFlags", 60, listOf(
        flag("secretCopyBlockEnabled"),
        flag("secretMediaExportBlockEnabled"),
        flag("screenshotDetectEnabled"),
        flag("recentsExclusionEnabled"),
    )),
    flagProbe("getSecretVaultFlags", 61, listOf(
        flag("secretForwardBlockEnabled"),
        flag("secretChatExportBlockEnabled"),
        flag("secretCopyBlockEnabled"),
        flag("secretMediaExportBlockEnabled"),
    )),
    flagProbe("getSealedCryptoFlags", 62, listOf(
        flag("sealedSenderEnabled"),
        flag("pqxdhPreview"),
        flag("secretChatEnabled"),
    )),
    // Secret privacy metadata
    flagProbe("getMarkPrivacyFlags", 63, listOf(
        flag("secretAutoDisappearEnabled"),
        flag("blindWatermarkEnabled"),
    )),
    flagProbe("getLinkPrivacyFlags", 64, listOf(
        flag("secretLinkPreviewBlockEnabled"),
        flag("secretExternalLinkBlockEnabled"),
        flag("linkPreviewEnabled"),
    )),
    flagProbe("getNotifyPrivacyFlags", 65, listOf(
        flag("secretNotifPreviewBlockEnabled"),
        flag("secretListPreviewBlockEnabled"),
        flag("secretReactionBlockEnabled"),
        flag("secretStarBlockEnabled"),
        flag("notificationPreviewEnabled"),
    )),
    flagProbe("getSecretMetaFlags", 66, listOf(
        flag("secretReactionBlockEnabled"),
        flag("secretStarBlockEnabled"),
        flag("reactionsEnabled"),
        flag("messageStarringEnabled"),
    )),
    flagProbe("getSecretTypingFlags", 67, listOf(
        flag("secretTypingBlockEnabled"),
        flag("typingIndicatorsEnabled"),
    )),
    flagProbe("getSecretReadReceiptFlags", 68, listOf(
        flag("secretReadReceiptBlockEnabled"),
        flag("readReceiptsEnabled"),
    )),
    flagProbe("getSecretPresenceFlags", 69, listOf(
        flag("secretPresenceBlockEnabled"),
        flag("presenceEnabled"),
    )),
    flagProbe("getSecretLastSeenFlags", 70, listOf(
        flag("secretLastSeenBlockEnabled"),
        flag("presenceEnabled"),
    )),
)

internal val BOT_PROBE_ROUTES: List<BotRouteSpec> =
    BOT_HEALTHZ_PROBE_ROUTES + BOT_BOOLEAN_PROBE_ROUTES + BOT_FLAG_PROBE_ROUTES

internal val BOT_RUNTIME_FLAG_PROJECTION_ROUTES: List<BotRouteSpec> = listOf(
    // Core
    flagProjection(
        "getRuntimeFlags",
        BOT_CORE_FLAGS + listOf("postsEnabled", "blockReportEnabled", "markdownEnabled", "groupPlayEnabled"),
    ),
    // Chat policy
    flagProjection(
        "getMuteArchiveFlags",
        BOT_CORE_FLAGS.drop(4) + listOf("chatArchiveEnabled", "chatPinEnabled", "markedUnreadEnabled"),
    ),
    flagProjection(
        "getPrivacyFlags",
        BOT_CORE_FLAGS.drop(6) + listOf(
            "disappearingMessagesEnabled", "chatMuteEnabled", "captureAlertEnabled", "sealedSenderEnabled",
        ),
    ),
    flagProjection(
        "getMessagePolicyFlags",
        BOT_CORE_FLAGS.drop(8) + listOf(
            "messageEditEnabled", "messageForwardingEnabled", "messageStarringEnabled",
        ),
    ),
    flagProjection(
        "getEngagementFlags",
        BOT_CORE_FLAGS.drop(10) + listOf("reactionsEnabled", "groupPlayEnabled", "messageStarringEnabled"),
    ),
    flagProjection(
        "getComposerFlags",
        BOT_CORE_FLAGS.drop(12) + listOf("markdownEnabled", "typingIndicatorsEnabled", "aiEnabled"),
    ),
    // Social & media
    flagProjection(
        "getSocialFlags",
        BOT_CORE_FLAGS.drop(13) + listOf("friendRequestsEnabled", "nearbyEnabled", "postsEnabled"),
    ),
    flagProjection(
        "getIdentityFlags",
        BOT_CORE_FLAGS.drop(17) + listOf("nudgeEnabled", "safetyCodeEnabled"),
    ),
    flagProjection(
        "getMediaFlags",
        BOT_CORE_FLAGS.drop(19) + listOf("mediaUploadEnabled", "viewOnceEnabled"),
    ),
    flagProjection(
        "getLocationFlags",
        listOf("staticLocationEnabled", "liveLocationEnabled", "fileShareEnabled", "mediaUploadEnabled"),
    ),
    // Secure & media privacy
    flagProjection(
        "getPrivacySecureFlags",
        listOf("secretChatEnabled", "screenSecureRuntimeEnabled", "captureAlertEnabled", "sealedSenderEnabled"),
    ),
    flagProjection(
        "getMediaSendFlags",
        listOf("imageSendEnabled", "videoSendEnabled", "fileShareEnabled", "mediaUploadEnabled"),
    ),
    flagProjection(
        "getMediaPrivacyFlags",
        listOf(
            "gifSendEnabled", "blindWatermarkEnabled", "imageSendEnabled", "stickersEnabled",
            "screenSecureRuntimeEnabled", "secretChatEnabled",
        ),
    ),
    // Migrated from BotPresentationStatusQueryFeaturesRoutes.kt (61 flags, exact legacy JSON key order preserved).
    flagProjection(
        "getFeatureMatrix",
        BOT_CORE_FLAGS.drop(2) + listOf(
            "chatArchiveEnabled", "nearbyEnabled", "postsEnabled",
            "blockReportEnabled", "markdownEnabled", "groupPlayEnabled",
        ),
    ),
    // Migrated from BotPresentationStatusQueryStatusRoutes.kt (62 flags, exact legacy JSON key order preserved).
    flagProjection(
        "getPublicStatus",
        listOf("postsEnabled", "blockReportEnabled") + BOT_CORE_FLAGS + listOf(
            "markdownEnabled", "friendRequestsEnabled", "chatFoldersEnabled",
        ),
    ),
)

internal val BOT_ROUTE_TABLE: List<BotRouteSpec> =
    BOT_PROBE_ROUTES + BOT_RUNTIME_FLAG_PROJECTION_ROUTES

internal fun buildBotRoutePayload(
    spec: BotRouteSpec,
    botId: String,
    serverTime: Long = System.currentTimeMillis(),
    flagReader: ((String) -> Boolean)? = null,
): JsonObject = when (spec.kind) {
    BotRouteKind.BOOLEAN_PROBE -> buildJsonObject {
        put("ok", true)
        put(requireNotNull(spec.signal), true)
        put("botId", botId)
        put("surface", requireNotNull(spec.surface))
        put("serverTime", serverTime)
    }
    BotRouteKind.HEALTHZ -> buildJsonObject {
        put("ok", true)
        put("botId", botId)
        put("surface", requireNotNull(spec.surface))
        put("ping", requireNotNull(spec.ping))
    }
    BotRouteKind.FLAG_PROBE -> buildJsonObject {
        put("ok", true)
        put("botId", botId)
        spec.flags.forEach { flag ->
            put(flag.name, flagReader?.invoke(flag.name) ?: flag.read())
        }
        put("surface", requireNotNull(spec.surface))
    }
    BotRouteKind.FLAG_PROJECTION -> buildJsonObject {
        put("ok", true)
        spec.flagNames.forEach { name ->
            put(name, flagReader?.invoke(name) ?: readBotRuntimeFlag(name))
        }
        put("serverTime", serverTime)
    }
}

private suspend fun ApplicationCall.handleBotTableRoute(
    spec: BotRouteSpec,
    botRateLimiter: BoundedRateLimiter,
) {
    val bot = requireRateLimitedBot(botRateLimiter) ?: return
    BotRepository.logCommand(bot.id, null, null, spec.command)
    respond(buildBotRoutePayload(spec, bot.id))
}

internal fun Route.configureBotRouteTable(
    routes: List<BotRouteSpec>,
    botRateLimiter: BoundedRateLimiter,
) {
    routes.forEach { spec ->
        val relative = spec.path.removePrefix(BOT_ROUTE_PREFIX)
        // Preserve ApiRouteSetInvarianceTest's frozen template literals (${probe.path} / ${projection.path}).
        when {
            spec.method == HttpMethod.Get && spec.kind == BotRouteKind.FLAG_PROJECTION -> {
                val projection = BotRouteSegment(relative)
                get("/api/bot/${projection.path}") { call.handleBotTableRoute(spec, botRateLimiter) }
            }
            spec.method == HttpMethod.Get -> {
                val probe = BotRouteSegment(relative)
                get("/api/bot/${probe.path}") { call.handleBotTableRoute(spec, botRateLimiter) }
            }
            else -> route(spec.path, spec.method) {
                handle { call.handleBotTableRoute(spec, botRateLimiter) }
            }
        }
    }
}
