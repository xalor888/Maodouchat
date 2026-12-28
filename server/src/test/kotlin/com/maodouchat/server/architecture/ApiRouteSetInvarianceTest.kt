package com.maodouchat.server.architecture

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * `/api` 路由集合不变量：把 `plugins/` 下每个 `verb("…")` 声明（递归扫描所有子目录）抽成
 * `VERB path` 文本集合，断言它精确等于冻结基线。
 *
 * 用途：路由文件按域 `git mv` 进子目录属于纯搬移，行为必须零变化。这个集合是「搬移没有
 * 丢掉或改动任何一个端点」的可执行证据，少一条、多一条、或动词/路径变一个字都会红。
 *
 * 口径说明：只认字符串字面量路径。`/api/bot/${spec.path}` 这类模板路径按源码字面量计入
 * （同模板在多文件出现时按集合去重）；`route("…")` 是分组不是端点，不计入。
 *
 * 已知盲区：`route("/api/admin") { get("/x") }` 这类嵌套声明只留下 `"/x"`，不以 `/api`
 * 开头，因此本测试看不到；跨文件嵌套同理。运行时真实 `/api` 端点是 569 条，本基线 332 条
 * 只覆盖字面量声明。完整覆盖面由 `ServerAuthzSurfaceRouteTest`（真实路由树枚举 + 冻结快照）
 * 负责，搬移路由时两个门禁都要绿。
 */
class ApiRouteSetInvarianceTest {

    @Test
    fun `api route set equals the frozen baseline`() {
        val actual = collectApiRoutes()
        val added = (actual - FROZEN_API_ROUTES).sorted()
        val removed = (FROZEN_API_ROUTES - actual).sorted()

        assertTrue(
            added.isEmpty() && removed.isEmpty(),
            buildString {
                appendLine("/api 路由集合与冻结基线不一致（共 ${actual.size} 条，基线 ${FROZEN_API_ROUTES.size} 条）。")
                if (added.isNotEmpty()) appendLine("  新增：$added")
                if (removed.isNotEmpty()) appendLine("  丢失：$removed")
            },
        )
        assertEquals(FROZEN_API_ROUTES.size, actual.size)
    }

    private fun collectApiRoutes(): Set<String> {
        val root = locateDirectory("src/main/kotlin/com/maodouchat/server/plugins")
        val routes = sortedSetOf<String>()
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .forEach { file ->
                ROUTE_DECLARATION.findAll(file.readText()).forEach { match ->
                    val path = match.groupValues[2]
                    if (path.startsWith("/api")) {
                        routes += "${match.groupValues[1].uppercase()} $path"
                    }
                }
            }
        assertTrue(routes.isNotEmpty(), "没有扫到任何 /api 路由，门禁无法给出有效结论。")
        return routes
    }

