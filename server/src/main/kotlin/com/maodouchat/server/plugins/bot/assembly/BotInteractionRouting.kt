package com.maodouchat.server.plugins

import com.maodouchat.server.service.ConversationCommandService
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.service.GroupMembershipService
import com.maodouchat.server.repository.UserRepository
import io.ktor.server.routing.Route
import kotlinx.serialization.json.Json

/** Bot 交互（用户侧）子域路由门面：保留原签名，按域委托给簇。 */
internal fun Route.configureBotInteractionRoutes(
    userRepo: UserRepository,
    conversationParticipantRepo: ConversationParticipantRepository,
    commandService: ConversationCommandService,
    conversationQueryRepo: ConversationQueryRepository,
    groupMembershipService: GroupMembershipService,
    botCreateRateLimiter: BoundedRateLimiter,
    createChatRateLimiter: BoundedRateLimiter,
    json: Json,
) {

    configureBotUserInteractionTableRoutes(
        specs = BOT_USER_INTERACTION_TABLE,
        userRepo = userRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        botCreateRateLimiter = botCreateRateLimiter,
    )

    configureBotInteractionTableRoutes(
        specs = BOT_INTERACTION_TABLE,
        userRepo = userRepo,
        conversationParticipantRepo = conversationParticipantRepo,
        conversationQueryRepo = conversationQueryRepo,
        commandService = commandService,
        groupMembershipService = groupMembershipService,
        createChatRateLimiter = createChatRateLimiter,
        json = json,
    )
}
