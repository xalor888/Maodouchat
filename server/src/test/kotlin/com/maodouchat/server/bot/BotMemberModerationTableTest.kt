package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_MEMBER_MODERATION_TABLE
import com.maodouchat.server.plugins.BotMemberModerationFields
import com.maodouchat.server.plugins.BotMemberModerationOutcome
import com.maodouchat.server.plugins.BotMemberModerationSpec
import com.maodouchat.server.plugins.BoundedRateLimiter
import com.maodouchat.server.plugins.configureBotMemberModerationTableRoutes
import com.maodouchat.server.repository.ConversationParticipantRepository
import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.repository.GroupMemberMutationResult
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Batch 36：`BOT_MEMBER_MODERATION_TABLE`（3 条成员处置 POST 路由）契约、校验与装配单测。 */
class BotMemberModerationTableTest {

    private data class ExpectedSpec(
        val path: String,
        val command: String,
        val missingError: String,
    )

    private val expectedSpecs = listOf(
        ExpectedSpec(
            path = "/api/bot/restrictChatMember",
            command = "restrictChatMember",
            missingError = "chatId/userId required",
        ),
        ExpectedSpec(
            path = "/api/bot/unbanChatMember",
            command = "unbanChatMember",
            missingError = "chatId/userId required",
        ),
        ExpectedSpec(
            path = "/api/bot/setChatPermissions",
            command = "setChatPermissions",
            missingError = "chatId/canSendMessages required",
        ),
    )

    private fun locatePluginsRoot(): File {
        val roots = listOf(
            File("src/main/kotlin/com/maodouchat/server/plugins"),
            File("server/src/main/kotlin/com/maodouchat/server/plugins"),
        )
        return roots.firstOrNull(File::isDirectory)
            ?: error("cannot locate plugins sources from ${File(".").absolutePath}")
    }