    private fun locateDirectory(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf { it.isDirectory }?.let { return it }
            File(dir, "server/$relative").takeIf { it.isDirectory }?.let { return it }
            dir = dir.parentFile
        }
        fail("找不到目录 $relative（从 user.dir=${System.getProperty("user.dir")} 向上查找均失败）")
    }


    private companion object {
        /** 与 `grep -roE '(get|post|put|delete|patch|head|options)\s*\("…"'` 等价的文本口径。 */
        val ROUTE_DECLARATION = Regex("""\b(get|post|put|delete|patch|head|options)\s*(?:<[^>]*>)?\s*\(\s*"([^"]*)"""")

        /**
         * 基线：当前实测 214 条 `VERB path`（Batch 11 将 12 条 `/api/bot/send*Hint` 字面量声明
         * 收敛至 `BOT_PRESENTATION_HINT_TABLE` 的 `post(spec.path)`；Batch 12 将 12 条只读 GET 探针
         * `getVersion`/`healthz`/`uptime`/`echoTime`/`versionz`/`statusz`/`getTrustFlags`/
         * `getServerTime`/`whoami`/`ping`/`getMyDescription`/`getMyName` 收敛至 `BOT_READ_PROBE_TABLE`
         * 的 `get(spec.path)`；Batch 13 将 3 条发送变体路由 `sendMessageSilent`/`sendMarkdown`/`sendNudge`
         * 收敛至 `BOT_SEND_VARIANT_TABLE` 的 `post(spec.path)`；Batch 17 将 3 条简单发送路由
         * `sendKeyValue`/`sendNotice`/`sendToast` 收敛至 `BOT_SIMPLE_SEND_TABLE` 的 `post(spec.path)`；
         * Batch 18 将 2 条骰子发送路由 `sendDice`/`sendDiceCustom` 收敛至 `BOT_DICE_SEND_TABLE` 的
         * `post(spec.path)`；Batch 19 将 7 条媒体发送路由 `sendSticker`/`sendPhoto`/`sendVideo`/
         * `sendAnimation`/`sendVoice`/`sendAudio`/`sendDocument` 收敛至 `BOT_MEDIA_SEND_TABLE` 的
         * `post(spec.path)`；Batch 20 将 2 条成员移除路由 `banChatMember`/`kickChatMember` 收敛至
         * `BOT_MEMBER_REMOVE_TABLE` 的 `post(spec.path)`；Batch 21 将 2 条群资料写路由
         * `setChatTitle`/`setChatDescription` 收敛至 `BOT_CHAT_PROFILE_WRITE_TABLE` 的
         * `post(spec.path)`；Batch 22 将 2 条投票关闭路由 `closePoll`/`stopPoll` 收敛至
         * `BOT_POLL_CLOSE_TABLE` 的 `post(spec.path)`；Batch 23 将 9 条展示卡片/状态推送路由
         * `sendStatus`/`sendHr`/`sendTable`/`sendBadge`/`sendProgress`/`sendCountdown`/
         * `sendAlert`/`sendRemind`/`sendDivider` 收敛至 `BOT_WIDGETS_STATUS_SEND_TABLE` 的
         * `post(spec.path)`；Batch 24 将 10 条剩余展示卡片路由 `sendQuoteCard`/`sendBanner`/
         * `sendJsonCard`/`sendTimeline`/`sendMetric`/`sendSteps`/`sendCompare`/
         * `sendMentionCard`/`sendNudgeCard`/`sendContactCard` 收敛至 `BOT_CARDS_SEND_TABLE` 的
         * `post(spec.path)`；Batch 25 将 6 条其余 service 消息发送路由 `sendCode`/`sendQuote`/
         * `sendChecklist`/`sendLocation`/`sendVenue`/`sendContact` 收敛至 `BOT_MISC_SEND_TABLE` 的
         * `post(spec.path)`；Batch 26 将 2 条成员升降权路由 `promoteChatMember`/`demoteChatMember`
         * 收敛至 `BOT_MEMBER_ROLE_TABLE` 的 `post(spec.path)`；Batch 27 将 2 条消息复制/转发路由
         * `copyMessage`/`forwardMessage` 收敛至 `BOT_FORWARD_COPY_TABLE` 的 `post(spec.path)`，
         * 此处同步移除这 2 条字面量（运行时 582 基线不变）；Batch 28 将 2 条开关投影路由
         * `getFeatureMatrix`/`getPublicStatus` 收敛至 `BOT_RUNTIME_FLAG_PROJECTION_ROUTES` 的
         * `get("/api/bot/${projection.path}")`，此处同步移除这 2 条字面量（模板字面量已冻结，运行时 582 基线不变）；Batch 29
         * 将 3 条消息置顶路由 `pinChatMessage`/`unpinChatMessage`/`unpinAllChatMessages` 收敛至
         * `BOT_PIN_TABLE` 的 `post(spec.path)`，此处同步移除这 3 条字面量（运行时 582 基线不变）；Batch 30
         * 将 2 条群头像路由 `setChatPhoto`/`deleteChatPhoto` 收敛至 `BOT_CHAT_AVATAR_TABLE` 的
         * `post(spec.path)`，此处同步移除这 2 条字面量（运行时 582 基线不变）；Batch 31 将 2 条
         * webhook 信息只读路由 `getWebhookInfo`/`webhookInfo` 收敛至 `BOT_WEBHOOK_INFO_READ_PROBE_ROUTES`
         * 的 `get(spec.path)`，此处同步移除这 2 条字面量（运行时 582 基线不变）；Batch 32 将 3 条
         * 命令集写路由 `setMyCommands`/`deleteMyCommands`/`clearCommands` 收敛至
         * `BOT_COMMANDS_WRITE_TABLE` 的 `post(spec.path)`，此处同步移除这 3 条字面量（运行时 582 基线不变）；Batch 33 将 2 条
         * Bot 用户侧交互路由 `bot-inbox`/`bot-callback` 收敛至 `BOT_USER_INTERACTION_TABLE` 的
         * `post(spec.path)`，此处同步移除这 2 条字面量（260 → 258，运行时 585 基线不变）；
         * `POST /api/bot/sendSecretHint` 410 墓碑、`POST /api/bot/sendMessage` 及 `getMyStats`/
         * `listChatPolls`/`getChatHistory`/`health`/`getMe`/`getFile`/`getChatInviteLink`/
         * `unbanChatMember` 保留原字面量；真实运行时路由树仍由 `ServerAuthzSurfaceRouteTest` /
         * `ApiRouteSurfaceSnapshot.kt` 585 基线全覆盖；2026-12 新增 Bot Inline Query 三条端点：
         * `POST /api/chats/{chatId}/inline-query`、`POST /api/bot/answerInlineQuery`、
         * `GET /api/chats/{chatId}/inline-query/{inlineQueryId}`，源码字面量基线 257 → 260；
         * 2026-12 新增频道讨论群绑定三条端点：`PUT/GET/DELETE /api/channels/{chatId}/discussion-group`，
         * 源码字面量基线 258 → 261，运行时快照 585 → 588；
         * 2026-12 新增频道帖子评论两条端点：`POST/GET /api/channels/{channelId}/posts/{postId}/comments`，
         * 源码字面量基线 261 → 263，运行时快照 588 → 590；
         * 2026-12 新增 Bot WebApp initData 两条端点：
         * `POST /api/bots/{botId}/webapp-session`、`POST /api/bot/verifyWebAppInitData`，
         * 源码字面量基线 263 → 265，运行时快照 590 → 592；
         * Batch 34 将 3 条 Bot 自述信息路由 `me`/`getMe`/`health` 收敛至
         * `BOT_SELF_INFO_TABLE` 的 `get(spec.path)`，此处同步移除这 3 条字面量
         * （265 → 262，运行时 592 基线不变）；
         * Batch 35 将 5 条 Bot 只读会话查询路由 `getChatAdministrators`/`getChatPins`/
         * `getChatHistory`/`listChatPolls`/`getChatMember` 收敛至 `BOT_CHAT_QUERY_TABLE`
         * 的 `get(spec.path)`，此处同步移除这 5 条字面量（262 → 257，运行时 592 基线不变）；
         * Batch 36 将 3 条 Bot 成员处置路由 `restrictChatMember`/`unbanChatMember`/
         * `setChatPermissions` 收敛至 `BOT_MEMBER_MODERATION_TABLE` 的 `post(spec.path)`，
         * 此处同步移除这 3 条字面量（257 → 254，运行时 592 基线不变）；
         * Batch 37 将 4 条 Bot 群邀请链接路由 `exportChatInviteLink`/`revokeChatInviteLink`/
         * `getInviteLink`/`getChatInviteLink` 收敛至 `BOT_INVITE_LINK_TABLE` 的 `get/post(spec.path)`，
         * 此处同步移除这 4 条字面量（254 → 250，运行时 592 基线不变）；
         * 2026-12 新增频道帖子评论编辑与删除两条端点：
         * `PUT/DELETE /api/channels/{channelId}/posts/{postId}/comments/{commentId}`，
         * 源码字面量基线 250 → 252，运行时快照 592 → 594；
         * Batch 38 将 2 条 Bot 投票路由 `POST /api/bot/votePoll`、`GET /api/bot/getPoll`
         * 收敛至 `BOT_POLL_TABLE` 的 `post/get(spec.path)`，此处同步移除这 2 条字面量
         * （252 → 250，运行时 594 基线不变）；
         * Batch 39 将 4 条 Bot 消息变更路由 `POST /api/bot/setMessageReaction`、
         * `POST /api/bot/editMessage`、`POST /api/bot/deleteMessage`、`POST /api/bot/starMessage`
         * 收敛至 `BOT_MESSAGE_MUTATION_TABLE` 的 `post(spec.path)`，此处同步移除这 4 条字面量
         * （250 → 246，运行时 594 基线不变）；
         * Batch 40 将 2 条 Bot Webhook 写路由 `POST /api/bot/setWebhook`、
         * `POST /api/bot/deleteWebhook` 收敛至 `BOT_WEBHOOK_TABLE` 的 `post(spec.path)`，
         * 此处同步移除这 2 条字面量（246 → 244，运行时 594 基线不变）；
         * Batch 41 将 3 条 Bot 动作路由 `POST /api/bot/sendChatAction`、
         * `POST /api/bot/logEvent`、`POST /api/bot/deleteUpdates` 收敛至
         * `BOT_ACTION_TABLE` 的 `post(spec.path)`，此处同步移除这 3 条字面量
         * （244 → 241，运行时 594 基线不变）；
         * Batch 42 将剩余 18 条单路由 Bot 端点收敛至 4 张表：`BOT_READ_QUERY_TABLE`（7 GET）、
         * `BOT_ENTITY_READ_TABLE`（2 GET）、`BOT_JSON_ACTION_TABLE`（6 POST）、
         * `BOT_POLL_CONTENT_TABLE`（3 POST），此处同步移除这 18 条字面量
         * （245 → 227，运行时快照不变）。
         * Batch 43 将 7 条 Bot 管理路由 `GET/POST /api/bots`、`DELETE /api/bots/{botId}`、
         * `POST /api/bots/{botId}/token`、`PUT /api/bots/{botId}/webhook`、
         * `PUT /api/bots/{botId}/webapp-url`、`PUT /api/bots/{botId}/enabled` 收敛至
         * `BOT_MANAGEMENT_TABLE`（227 → 220，运行时快照不变）；其余 19 个纯委托文件内联至装配层，
         * `BotHintSpec` 移入 `BotHintSpecTable.kt`、运行时旗标读取表移入 `BotRuntimeFlagTable.kt`。
         * Batch 44 将 6 条用户侧 Bot 路由收敛至 2 张表：`BOT_USER_FEATURE_TABLE`
         * （`POST /api/chats/{chatId}/inline-query`、`GET /api/chats/{chatId}/inline-query/{inlineQueryId}`、
         * `POST /api/bots/{botId}/webapp-session`）与 `BOT_INTERACTION_TABLE`
         * （`GET /api/chats/{chatId}/bot-commands`、`POST /api/bots/{botId}/dm`、`POST /api/chats/{chatId}/bots`），
         * 此处同步移除这 6 条字面量（220 → 214，运行时快照不变）。
         * 真正新增/删除端点时同步改这里，并说明原因。
         */
        val FROZEN_API_ROUTES: Set<String> = setOf(
            "DELETE /api/attachments/{id}",
            "DELETE /api/channels/{channelId}/posts/{postId}/comments/{commentId}",
            "DELETE /api/channels/{chatId}/discussion-group",
            "DELETE /api/chats/{chatId}/members/{memberId}",
            "DELETE /api/chats/{chatId}/topics/{topicId}",
            "DELETE /api/chats/{id}",
            "DELETE /api/friends/{friendId}",
            "DELETE /api/group-invitations/{inviteId}",
            "DELETE /api/keys/devices/{deviceId}",
            "DELETE /api/posts/images/{filename}",
            "DELETE /api/posts/{id}",
            "DELETE /api/posts/{id}/comments/{cid}",
            "DELETE /api/posts/{id}/comments/{cid}/like",
            "DELETE /api/posts/{id}/like",
            "DELETE /api/stories/images/{filename}",
            "DELETE /api/stories/videos/{filename}",
            "DELETE /api/stories/voices/{filename}",
            "DELETE /api/stories/{id}",
            "DELETE /api/stories/{id}/reaction",
            "DELETE /api/users/avatar",
            "DELETE /api/users/block/{uid}",
            "DELETE /api/users/me",
            "DELETE /api/users/me/username",
            "DELETE /api/users/nearby-location",
            "DELETE /api/users/push-tokens",
            "GET /api/admin/moderation/events",
            "GET /api/admin/moderation/rules",
            "GET /api/ai/settings",
            "GET /api/announcements/active",
            "GET /api/attachment-uploads/{id}",
            "GET /api/attachments/{id}",
            "GET /api/auth/oidc/callback",
            "GET /api/auth/oidc/status",
            "GET /api/auth/totp/status",
            "GET /api/bot/\${probe.path}",
            "GET /api/bot/\${projection.path}",
            "GET /api/bot/2faz",
            "GET /api/bot/burnz",
            "GET /api/bot/dvz",
            "GET /api/bot/fwlz",
            "GET /api/bot/getChatMemberCount",
            "GET /api/bot/getSecretSurfaceFlags",
            "GET /api/bot/listCapabilities",
            "GET /api/bot/ndz",
            "GET /api/bot/shieldz",
            "GET /api/bot/simz",
            "GET /api/bot/sntz",
            "GET /api/bot/ttlz",
            "GET /api/calls/ice-config",
            "GET /api/chains/{chainId}",
            "GET /api/channels/{chatId}/federation-following",
            "GET /api/channels/{chatId}/federation-followers",
            "GET /api/channels/{channelId}/posts/{postId}/comments",
            "GET /api/channels/{chatId}/discussion-group",
            "GET /api/channels/{chatId}/messages/{messageId}/views",
            "GET /api/channels/{chatId}/publisher-settings",
            "GET /api/channels/{chatId}/stats",
            "GET /api/chat-folders",
            "GET /api/chats",
            "GET /api/chats/{chatId}/audit",
            "GET /api/chats/{chatId}/avatar/file/{filename}",
            "GET /api/chats/{chatId}/chains",
            "GET /api/chats/{chatId}/checkins/me",
            "GET /api/chats/{chatId}/checkins/rank",
            "GET /api/chats/{chatId}/invitations",
            "GET /api/chats/{chatId}/members",
            "GET /api/chats/{chatId}/pins",
            "GET /api/chats/{chatId}/pk",
            "GET /api/chats/{chatId}/polls",
            "GET /api/chats/{chatId}/polls/sync",
            "GET /api/chats/{chatId}/sender-key-distributions",
            "GET /api/chats/{chatId}/topics",
            "GET /api/chats/{id}",
            "GET /api/client-prefs",
            "GET /api/e2ee/sealed-sender/certificate",
            "GET /api/files/avatar/{filename}",
            "GET /api/files/post-image/{filename}",
            "GET /api/files/story-image/{filename}",
            "GET /api/files/story-video/{filename}",
            "GET /api/files/story-voice/{filename}",
            "GET /api/friends",
            "GET /api/friends/requests/incoming",
            "GET /api/friends/requests/outgoing",
            "GET /api/group-invitations",
            "GET /api/health",
            "GET /api/keys/{userId}/devices",
            "GET /api/keys/{userId}/devices/{deviceId}/prekey-bundle",
            "GET /api/keys/{userId}/prekey-bundle",
            "GET /api/keys/{userId}/prekey-bundles",
            "GET /api/messages/starred",
            "GET /api/moderator/reports",
            "GET /api/pk/{pkId}",
            "GET /api/polls/{pollId}",
            "GET /api/posts",
            "GET /api/posts/{id}",
            "GET /api/posts/{id}/comments",
            "GET /api/posts/{id}/likers",
            "GET /api/privacy/presence-exceptions",
            "GET /api/public/app-update/latest.apk",
            "GET /api/public/channel/{username}",
            "GET /api/public/channels",
            "GET /api/public/profile/{username}",
            "GET /api/public/status",
            "GET /api/public/updates",
            "GET /api/push/verify-key",
            "GET /api/reports/mine",
            "GET /api/server/info",
            "GET /api/signaling/pending",
            "GET /api/status",
            "GET /api/stickers/manifest.json",
            "GET /api/stories",
            "GET /api/stories/close-friends",
            "GET /api/stories/{id}/viewers",
            "GET /api/users",
            "GET /api/users/blocks",
            "GET /api/users/blocks/details",
            "GET /api/users/me",
            "GET /api/users/me/public",
            "GET /api/users/nearby",
            "GET /api/users/nearby-location",
            "GET /api/users/notification-settings",
            "GET /api/users/privacy",
            "GET /api/users/search",
            "GET /api/users/{id}",
            "POST /api/admin/moderation/events/{eventId}/ack",
            "POST /api/admin/session",
            "POST /api/announcements/{id}/ack",
            "POST /api/attachment-uploads",
            "POST /api/attachments",
            "POST /api/auth/login",
            "POST /api/auth/logout",
            "POST /api/auth/logout-all",
            "POST /api/auth/oidc/exchange",
            "POST /api/auth/oidc/start",
            "POST /api/auth/oidc/unlink",
            "POST /api/auth/refresh",
            "POST /api/auth/register",
            "POST /api/auth/register-with-code",
            "POST /api/auth/reset-password",
            "POST /api/auth/send-code",
            "POST /api/auth/totp/confirm",
            "POST /api/auth/totp/disable",
            "POST /api/auth/totp/recover-codes",
            "POST /api/auth/totp/setup",
            "POST /api/bot/\${spec.path}",
            "POST /api/bot/sendMessage",
            "POST /api/bot/sendSecret2faGateHint",
            "POST /api/bot/sendSecretAutoDestroyHint",
            "POST /api/bot/sendSecretDeviceVerifyHint",
            "POST /api/bot/sendSecretForwardWhitelistHint",
            "POST /api/bot/sendSecretHint",
            "POST /api/bot/sendSecretNewDeviceRiskHint",
            "POST /api/bot/sendSecretScreenshotBurnHint",
            "POST /api/bot/sendSecretSessionNoticeHint",
            "POST /api/bot/sendSecretSimChangeHint",
            "POST /api/bot/setMyDescription",
            "POST /api/chains/{chainId}/entries",
            "POST /api/channels/{channelId}/posts/{postId}/comments",
            "POST /api/channels/{chatId}/federation-follow",
            "POST /api/channels/{chatId}/messages/{messageId}/views",
            "POST /api/channels/{username}/join",
            "POST /api/chats",
            "POST /api/chats/join-by-invite",
            "POST /api/chats/{chatId}/avatar",
            "POST /api/chats/{chatId}/chains",
            "POST /api/chats/{chatId}/checkins",
            "POST /api/chats/{chatId}/dissolve",
            "POST /api/chats/{chatId}/invite-token",
            "POST /api/chats/{chatId}/members",
            "POST /api/chats/{chatId}/messages/{messageId}/pin",
            "POST /api/chats/{chatId}/mute-all",
            "POST /api/chats/{chatId}/pk",
            "POST /api/chats/{chatId}/polls",
            "POST /api/chats/{chatId}/topics",
            "POST /api/chats/{chatId}/topics/read",
            "POST /api/e2ee/sealed-sender/verify",
            "POST /api/friends/requests",
            "POST /api/friends/requests/{id}/accept",
            "POST /api/friends/requests/{id}/cancel",
            "POST /api/friends/requests/{id}/reject",
            "POST /api/group-invitations/{inviteId}/accept",
            "POST /api/group-invitations/{inviteId}/decline",
            "POST /api/keys/devices/reset",
            "POST /api/keys/devices/{deviceId}/confirm",
            "POST /api/keys/upload",
            "POST /api/messages/{messageId}/star",
            "POST /api/moderator/reports/{reportId}/action",
            "POST /api/pk/{pkId}/close",
            "POST /api/pk/{pkId}/vote",
            "POST /api/polls/{pollId}/close",
            "POST /api/polls/{pollId}/vote",
            "POST /api/posts",
            "POST /api/posts/images",
            "POST /api/posts/{id}/comments",
            "POST /api/posts/{id}/comments/{cid}/like",
            "POST /api/posts/{id}/like",
            "POST /api/reports",
            "POST /api/signaling/hangup",
            "POST /api/signaling/send",
            "POST /api/stories",
            "POST /api/stories/images",
            "POST /api/stories/videos",
            "POST /api/stories/voices",
            "POST /api/stories/{id}/view",
            "POST /api/users/avatar",
            "POST /api/users/block/{uid}",
            "POST /api/users/change-password",
            "POST /api/users/push-tokens",
            "PUT /api/admin/moderation/rules/{ruleId}",
            "PUT /api/ai/settings",
            "PUT /api/attachment-uploads/{id}",
            "PUT /api/channels/{channelId}/posts/{postId}/comments/{commentId}",
            "PUT /api/channels/{chatId}/discussion-group",
            "PUT /api/channels/{chatId}/publisher-settings",
            "PUT /api/chat-folders",
            "PUT /api/chats/{chatId}/announcement",
            "PUT /api/chats/{chatId}/disappearing-messages",
            "PUT /api/chats/{chatId}/member-limit",
            "PUT /api/chats/{chatId}/members/me/nickname",
            "PUT /api/chats/{chatId}/members/{memberId}/mute",
            "PUT /api/chats/{chatId}/members/{memberId}/ownership",
            "PUT /api/chats/{chatId}/members/{memberId}/role",
            "PUT /api/chats/{chatId}/members/{memberId}/title",
            "PUT /api/chats/{chatId}/messages/{messageId}/topic",
            "PUT /api/chats/{chatId}/name",
            "PUT /api/chats/{chatId}/settings",
            "PUT /api/chats/{chatId}/topics/{topicId}",
            "PUT /api/chats/{chatId}/topics/{topicId}/read",
            "PUT /api/chats/{chatId}/username",
            "PUT /api/client-prefs",
            "PUT /api/internal/app-update",
            "PUT /api/keys/devices/{deviceId}/name",
            "PUT /api/moderator/reports/{reportId}/status",
            "PUT /api/posts/{id}",
            "PUT /api/posts/{id}/comments/{cid}",
            "PUT /api/privacy/presence-exceptions",
            "PUT /api/stories/close-friends",
            "PUT /api/stories/{id}/privacy",
            "PUT /api/stories/{id}/reaction",
            "PUT /api/users/me/username",
            "PUT /api/users/nearby-location",
            "PUT /api/users/notification-settings",
            "PUT /api/users/privacy",
            "PUT /api/users/profile",
        )
    }
}
