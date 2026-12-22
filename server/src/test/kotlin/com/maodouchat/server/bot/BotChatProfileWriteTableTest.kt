package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_CHAT_PROFILE_WRITE_TABLE
import com.maodouchat.server.plugins.BotChatProfileParseResult
import com.maodouchat.server.plugins.BotChatProfileWriteSpec
import com.maodouchat.server.repository.GroupMemberMutationResult
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotChatProfileWriteTableTest {

    private data class ExpectedChatProfileWrite(
        val path: String,
        val command: String,
        val notifyReason: String,
        val responseField: String,
        val invalidError: String,
        val tooLongError: String?,
    )

    private val expectedEntries = listOf(
        ExpectedChatProfileWrite(
            path = "/api/bot/setChatTitle",
            command = "setChatTitle",
            notifyReason = "GROUP_RENAMED",
            responseField = "title",
            invalidError = "chatId/title required (1-50)",
            tooLongError = null,
        ),
        ExpectedChatProfileWrite(
            path = "/api/bot/setChatDescription",
            command = "setChatDescription",
            notifyReason = "ANNOUNCEMENT_UPDATED",
            responseField = "description",
            invalidError = "chatId required",
            tooLongError = "description too long",
        ),
    )

    @Test
    fun `table contains 2 unique chat profile write routes with api bot prefix`() {
        assertEquals(2, expectedEntries.size)
        assertEquals(2, BOT_CHAT_PROFILE_WRITE_TABLE.size)

        val paths = BOT_CHAT_PROFILE_WRITE_TABLE.map(BotChatProfileWriteSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_CHAT_PROFILE_WRITE_TABLE")
        assertEquals(expectedEntries.map(ExpectedChatProfileWrite::path).toSet(), paths.toSet())

        val commands = BOT_CHAT_PROFILE_WRITE_TABLE.map(BotChatProfileWriteSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_CHAT_PROFILE_WRITE_TABLE")

        BOT_CHAT_PROFILE_WRITE_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact contract for path command notifyReason responseField and error messages`() {
        assertEquals(expectedEntries.size, BOT_CHAT_PROFILE_WRITE_TABLE.size)
        expectedEntries.zip(BOT_CHAT_PROFILE_WRITE_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
            assertEquals(expected.notifyReason, actual.notifyReason, "notifyReason mismatch for ${expected.path}")
            assertEquals(expected.responseField, actual.responseField, "responseField mismatch for ${expected.path}")
            assertEquals(expected.invalidError, actual.invalidError, "invalidError mismatch for ${expected.path}")
            assertEquals(expected.tooLongError, actual.tooLongError, "tooLongError mismatch for ${expected.path}")
        }
    }

    @Test
    fun `title and description specs differ on notifyReason failureMessage and responseField`() {
        val byPath = BOT_CHAT_PROFILE_WRITE_TABLE.associateBy(BotChatProfileWriteSpec::path)
        val title = assertNotNull(byPath["/api/bot/setChatTitle"])
        val description = assertNotNull(byPath["/api/bot/setChatDescription"])

        assertNotEquals(title.notifyReason, description.notifyReason, "notifyReason must differ")
        assertNotEquals(title.responseField, description.responseField, "responseField must differ")
        assertNotEquals(title.invalidError, description.invalidError, "invalidError must differ")
        assertNull(title.tooLongError, "setChatTitle must not declare tooLongError")
        assertEquals("description too long", description.tooLongError)

        GroupMemberMutationResult.entries.forEach { mutation ->
            val titleFailure = title.failureMessage(mutation)
            val descriptionFailure = description.failureMessage(mutation)
            assertEquals("set title failed: $mutation", titleFailure)
            assertEquals("set description failed: $mutation", descriptionFailure)
            assertNotEquals(titleFailure, descriptionFailure, "failureMessage must differ for $mutation")
        }
    }

    @Test
    fun `title parse returns Invalid for missing blank or overlong title and never TooLong`() {
        val title = assertNotNull(BOT_CHAT_PROFILE_WRITE_TABLE.find { it.path == "/api/bot/setChatTitle" })

        val invalidInputs = listOf(
            buildJsonObject {},
            buildJsonObject { put("chatId", "chat_1") },
            buildJsonObject { put("title", "New Title") },
            buildJsonObject { put("chatId", ""); put("title", "New Title") },
            buildJsonObject { put("chatId", "   "); put("title", "New Title") },
            buildJsonObject { put("chatId", "chat_1"); put("title", "") },
            buildJsonObject { put("chatId", "chat_1"); put("title", "   \t\n") },
            buildJsonObject { put("chatId", "chat_1"); put("title", "a".repeat(51)) },
            buildJsonObject { put("chatId", "chat_1"); put("title", "x".repeat(5000)) },
            buildJsonObject { put("chatId", "chat_1"); put("groupName", "b".repeat(51)) },
        )
        invalidInputs.forEach { payload ->
            val result = title.parse(payload)
            assertIs<BotChatProfileParseResult.Invalid>(result, "expected Invalid (never TooLong) for $payload")
            assertNotEquals<BotChatProfileParseResult>(BotChatProfileParseResult.TooLong, result)
        }

        // 恰好 50 字符（trim 后）应通过；title 优先于 groupName；chatId 无 trim。
        assertEquals(
            BotChatProfileParseResult.Ok(chatId = " chat_1 ", value = "a".repeat(50)),
            title.parse(buildJsonObject { put("chatId", " chat_1 "); put("title", "  ${"a".repeat(50)}  ") }),
        )
        assertEquals(
            BotChatProfileParseResult.Ok(chatId = "chat_1", value = "Fallback"),
            title.parse(buildJsonObject { put("chatId", "chat_1"); put("groupName", " Fallback ") }),
        )
        assertEquals(
            BotChatProfileParseResult.Ok(chatId = "chat_1", value = "null"),
            title.parse(buildJsonObject { put("chatId", "chat_1"); put("title", JsonNull); put("groupName", "Fallback") }),
        )
        assertEquals("Exact Title", title.responseValue("Exact Title"))
    }

    @Test
    fun `description parse distinguishes Invalid TooLong and Ok with blank announcement semantics`() {
        val description = assertNotNull(BOT_CHAT_PROFILE_WRITE_TABLE.find { it.path == "/api/bot/setChatDescription" })

        // 缺/空/纯空白 chatId -> Invalid（优先级高于长度校验）
        listOf(
            buildJsonObject {},
            buildJsonObject { put("description", "Hello") },
            buildJsonObject { put("chatId", ""); put("description", "Hello") },
            buildJsonObject { put("chatId", "   \t"); put("description", "a".repeat(1201)) },
        ).forEach { payload ->
            assertIs<BotChatProfileParseResult.Invalid>(description.parse(payload), "expected Invalid for $payload")
        }

        // chatId 有效且 trim 后超 1200 字符 -> TooLong
        assertIs<BotChatProfileParseResult.TooLong>(
            description.parse(buildJsonObject { put("chatId", "chat_1"); put("description", "a".repeat(1201)) }),
        )
        assertIs<BotChatProfileParseResult.TooLong>(
            description.parse(buildJsonObject { put("chatId", "chat_1"); put("announcement", "b".repeat(1201)) }),
        )

        // 恰好 1200 字符（trim 后）-> Ok
        assertEquals(
            BotChatProfileParseResult.Ok(chatId = "chat_1", value = "a".repeat(1200)),
            description.parse(buildJsonObject { put("chatId", "chat_1"); put("description", "  ${"a".repeat(1200)}  ") }),
        )

        // 正常文本 -> Ok；responseValue 原样返回；announcement 别名回退且存在性优先
        assertEquals(
            BotChatProfileParseResult.Ok(chatId = "chat_1", value = "Group desc"),
            description.parse(buildJsonObject { put("chatId", "chat_1"); put("announcement", " Group desc ") }),
        )
        assertEquals("Group desc", description.responseValue("Group desc"))

        // 空串 / 纯空白 -> Ok("", ...)；responseValue 与 announcement ?: "" 语义一致（空串 -> null -> ""）
        val emptyParsed = assertIs<BotChatProfileParseResult.Ok>(
            description.parse(buildJsonObject { put("chatId", "chat_1"); put("description", "   ") }),
        )
        assertEquals("", emptyParsed.value)
        assertNull(emptyParsed.value.takeIf { it.isNotBlank() })
        assertEquals("", description.responseValue(emptyParsed.value))
        assertEquals("", description.responseValue("   "))

        // 显式 null description 不回退 announcement，按字面量 "null" 透传
        assertEquals(
            BotChatProfileParseResult.Ok(chatId = "chat_1", value = "null"),
            description.parse(
                buildJsonObject {
                    put("chatId", "chat_1")
                    put("description", JsonNull)
                    put("announcement", "Fallback")
                },
            ),
        )
    }
}
