package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_POLL_CONTENT_TABLE
import com.maodouchat.server.plugins.BotPollContentFields
import com.maodouchat.server.plugins.BotPollContentParseResult
import com.maodouchat.server.plugins.BotPollContentSpec
import com.maodouchat.server.plugins.validateBotPollContentSpecs
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BotPollContentTableTest {

    private data class ExpectedSpec(
        val path: String,
        val command: String,
        val requireDeliverableBeforeFlag: Boolean,
        val disabledError: String,
    )

    private val expectedSpecs = listOf(
        ExpectedSpec("/api/bot/editMessageCaption", "editMessageCaption", false, "message_edit_disabled"),
        ExpectedSpec("/api/bot/sendPollQuiz", "sendPollQuiz", false, "group_play_disabled"),
        ExpectedSpec("/api/bot/sendPoll", "sendPoll", true, "polls_disabled"),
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
    fun `table matches exact path command deliverable flag and disabled error contract`() {
        assertEquals(expectedSpecs.size, BOT_POLL_CONTENT_TABLE.size)
        expectedSpecs.zip(BOT_POLL_CONTENT_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path)
            assertEquals(expected.command, actual.command)
            assertEquals(expected.requireDeliverableBeforeFlag, actual.requireDeliverableBeforeFlag)
            assertEquals(expected.disabledError, actual.disabledError)
        }
    }

    @Test
    fun `parse preserves exact 400 messages and normalized fields`() {
        val byCommand = BOT_POLL_CONTENT_TABLE.associateBy(BotPollContentSpec::command)

        val editCaption = assertNotNull(byCommand["editMessageCaption"])
        assertEquals(
            BotPollContentParseResult.Invalid("messageId required"),
            editCaption.parse(buildJsonObject {}),
        )
        val editOk = editCaption.parse(buildJsonObject {
            put("messageId", "m1")
            put("caption", "new cap")
        }) as BotPollContentParseResult.Ok
        assertEquals("m1", editOk.fields.messageId)
        assertEquals("new cap", editOk.fields.caption)

        val quiz = assertNotNull(byCommand["sendPollQuiz"])
        assertEquals(
            BotPollContentParseResult.Invalid("chatId/question/options required"),
            quiz.parse(buildJsonObject {}),
        )
        val quizOk = quiz.parse(buildJsonObject {
            put("chatId", "c1")
            put("question", "2+2?")
            put("options", buildJsonArray { add("3"); add("4") })
            put("correctOptionIndex", 1)
        }) as BotPollContentParseResult.Ok
        assertEquals("c1", quizOk.fields.chatId)
        assertEquals(listOf("3", "4"), quizOk.fields.options)
        assertEquals(1, quizOk.fields.correctOptionIndex)

        val poll = assertNotNull(byCommand["sendPoll"])
        assertEquals(
            BotPollContentParseResult.Invalid("chatId/question/options(>=2) required"),
            poll.parse(buildJsonObject {
                put("chatId", "c1")
                put("question", "Q?")
                put("options", buildJsonArray { add("only one") })
            }),
        )
        val pollOk = poll.parse(buildJsonObject {
            put("chatId", "c1")
            put("question", "Q?")
            put("options", buildJsonArray { add("A"); add("B") })
            put("multi", true)
        }) as BotPollContentParseResult.Ok
        assertEquals(listOf("A", "B"), pollOk.fields.options)
        assertTrue(pollOk.fields.multi)
    }

    @Test
    fun `spec init and validator reject invalid or duplicate entries`() {
        val dummyParse: (kotlinx.serialization.json.JsonObject) -> BotPollContentParseResult = {
            BotPollContentParseResult.Ok(BotPollContentFields())
        }
        val dummyExecute: suspend (com.maodouchat.server.plugins.BotPollContentContext) -> Unit = {}
        assertFailsWith<IllegalArgumentException> {
            BotPollContentSpec("/api/other/sendPoll", "sendPoll", true, { true }, "err", dummyParse, dummyExecute)
        }
        assertFailsWith<IllegalArgumentException> {
            BotPollContentSpec("/api/bot/sendPoll", "   ", true, { true }, "err", dummyParse, dummyExecute)
        }
        assertFailsWith<IllegalArgumentException> {
            BotPollContentSpec("/api/bot/sendPoll", "sendPoll", true, { true }, "   ", dummyParse, dummyExecute)
        }
        assertFailsWith<IllegalArgumentException> {
            BotPollContentParseResult.Invalid("   ")
        }
        val first = BotPollContentSpec("/api/bot/sendPoll", "sendPoll", true, { true }, "err", dummyParse, dummyExecute)
        assertFailsWith<IllegalArgumentException> {
            validateBotPollContentSpecs(listOf(first, first.copy(command = "other")))
        }
        assertFailsWith<IllegalArgumentException> {
            validateBotPollContentSpecs(listOf(first, first.copy(path = "/api/bot/other")))
        }
    }

    @Test
    fun `legacy single route files are removed and table file exists`() {
        val root = locatePluginsRoot()
        listOf(
            "bot/routes/BotPollEditOpsRoutes.kt",
            "bot/routes/BotPollQuizSendRoutes.kt",
            "bot/routes/BotPollSendRoutes.kt",
        ).forEach { rel ->
            assertTrue(!File(root, rel).exists(), "$rel should be deleted after convergence")
        }
        assertTrue(File(root, "bot/table/BotPollContentTable.kt").isFile)
    }
}