    @Test
    fun `table contains 3 unique paths and commands aligned with api bot prefix`() {
        assertEquals(3, BOT_MEMBER_MODERATION_TABLE.size)

        val paths = BOT_MEMBER_MODERATION_TABLE.map(BotMemberModerationSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_MEMBER_MODERATION_TABLE")

        val commands = BOT_MEMBER_MODERATION_TABLE.map(BotMemberModerationSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_MEMBER_MODERATION_TABLE")

        BOT_MEMBER_MODERATION_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact path command and missingError contract`() {
        assertEquals(expectedSpecs.size, BOT_MEMBER_MODERATION_TABLE.size)
        expectedSpecs.zip(BOT_MEMBER_MODERATION_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path)
            assertEquals(expected.command, actual.command)
            assertEquals(expected.missingError, actual.missingError)
        }
    }

    @Test
    fun `all 3 specs in table are mutually distinct`() {
        for (i in BOT_MEMBER_MODERATION_TABLE.indices) {
            for (j in i + 1 until BOT_MEMBER_MODERATION_TABLE.size) {
                val a = BOT_MEMBER_MODERATION_TABLE[i]
                val b = BOT_MEMBER_MODERATION_TABLE[j]
                assertNotEquals(a, b, "specs at index $i and $j must differ")
                assertNotEquals(a.path, b.path, "paths at index $i and $j must differ")
                assertNotEquals(a.command, b.command, "commands at index $i and $j must differ")
            }
        }
    }

    @Test
    fun `parse rejects missing or blank chatId userId and canSendMessages`() {
        val byPath = BOT_MEMBER_MODERATION_TABLE.associateBy(BotMemberModerationSpec::path)
        val restrict = assertNotNull(byPath["/api/bot/restrictChatMember"])
        val unban = assertNotNull(byPath["/api/bot/unbanChatMember"])
        val setPermissions = assertNotNull(byPath["/api/bot/setChatPermissions"])

        // 缺 chatId：三条都拒绝
        BOT_MEMBER_MODERATION_TABLE.forEach { spec ->
            assertNull(spec.parse(buildJsonObject {}), "empty object must be rejected for ${spec.path}")
            assertNull(
                spec.parse(buildJsonObject { put("userId", "u1"); put("canSendMessages", true) }),
                "missing chatId must be rejected for ${spec.path}",
            )
            assertNull(
                spec.parse(buildJsonObject { put("chatId", "   "); put("userId", "u1"); put("canSendMessages", true) }),
                "blank chatId must be rejected for ${spec.path}",
            )
        }

        // 缺 userId / 空白 userId：restrict 与 unban 拒绝
        listOf(restrict, unban).forEach { spec ->
            assertNull(
                spec.parse(buildJsonObject { put("chatId", "c1") }),
                "missing userId must be rejected for ${spec.path}",
            )
            assertNull(
                spec.parse(buildJsonObject { put("chatId", "c1"); put("userId", "") }),
                "empty userId must be rejected for ${spec.path}",
            )
            assertNull(
                spec.parse(buildJsonObject { put("chatId", "c1"); put("userId", "\t ") }),
                "blank userId must be rejected for ${spec.path}",
            )
        }

        // 缺 canSendMessages / 非布尔：setChatPermissions 拒绝
        assertNull(setPermissions.parse(buildJsonObject { put("chatId", "c1") }))
        assertNull(setPermissions.parse(buildJsonObject { put("chatId", "c1"); put("canSendMessages", JsonNull) }))
        assertNull(setPermissions.parse(buildJsonObject { put("chatId", "c1"); put("canSendMessages", "yes") }))
    }

    @Test
    fun `parse preserves valid fields aliases and defaults verbatim`() {
        val byPath = BOT_MEMBER_MODERATION_TABLE.associateBy(BotMemberModerationSpec::path)
        val restrict = assertNotNull(byPath["/api/bot/restrictChatMember"])
        val unban = assertNotNull(byPath["/api/bot/unbanChatMember"])
        val setPermissions = assertNotNull(byPath["/api/bot/setChatPermissions"])

        // restrict: untilDate 优先，mutedUntil 回退，缺省 0L，无 trim
        assertEquals(
            BotMemberModerationFields(chatId = " c1 ", userId = " u1 ", until = 12345L),
            restrict.parse(buildJsonObject { put("chatId", " c1 "); put("userId", " u1 "); put("untilDate", 12345L) }),
        )
        assertEquals(
            BotMemberModerationFields(chatId = "c1", userId = "u1", until = 67890L),
            restrict.parse(buildJsonObject { put("chatId", "c1"); put("userId", "u1"); put("mutedUntil", 67890L) }),
        )
        assertEquals(
            BotMemberModerationFields(chatId = "c1", userId = "u1", until = 0L),
            restrict.parse(buildJsonObject { put("chatId", "c1"); put("userId", "u1") }),
        )

        // unban: 仅 chatId + userId（无 trim，JsonNull -> "null"）
        assertEquals(
            BotMemberModerationFields(chatId = "c1", userId = "u1"),
            unban.parse(buildJsonObject { put("chatId", "c1"); put("userId", "u1") }),
        )
        assertEquals(
            BotMemberModerationFields(chatId = "null", userId = "u1"),
            unban.parse(buildJsonObject { put("chatId", JsonNull); put("userId", "u1") }),
        )

        // setChatPermissions: userId 为 null（对应 logCommand 第 3 参 null），can_send_messages / untilDate 别名回退
        assertEquals(
            BotMemberModerationFields(chatId = "c1", userId = null, canSend = false, until = 999L),
            setPermissions.parse(
                buildJsonObject {
                    put("chatId", "c1")
                    put("can_send_messages", false)
                    put("untilDate", 999L)
                },
            ),
        )
        assertEquals(
            BotMemberModerationFields(chatId = "c1", userId = null, canSend = true, until = 0L),
            setPermissions.parse(buildJsonObject { put("chatId", "c1"); put("canSendMessages", true) }),
        )
    }

    @Test
    fun `spec init rejects invalid path blank command and blank missingError`() {
        val dummyParse: (kotlinx.serialization.json.JsonObject) -> BotMemberModerationFields? = { null }
        val dummyMutate: suspend (com.maodouchat.server.plugins.BotMemberModerationContext) -> BotMemberModerationOutcome =
            { BotMemberModerationOutcome(GroupMemberMutationResult.UPDATED) }
        val dummyRespond: suspend (com.maodouchat.server.plugins.BotMemberModerationContext, BotMemberModerationOutcome) -> Unit =
            { _, _ -> }

        assertFailsWith<IllegalArgumentException> {
            BotMemberModerationSpec(
                path = "/api/other/restrictChatMember",
                command = "restrictChatMember",
                parse = dummyParse,
                missingError = "chatId/userId required",
                mutate = dummyMutate,
                respond = dummyRespond,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotMemberModerationSpec(
                path = "/api/bot/restrictChatMember",
                command = "   ",
                parse = dummyParse,
                missingError = "chatId/userId required",
                mutate = dummyMutate,
                respond = dummyRespond,
            )
        }
        assertFailsWith<IllegalArgumentException> {
            BotMemberModerationSpec(
                path = "/api/bot/restrictChatMember",
                command = "restrictChatMember",
                parse = dummyParse,
                missingError = "",
                mutate = dummyMutate,
                respond = dummyRespond,
            )
        }
    }

    @Test
    fun `registrar validates required repositories and assembly removes deleted files`() {
        val byCommand = BOT_MEMBER_MODERATION_TABLE.associateBy(BotMemberModerationSpec::command)
        val participantRepo = ConversationParticipantRepository()
        val queryRepo = ConversationQueryRepository()
        val rateLimiter = BoundedRateLimiter()
        val json = Json { ignoreUnknownKeys = true }

        listOf("restrictChatMember", "unbanChatMember", "setChatPermissions").forEach { command ->
            assertFailsWith<IllegalArgumentException> {
                testApplication {
                    routing {
                        configureBotMemberModerationTableRoutes(
                            specs = listOf(assertNotNull(byCommand[command])),
                            conversationParticipantRepo = participantRepo,
                            conversationQueryRepo = queryRepo,
                            botSendRateLimiter = rateLimiter,
                            json = json,
                        )
                    }
                    startApplication()
                }
            }
        }

        val root = locatePluginsRoot()
        listOf(
            "BotMemberRestrictMuteRoutes.kt",
            "BotMemberRestrictBanRoutes.kt",
            "BotMediaGroupMemberRoleRoutes.kt",
        ).forEach { deleted ->
            assertTrue(
                root.walkTopDown().none { it.isFile && it.name == deleted },
                "deleted route file must not remain: $deleted",
            )
        }
        assertTrue(
            root.walkTopDown().any { it.isFile && it.name == "BotMemberModerationTable.kt" },
            "BotMemberModerationTable.kt must exist under plugins/",
        )
    }
}
