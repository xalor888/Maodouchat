package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_COMMANDS_WRITE_TABLE
import com.maodouchat.server.plugins.BotCommandsWriteSpec
import com.maodouchat.server.plugins.bot.parse.BotSetMyCommandsFieldsResult
import com.maodouchat.server.plugins.bot.parse.parseBotSetMyCommandsFields
import com.maodouchat.server.repository.BotCommandDef
import com.maodouchat.server.repository.BotRepository
import com.maodouchat.server.repository.normalizeCommands
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotCommandsWriteTableTest {

    private data class ExpectedCommandsWrite(
        val path: String,
        val command: String,
    )

    private val expectedEntries = listOf(
        ExpectedCommandsWrite(path = "/api/bot/setMyCommands", command = "setMyCommands"),
        ExpectedCommandsWrite(path = "/api/bot/deleteMyCommands", command = "deleteMyCommands"),
        ExpectedCommandsWrite(path = "/api/bot/clearCommands", command = "clearCommands"),
    )

    @Test
    fun `table contains 3 unique commands write routes with api bot prefix`() {
        assertEquals(3, expectedEntries.size)
        assertEquals(3, BOT_COMMANDS_WRITE_TABLE.size)

        val paths = BOT_COMMANDS_WRITE_TABLE.map(BotCommandsWriteSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_COMMANDS_WRITE_TABLE")
        assertEquals(expectedEntries.map(ExpectedCommandsWrite::path).toSet(), paths.toSet())

        val commands = BOT_COMMANDS_WRITE_TABLE.map(BotCommandsWriteSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_COMMANDS_WRITE_TABLE")

        BOT_COMMANDS_WRITE_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact path and command contract`() {
        assertEquals(expectedEntries.size, BOT_COMMANDS_WRITE_TABLE.size)
        expectedEntries.zip(BOT_COMMANDS_WRITE_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
        }
    }

    @Test
    fun `all three commands are pairwise distinct`() {
        val commands = BOT_COMMANDS_WRITE_TABLE.map(BotCommandsWriteSpec::command)
        assertEquals(3, commands.size)
        assertEquals(3, commands.toSet().size, "commands must be pairwise distinct: $commands")
    }

    @Test
    fun `spec init rejects invalid prefix or blank command`() {
        assertFailsWith<IllegalArgumentException> {
            BotCommandsWriteSpec(path = "/api/other/setMyCommands", command = "setMyCommands", execute = {})
        }
        assertFailsWith<IllegalArgumentException> {
            BotCommandsWriteSpec(path = "/api/bot/setMyCommands", command = "   ", execute = {})
        }
    }

    @Test
    fun `parseBotSetMyCommandsFields rejects missing or non-array commands`() {
        val invalidPayloads = listOf(
            buildJsonObject {},
            buildJsonObject { put("commands", JsonNull) },
            buildJsonObject { put("commands", "start") },
            buildJsonObject { put("commands", 42) },
            buildJsonObject { put("commands", buildJsonObject { put("command", "start") }) },
        )
        invalidPayloads.forEach { payload ->
            assertIs<BotSetMyCommandsFieldsResult.Invalid>(
                parseBotSetMyCommandsFields(payload),
                "expected Invalid for $payload",
            )
        }
    }

    @Test
    fun `parseBotSetMyCommandsFields drops non-object and blank items and preserves valid defs`() {
        val empty = assertIs<BotSetMyCommandsFieldsResult.Ok>(
            parseBotSetMyCommandsFields(buildJsonObject { put("commands", buildJsonArray {}) }),
        )
        assertEquals(emptyList(), empty.fields.commands)

        val mixed = assertIs<BotSetMyCommandsFieldsResult.Ok>(
            parseBotSetMyCommandsFields(
                buildJsonObject {
                    put(
                        "commands",
                        buildJsonArray {
                            add(buildJsonObject { put("command", "start"); put("description", "Start bot") })
                            add(buildJsonObject { put("command", "   "); put("description", "Missing cmd") })
                            add(buildJsonObject { put("command", "help"); put("description", "\t\n") })
                            add(buildJsonObject { put("command", "only_cmd") })
                            add(buildJsonObject { put("description", "only_desc") })
                            add(JsonNull)
                            add(buildJsonObject { put("command", "/Ping"); put("description", "  Check status  ") })
                        },
                    )
                },
            ),
        )
        assertEquals(
            listOf(
                BotCommandDef(command = "start", description = "Start bot"),
                BotCommandDef(command = "/Ping", description = "  Check status  "),
            ),
            mixed.fields.commands,
        )

        // 对象或数组型 command/description 触发 jsonPrimitive 显式失败（逐字保留原行为）。
        assertFailsWith<IllegalArgumentException> {
            parseBotSetMyCommandsFields(
                buildJsonObject {
                    put(
                        "commands",
                        buildJsonArray {
                            add(buildJsonObject { put("command", buildJsonObject {}); put("description", "desc") })
                        },
                    )
                },
            )
        }
    }

    @Test
    fun `normalizeCommands enforces pattern uniqueness and max 100`() {
        val normalized = BotRepository.normalizeCommands(
            listOf(
                BotCommandDef(command = " /Start_1 ", description = "  Start bot  "),
                BotCommandDef(command = "help", description = "Show help"),
            ),
        )
        assertEquals(
            listOf(
                BotCommandDef(command = "start_1", description = "Start bot"),
                BotCommandDef(command = "help", description = "Show help"),
            ),
            normalized,
        )

        // 超过 100 条 -> null
        val tooMany = (1..101).map { BotCommandDef(command = "cmd$it", description = "desc $it") }
        assertNull(BotRepository.normalizeCommands(tooMany))

        // 重复命令（归一化后）-> null
        assertNull(
            BotRepository.normalizeCommands(
                listOf(
                    BotCommandDef(command = "/start", description = "a"),
                    BotCommandDef(command = "START", description = "b"),
                ),
            ),
        )

        // 非法字符 -> null
        assertNull(BotRepository.normalizeCommands(listOf(BotCommandDef(command = "bad-cmd", description = "desc"))))

        // 空白描述 -> null
        assertNull(BotRepository.normalizeCommands(listOf(BotCommandDef(command = "ok", description = "   "))))
    }
}
