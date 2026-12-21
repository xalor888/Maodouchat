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
         * 基线：当前实测 331 条 `VERB path`（Batch 11 将 12 条 `/api/bot/send*Hint` 字面量声明
         * 收敛至 `BOT_PRESENTATION_HINT_TABLE` 的 `post(spec.path)`，此处同步移除这 12 条字面量；
         * `POST /api/bot/sendSecretHint` 410 墓碑保留原字面量；真实运行时路由树仍由
         * `ServerAuthzSurfaceRouteTest` / `ApiRouteSurfaceSnapshot.kt` 582 基线全覆盖）。
         * 真正新增/删除端点时同步改这里，并说明原因。
         */
        val FROZEN_API_ROUTES: Set<String> = setOf(
            "DELETE /api/attachments/{id}",
            "DELETE /api/bots/{botId}",
            "DELETE /api/chats/{chatId}/members/{memberId}",
            "DELETE /api/chats/{id}",
            "DELETE /api/friends/{friendId}",
            "DELETE /api/group-invitations/{inviteId}",
            "DELETE /api/keys/devices/{deviceId}",
            "DELETE /api/posts/images/{filename}",
            "DELETE /api/posts/{id}",
            "DELETE /api/posts/{id}/comments/{cid}",
            "DELETE /api/posts/{id}/comments/{cid}/like",
            "DELETE /api/posts/{id}/like",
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
            "GET /api/bot/chats",
            "GET /api/bot/dvz",
            "GET /api/bot/echoTime",
            "GET /api/bot/fwlz",
            "GET /api/bot/getChat",
            "GET /api/bot/getChatAdministrators",
            "GET /api/bot/getChatHistory",
            "GET /api/bot/getChatIds",
            "GET /api/bot/getChatInviteLink",
            "GET /api/bot/getChatMember",
            "GET /api/bot/getChatMemberCount",
            "GET /api/bot/getChatPins",
            "GET /api/bot/getCommandStats",
            "GET /api/bot/getFeatureMatrix",
            "GET /api/bot/getFile",
            "GET /api/bot/getInviteLink",
            "GET /api/bot/getMe",
            "GET /api/bot/getMyCommands",
            "GET /api/bot/getMyCommandsCount",
            "GET /api/bot/getMyDescription",
            "GET /api/bot/getMyName",
            "GET /api/bot/getMyStats",
            "GET /api/bot/getPoll",
            "GET /api/bot/getPublicStatus",
            "GET /api/bot/getSecretSurfaceFlags",
            "GET /api/bot/getServerTime",
            "GET /api/bot/getTrustFlags",
            "GET /api/bot/getUpdates",
            "GET /api/bot/getVersion",
            "GET /api/bot/getWebhookInfo",
            "GET /api/bot/health",
            "GET /api/bot/healthz",
            "GET /api/bot/listCapabilities",
            "GET /api/bot/listChatPolls",
            "GET /api/bot/me",
            "GET /api/bot/ndz",
            "GET /api/bot/ping",
            "GET /api/bot/shieldz",
            "GET /api/bot/simz",
            "GET /api/bot/sntz",
            "GET /api/bot/statusz",
            "GET /api/bot/ttlz",
            "GET /api/bot/uptime",
            "GET /api/bot/versionz",
            "GET /api/bot/webhookInfo",
            "GET /api/bot/whoami",
            "GET /api/bots",
            "GET /api/calls/ice-config",
            "GET /api/chains/{chainId}",
            "GET /api/channels/{chatId}/messages/{messageId}/views",
            "GET /api/chat-folders",
            "GET /api/chats",
            "GET /api/chats/{chatId}/audit",
            "GET /api/chats/{chatId}/avatar/file/{filename}",
            "GET /api/chats/{chatId}/bot-commands",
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
            "GET /api/chats/{id}",
            "GET /api/client-prefs",
            "GET /api/e2ee/sealed-sender/certificate",
            "GET /api/files/avatar/{filename}",
            "GET /api/files/post-image/{filename}",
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
            "GET /api/public/profile/{username}",
            "GET /api/public/status",
            "GET /api/public/updates",
            "GET /api/push/verify-key",
            "GET /api/reports/mine",
            "GET /api/server/info",
            "GET /api/signaling/pending",
            "GET /api/status",
            "GET /api/stickers/manifest.json",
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
            "POST /api/bot/answerCallbackQuery",
            "POST /api/bot/banChatMember",
            "POST /api/bot/clearCommands",
            "POST /api/bot/closePoll",
            "POST /api/bot/copyMessage",
            "POST /api/bot/deleteChatPhoto",
            "POST /api/bot/deleteMessage",
            "POST /api/bot/deleteMyCommands",
            "POST /api/bot/deleteUpdates",
            "POST /api/bot/deleteWebhook",
            "POST /api/bot/demoteChatMember",
            "POST /api/bot/echo",
            "POST /api/bot/editMessage",
            "POST /api/bot/editMessageCaption",
            "POST /api/bot/exportChatInviteLink",
            "POST /api/bot/forwardMessage",
            "POST /api/bot/kickChatMember",
            "POST /api/bot/leaveChat",
            "POST /api/bot/logEvent",
            "POST /api/bot/pinChatMessage",
            "POST /api/bot/promoteChatMember",
            "POST /api/bot/restrictChatMember",
            "POST /api/bot/revokeChatInviteLink",
            "POST /api/bot/sendAlert",
            "POST /api/bot/sendAnimation",
            "POST /api/bot/sendAudio",
            "POST /api/bot/sendBadge",
            "POST /api/bot/sendBanner",
            "POST /api/bot/sendChatAction",
            "POST /api/bot/sendChecklist",
            "POST /api/bot/sendCode",
            "POST /api/bot/sendCompare",
            "POST /api/bot/sendContact",
            "POST /api/bot/sendContactCard",
            "POST /api/bot/sendCountdown",
            "POST /api/bot/sendDice",
            "POST /api/bot/sendDiceCustom",
            "POST /api/bot/sendDivider",
            "POST /api/bot/sendDocument",
            "POST /api/bot/sendHr",
            "POST /api/bot/sendJsonCard",
            "POST /api/bot/sendKeyValue",
            "POST /api/bot/sendLocation",
            "POST /api/bot/sendMarkdown",
            "POST /api/bot/sendMentionCard",
            "POST /api/bot/sendMessage",
            "POST /api/bot/sendMessageSilent",
            "POST /api/bot/sendMetric",
            "POST /api/bot/sendNotice",
            "POST /api/bot/sendNudge",
            "POST /api/bot/sendNudgeCard",
            "POST /api/bot/sendPhoto",
            "POST /api/bot/sendPoll",
            "POST /api/bot/sendPollQuiz",
            "POST /api/bot/sendProgress",
            "POST /api/bot/sendQuote",
            "POST /api/bot/sendQuoteCard",
            "POST /api/bot/sendRemind",
            "POST /api/bot/sendSecret2faGateHint",
            "POST /api/bot/sendSecretAutoDestroyHint",
            "POST /api/bot/sendSecretDeviceVerifyHint",
            "POST /api/bot/sendSecretForwardWhitelistHint",
            "POST /api/bot/sendSecretHint",
            "POST /api/bot/sendSecretNewDeviceRiskHint",
            "POST /api/bot/sendSecretScreenshotBurnHint",
            "POST /api/bot/sendSecretSessionNoticeHint",
            "POST /api/bot/sendSecretSimChangeHint",
            "POST /api/bot/sendStatus",
            "POST /api/bot/sendSteps",
            "POST /api/bot/sendSticker",
            "POST /api/bot/sendTable",
            "POST /api/bot/sendTimeline",
            "POST /api/bot/sendToast",
            "POST /api/bot/sendVenue",
            "POST /api/bot/sendVideo",
            "POST /api/bot/sendVoice",
            "POST /api/bot/setChatDescription",
            "POST /api/bot/setChatPermissions",
            "POST /api/bot/setChatPhoto",
            "POST /api/bot/setChatTitle",
            "POST /api/bot/setMessageReaction",
            "POST /api/bot/setMyCommands",
            "POST /api/bot/setMyDescription",
            "POST /api/bot/setMyName",
            "POST /api/bot/setWebhook",
            "POST /api/bot/starMessage",
            "POST /api/bot/stopPoll",
            "POST /api/bot/unbanChatMember",
            "POST /api/bot/unpinAllChatMessages",
            "POST /api/bot/unpinChatMessage",
            "POST /api/bot/votePoll",
            "POST /api/bots",
            "POST /api/bots/{botId}/dm",
            "POST /api/bots/{botId}/token",
            "POST /api/chains/{chainId}/entries",
            "POST /api/channels/{chatId}/messages/{messageId}/views",
            "POST /api/channels/{username}/join",
            "POST /api/chats",
            "POST /api/chats/join-by-invite",
            "POST /api/chats/{chatId}/avatar",
            "POST /api/chats/{chatId}/bot-callback",
            "POST /api/chats/{chatId}/bot-inbox",
            "POST /api/chats/{chatId}/bots",
            "POST /api/chats/{chatId}/chains",
            "POST /api/chats/{chatId}/checkins",
            "POST /api/chats/{chatId}/dissolve",
            "POST /api/chats/{chatId}/invite-token",
            "POST /api/chats/{chatId}/members",
            "POST /api/chats/{chatId}/messages/{messageId}/pin",
            "POST /api/chats/{chatId}/mute-all",
            "POST /api/chats/{chatId}/pk",
            "POST /api/chats/{chatId}/polls",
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
            "POST /api/users/avatar",
            "POST /api/users/block/{uid}",
            "POST /api/users/change-password",
            "POST /api/users/push-tokens",
            "PUT /api/admin/moderation/rules/{ruleId}",
            "PUT /api/ai/settings",
            "PUT /api/attachment-uploads/{id}",
            "PUT /api/bots/{botId}/enabled",
            "PUT /api/bots/{botId}/webhook",
            "PUT /api/chat-folders",
            "PUT /api/chats/{chatId}/announcement",
            "PUT /api/chats/{chatId}/disappearing-messages",
            "PUT /api/chats/{chatId}/member-limit",
            "PUT /api/chats/{chatId}/members/me/nickname",
            "PUT /api/chats/{chatId}/members/{memberId}/mute",
            "PUT /api/chats/{chatId}/members/{memberId}/ownership",
            "PUT /api/chats/{chatId}/members/{memberId}/role",
            "PUT /api/chats/{chatId}/members/{memberId}/title",
            "PUT /api/chats/{chatId}/name",
            "PUT /api/chats/{chatId}/settings",
            "PUT /api/chats/{chatId}/username",
            "PUT /api/client-prefs",
            "PUT /api/internal/app-update",
            "PUT /api/keys/devices/{deviceId}/name",
            "PUT /api/moderator/reports/{reportId}/status",
            "PUT /api/posts/{id}",
            "PUT /api/posts/{id}/comments/{cid}",
            "PUT /api/privacy/presence-exceptions",
            "PUT /api/users/me/username",
            "PUT /api/users/nearby-location",
            "PUT /api/users/notification-settings",
            "PUT /api/users/privacy",
            "PUT /api/users/profile",
        )
    }
}
