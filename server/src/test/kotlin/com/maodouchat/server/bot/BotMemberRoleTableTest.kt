package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_MEMBER_ROLE_TABLE
import com.maodouchat.server.plugins.BotMemberRoleFields
import com.maodouchat.server.plugins.BotMemberRoleSpec
import com.maodouchat.server.repository.GroupMemberMutationResult
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotMemberRoleTableTest {

    private data class ExpectedMemberRole(
        val path: String,
        val command: String,
        val notifyReason: String,
        val failurePrefix: String,
    )

    private val expectedEntries = listOf(
        ExpectedMemberRole(
            path = "/api/bot/promoteChatMember",
            command = "promoteChatMember",
            notifyReason = "ROLE_UPDATED",
            failurePrefix = "role update failed: ",
        ),
        ExpectedMemberRole(
            path = "/api/bot/demoteChatMember",
            command = "demoteChatMember",
            notifyReason = "MEMBER_ROLE_CHANGED",
            failurePrefix = "demote failed: ",
        ),
    )

    @Test
    fun `table contains 2 unique member role routes with api bot prefix`() {
        assertEquals(2, expectedEntries.size)
        assertEquals(2, BOT_MEMBER_ROLE_TABLE.size)

        val paths = BOT_MEMBER_ROLE_TABLE.map(BotMemberRoleSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_MEMBER_ROLE_TABLE")
        assertEquals(expectedEntries.map(ExpectedMemberRole::path).toSet(), paths.toSet())

        val commands = BOT_MEMBER_ROLE_TABLE.map(BotMemberRoleSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_MEMBER_ROLE_TABLE")

        BOT_MEMBER_ROLE_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact contract for path command notifyReason and failureError`() {
        assertEquals(expectedEntries.size, BOT_MEMBER_ROLE_TABLE.size)
        expectedEntries.zip(BOT_MEMBER_ROLE_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
            assertEquals(expected.notifyReason, actual.notifyReason, "notifyReason mismatch for ${expected.path}")
            GroupMemberMutationResult.entries.forEach { result ->
                assertEquals(
                    "${expected.failurePrefix}$result",
                    actual.failureError(result),
                    "failureError mismatch for ${expected.path} on $result",
                )
            }
        }
    }

    @Test
    fun `promote and demote specs differ on command notifyReason and failureError`() {
        val byPath = BOT_MEMBER_ROLE_TABLE.associateBy(BotMemberRoleSpec::path)
        val promote = assertNotNull(byPath["/api/bot/promoteChatMember"])
        val demote = assertNotNull(byPath["/api/bot/demoteChatMember"])

        assertNotEquals(promote.command, demote.command, "command must differ between promote and demote")
        assertNotEquals(
            promote.notifyReason,
            demote.notifyReason,
            "notifyReason must differ between promote and demote",
        )
        GroupMemberMutationResult.entries.forEach { result ->
            assertNotEquals(
                promote.failureError(result),
                demote.failureError(result),
                "failureError must differ between promote and demote on $result",
            )
        }
    }

    @Test
    fun `resolveRole uses parsed role for promote and fixed MEMBER for demote`() {
        val byPath = BOT_MEMBER_ROLE_TABLE.associateBy(BotMemberRoleSpec::path)
        val promote = assertNotNull(byPath["/api/bot/promoteChatMember"])
        val demote = assertNotNull(byPath["/api/bot/demoteChatMember"])

        assertEquals("ADMIN", promote.resolveRole(BotMemberRoleFields("chat_1", "user_1", "ADMIN")))
        assertEquals("MEMBER", promote.resolveRole(BotMemberRoleFields("chat_1", "user_1", "MEMBER")))
        assertEquals("MEMBER", demote.resolveRole(BotMemberRoleFields("chat_1", "user_1", null)))
        assertEquals("MEMBER", demote.resolveRole(BotMemberRoleFields("chat_1", "user_1", "ADMIN")))
    }

    @Test
    fun `parse rejects missing empty or blank chatId or userId and preserves valid fields`() {
        val byPath = BOT_MEMBER_ROLE_TABLE.associateBy(BotMemberRoleSpec::path)
        val promote = assertNotNull(byPath["/api/bot/promoteChatMember"])
        val demote = assertNotNull(byPath["/api/bot/demoteChatMember"])

        BOT_MEMBER_ROLE_TABLE.forEach { spec ->
            assertNull(spec.parse(buildJsonObject {}), "empty object must be rejected for ${spec.path}")
            assertNull(
                spec.parse(buildJsonObject { put("chatId", "chat_1") }),
                "missing userId must be rejected for ${spec.path}",
            )
            assertNull(
                spec.parse(buildJsonObject { put("userId", "user_1") }),
                "missing chatId must be rejected for ${spec.path}",
            )
            assertNull(
                spec.parse(buildJsonObject { put("chatId", ""); put("userId", "user_1") }),
                "empty chatId must be rejected for ${spec.path}",
            )
            assertNull(
                spec.parse(buildJsonObject { put("chatId", "chat_1"); put("userId", "") }),
                "empty userId must be rejected for ${spec.path}",
            )
            assertNull(
                spec.parse(buildJsonObject { put("chatId", "   "); put("userId", "user_1") }),
                "blank chatId must be rejected for ${spec.path}",
            )
            assertNull(
                spec.parse(buildJsonObject { put("chatId", "chat_1"); put("userId", "\t\n") }),
                "blank userId must be rejected for ${spec.path}",
            )
        }

        // promote: 缺 role/空/非 MEMBER -> "ADMIN"，小写/精确 "MEMBER" -> "MEMBER"，无 trim，JsonNull -> "null"。
        assertEquals(
            BotMemberRoleFields(chatId = "chat_1", userId = "user_1", role = "ADMIN"),
            promote.parse(buildJsonObject { put("chatId", "chat_1"); put("userId", "user_1") }),
        )
        assertEquals(
            BotMemberRoleFields(chatId = "chat_1", userId = "user_1", role = "MEMBER"),
            promote.parse(buildJsonObject { put("chatId", "chat_1"); put("userId", "user_1"); put("role", "member") }),
        )
        assertEquals(
            BotMemberRoleFields(chatId = "chat_1", userId = "user_1", role = "ADMIN"),
            promote.parse(buildJsonObject { put("chatId", "chat_1"); put("userId", "user_1"); put("role", "OWNER") }),
        )
        assertEquals(
            BotMemberRoleFields(chatId = "chat_1", userId = "user_1", role = "ADMIN"),
            promote.parse(buildJsonObject { put("chatId", "chat_1"); put("userId", "user_1"); put("role", "  ") }),
        )
        assertEquals(
            BotMemberRoleFields(chatId = " chat_1 ", userId = " user_1 ", role = "ADMIN"),
            promote.parse(buildJsonObject { put("chatId", " chat_1 "); put("userId", " user_1 ") }),
        )
        assertEquals(
            BotMemberRoleFields(chatId = "null", userId = "user_1", role = "ADMIN"),
            promote.parse(buildJsonObject { put("chatId", JsonNull); put("userId", "user_1"); put("role", JsonNull) }),
        )

        // demote: 无 role 字段（保持 null），无 trim，JsonNull -> "null"。
        assertEquals(
            BotMemberRoleFields(chatId = "chat_1", userId = "user_1", role = null),
            demote.parse(buildJsonObject { put("chatId", "chat_1"); put("userId", "user_1") }),
        )
        assertEquals(
            BotMemberRoleFields(chatId = " chat_1 ", userId = " user_1 ", role = null),
            demote.parse(buildJsonObject { put("chatId", " chat_1 "); put("userId", " user_1 ") }),
        )
        assertEquals(
            BotMemberRoleFields(chatId = "null", userId = "user_1", role = null),
            demote.parse(buildJsonObject { put("chatId", JsonNull); put("userId", "user_1") }),
        )
    }
}
