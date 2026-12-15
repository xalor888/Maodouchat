package com.maodouchat.server.plugins

import com.maodouchat.server.repository.*
import com.maodouchat.server.service.AccountSecurityActionGate
import io.ktor.server.routing.*
import kotlinx.serialization.json.Json

/** 账号安全：改密/注销。 */
internal fun Route.configureAccountSecurityRoutes(
    userRepo: UserRepository,
    postRepo: PostRepository,
    sessionService: com.maodouchat.server.service.SessionService,
    groupMediaReferenceRepo: GroupMediaReferenceRepository,
    encryptedAttachmentRepo: EncryptedAttachmentRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    conversationQueryRepo: ConversationQueryRepository,
    json: Json,
    actionGate: AccountSecurityActionGate,
) {
    configureAccountSecurityPasswordRoutes(userRepo, sessionService, actionGate)
    configureAccountSecurityDeleteRoutes(
        userRepo,
        postRepo,
        sessionService,
        groupMediaReferenceRepo,
        encryptedAttachmentRepo,
        conversationParticipantRepo,
        conversationQueryRepo,
        json,
        actionGate,
    )
}
