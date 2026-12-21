package com.maodouchat.server.plugins

import com.maodouchat.server.repository.AuthTokenRepository
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isAiContentModerationEnabled
import com.maodouchat.server.service.isContentModerationEnabled
import com.maodouchat.server.service.isAiEnabled
import com.maodouchat.server.service.isFileShareEnabled
import com.maodouchat.server.service.isGroupPlayEnabled
import com.maodouchat.server.service.isImageSendEnabled
import com.maodouchat.server.service.isMarkdownEnabled
import com.maodouchat.server.service.isMessageEditEnabled
import com.maodouchat.server.service.isMessageForwardingEnabled
import com.maodouchat.server.service.isMessagePinEnabled
import com.maodouchat.server.service.isMessageRevokeEnabled
import com.maodouchat.server.service.isPollsEnabled
import com.maodouchat.server.service.isReactionsEnabled
import com.maodouchat.server.service.isVideoSendEnabled
import com.maodouchat.server.service.isVoiceMessagesEnabled
import io.ktor.server.application.call
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

/** 开发者面板：能力清单。 */
internal fun Route.configureDeveloperPortalCapabilitiesRoutes(authTokenRepo: AuthTokenRepository) {
// Capability manifest
get("/capabilities") {
    // manifest 与具体 bot 无关，dev_session 无需 bot id（此前一个 bot
    // 都没有的开发者取不到这份 bot 无关的能力清单）；bot token 仍可用
    if (!authenticateDeveloperIdentity(call, authTokenRepo)) return@get
    call.respond(buildCapabilityManifest())
}
}

// Capability manifest

private fun buildCapabilityManifest(): CapabilityManifestResponse {
    return CapabilityManifestResponse(
        version = "1.0",
        messaging = MessagingCapabilities(
            canSendMessage = true,
            canSendImages = RuntimeConfigService.isImageSendEnabled(),
            canSendVideos = RuntimeConfigService.isVideoSendEnabled(),
            canSendFiles = RuntimeConfigService.isFileShareEnabled(),
            canSendVoice = RuntimeConfigService.isVoiceMessagesEnabled(),
            canSendMarkdown = RuntimeConfigService.isMarkdownEnabled(),
            maxMessageLength = 4_096,
            supportsReply = true,
            supportsForward = RuntimeConfigService.isMessageForwardingEnabled(),
            supportsPin = RuntimeConfigService.isMessagePinEnabled(),
            supportsEdit = RuntimeConfigService.isMessageEditEnabled(),
            supportsRevoke = RuntimeConfigService.isMessageRevokeEnabled(),
            supportsReaction = RuntimeConfigService.isReactionsEnabled()
        ),
        groups = GroupCapabilities(
            canJoinGroups = true,
            canCreateGroups = false,
            maxGroupSize = RuntimeConfigService.getInt(RuntimeConfigService.KEY_MAX_GROUP_SIZE, 200),
            canReadGroupHistory = true,
            canManageMembers = false,
            supportsGroupPlay = RuntimeConfigService.isGroupPlayEnabled(),
            supportsPolls = RuntimeConfigService.isPollsEnabled()
        ),
        ai = AiCapabilities(
            clientAiEnabled = RuntimeConfigService.isAiEnabled(),
            contentModerationEnabled = RuntimeConfigService.isContentModerationEnabled() &&
                RuntimeConfigService.isAiContentModerationEnabled()
        ),
        integrations = IntegrationCapabilities(
            webhookSupported = true,
            webhookMaxRetries = 3,
            webhookTimeoutSeconds = 15,
            supportedUpdateTypes = listOf(
                // 只列出真正会下发的更新类型：message / command / callback_query。
                // inline_query、member_join、member_leave 目前无任何生产出口（见
                // docs/vision-backlog.md 第 3 项），写进能力清单等于对开发者撒谎。
                "message", "callback_query", "command"
            ),
            maxCommands = 100
        )
    )
}
