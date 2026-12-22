package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_MEMBER_REMOVE_TABLE
import com.maodouchat.server.plugins.BotMemberRemoveFields
import com.maodouchat.server.plugins.BotMemberRemoveSpec
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotMemberRemoveTableTest {

    private data class ExpectedMemberRemove(
        val path: String,
        val command: String,
        val failurePrefix: String,
        val resultKey: String,
    )

    private val expectedEntries = listOf(
        ExpectedMemberRemove(
            path = "/api/bot/banChatMember",
            command = "banChatMember",
            failurePrefix = "ban",
            resultKey = "removed",
        ),
        ExpectedMemberRemove(
            path = "/api/bot/kickChatMember",
            command = "kickChatMember",
            failurePrefix = "kick",
            resultKey = "kicked",
        ),
    )

    @Test
    fun `table contains 2 unique member remove routes with api bot prefix`() {
        assertEquals(2, expectedEntries.size)
        assertEquals(2, BOT_MEMBER_REMOVE_TABLE.size)

        val paths = BOT_MEMBER_REMOVE_TABLE.map(BotMemberRemoveSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_MEMBER_REMOVE_TABLE")
        assertEquals(expectedEntries.map(ExpectedMemberRemove::path).toSet(), paths.toSet())

        val commands = BOT_MEMBER_REMOVE_TABLE.map(BotMemberRemoveSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_MEMBER_REMOVE_TABLE")

        BOT_MEMBER_REMOVE_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact contract for path command failurePrefix and resultKey`() {
        assertEquals(expectedEntries.size, BOT_MEMBER_REMOVE_TABLE.size)
        expectedEntries.zip(BOT_MEMBER_REMOVE_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
            assertEquals(expected.failurePrefix, actual.failurePrefix, "failurePrefix mismatch for ${expected.path}")
            assertEquals(expected.resultKey, actual.resultKey, "resultKey mismatch for ${expected.path}")
        }
    }

    @Test
    fun `ban and kick specs differ on command failurePrefix and resultKey`() {
        val byPath = BOT_MEMBER_REMOVE_TABLE.associateBy(BotMemberRemoveSpec::path)
        val ban = assertNotNull(byPath["/api/bot/banChatMember"])
        val kick = assertNotNull(byPath["/api/bot/kickChatMember"])

        assertNotEquals(ban.command, kick.command, "command must differ between banChatMember and kickChatMember")
        assertNotEquals(
            ban.failurePrefix,
            kick.failurePrefix,
            "failurePrefix must differ between banChatMember and kickChatMember",
        )
        assertNotEquals(
            ban.resultKey,
            kick.resultKey,
            "resultKey must differ between banChatMember and kickChatMember",
        )

        assertEquals(setOf("banChatMember", "kickChatMember"), setOf(ban.command, kick.command))
        assertEquals(setOf("ban", "kick"), setOf(ban.failurePrefix, kick.failurePrefix))
        assertEquals(setOf("removed", "kicked"), setOf(ban.resultKey, kick.resultKey))
    }

    @Test
    fun `parse rejects missing empty or blank fields and preserves valid chatId and userId`() {
        BOT_MEMBER_REMOVE_TABLE.forEach { spec ->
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

            assertEquals(
                BotMemberRemoveFields(chatId = "chat_1", userId = "user_1"),
                spec.parse(buildJsonObject { put("chatId", "chat_1"); put("userId", "user_1") }),
                "valid payload mismatch for ${spec.path}",
            )
            // 与原 parse 一致：两字段均无 trim，显式 JSON null 按字面量 "null" 透传。
            assertEquals(
                BotMemberRemoveFields(chatId = " chat_1 ", userId = " user_1 "),
                spec.parse(buildJsonObject { put("chatId", " chat_1 "); put("userId", " user_1 ") }),
                "no-trim behavior mismatch for ${spec.path}",
            )
            assertEquals(
                BotMemberRemoveFields(chatId = "null", userId = "user_1"),
                spec.parse(buildJsonObject { put("chatId", JsonNull); put("userId", "user_1") }),
                "explicit JsonNull behavior mismatch for ${spec.path}",
            )
        }
    }
}
