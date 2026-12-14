package com.maodouchat.domain.messaging

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AgentInboxExtractPolicyTest {

    private val sentAt = Instant.parse("2026-12-08T02:00:00Z").toEpochMilli()

    private fun source(index: Int, text: String, title: String = "产品群") = InboxExtractSource(
        index = index,
        chatId = "c-$index",
        chatTitle = title,
        sender = "Alice",
        text = text,
        sentAtMillis = sentAt,
    )

    @Test
    fun `instruction tells the model to quote line numbers and time wording`() {
        val instruction = AgentInboxExtractPolicy.instruction(truncated = true)

        assertTrue(instruction.contains("编号"))
        assertTrue(instruction.contains("逐字"))
        assertTrue(instruction.contains("不要编造"))
        assertTrue(instruction.contains("只覆盖最近一部分"))
    }

    @Test
    fun `parse accepts tab separated candidates and drops noise`() {
        val parsed = AgentInboxExtractPolicy.parse(
            """
            好的，下面是结果：
            mention	1	
            question	2	
            commitment	3	明天下午3点
            question	2	
            随便一行没有制表符
            """.trimIndent()
        )

        val candidates = (parsed as InboxExtractParse.Candidates).items
        assertEquals(
            listOf(
                InboxExtractCandidate(InboxExtractKind.MENTION, 1, null),
                InboxExtractCandidate(InboxExtractKind.QUESTION, 2, null),
                InboxExtractCandidate(InboxExtractKind.COMMITMENT, 3, "明天下午3点"),
            ),
            candidates,
        )
    }

    @Test
    fun `parse treats the explicit none answer as no items`() {
        assertEquals(InboxExtractParse.None, AgentInboxExtractPolicy.parse("无"))
        assertEquals(InboxExtractParse.None, AgentInboxExtractPolicy.parse("没有"))
        assertEquals(InboxExtractParse.None, AgentInboxExtractPolicy.parse("无。"))
    }

    @Test
    fun `blank or unparseable output is a failure rather than an empty list`() {
        assertEquals(InboxExtractParse.Invalid, AgentInboxExtractPolicy.parse(""))
        assertEquals(
            InboxExtractParse.Invalid,
            AgentInboxExtractPolicy.parse("模型今天不想输出结构化结果"),
        )
    }

    @Test
    fun `assemble resolves due text against the source message time`() {
        val items = AgentInboxExtractPolicy.assemble(
            sources = listOf(
                source(1, "明天下午3点前把预算表发我"),
                source(2, "这个方案你确认一下"),
            ),
            candidates = listOf(
                InboxExtractCandidate(InboxExtractKind.COMMITMENT, 1, "明天下午3点"),
                InboxExtractCandidate(InboxExtractKind.QUESTION, 2, null),
            ),
        )

        assertEquals(2, items.size)
        val commitment = items.first()
        assertEquals("c-1", commitment.chatId)
        assertEquals("明天下午3点前把预算表发我", commitment.text)
        assertEquals("明天下午3点", commitment.dueRaw)
        assertEquals(
            LocalDateTime.of(2026, 12, 9, 15, 0),
            commitment.due?.dateTime,
        )
        assertNull(items[1].due)
    }

    @Test
    fun `assemble keeps the raw wording when the time cannot be resolved`() {
        val items = AgentInboxExtractPolicy.assemble(
            sources = listOf(source(1, "明天3点碰一下")),
            candidates = listOf(InboxExtractCandidate(InboxExtractKind.COMMITMENT, 1, "明天3点")),
        )

        assertEquals("明天3点", items.single().dueRaw)
        assertNull(items.single().due)
    }

    @Test
    fun `assemble drops out of range lines and duplicate items`() {
        val items = AgentInboxExtractPolicy.assemble(
            sources = listOf(source(1, "叫我一下")),
            candidates = listOf(
                InboxExtractCandidate(InboxExtractKind.MENTION, 0, null),
                InboxExtractCandidate(InboxExtractKind.MENTION, 99, null),
                InboxExtractCandidate(InboxExtractKind.MENTION, 1, null),
                InboxExtractCandidate(InboxExtractKind.MENTION, 1, null),
            ),
        )

        assertEquals(listOf("叫我一下"), items.map { it.text })
    }

    @Test
    fun `assemble truncates very long message text for the checklist`() {
        val items = AgentInboxExtractPolicy.assemble(
            sources = listOf(source(1, "长".repeat(AgentInboxExtractPolicy.MAX_ITEM_TEXT_CHARS + 20))),
            candidates = listOf(InboxExtractCandidate(InboxExtractKind.QUESTION, 1, null)),
        )

        assertTrue(items.single().text.length <= AgentInboxExtractPolicy.MAX_ITEM_TEXT_CHARS)
    }

    @Test
    fun `source line carries the line number and timezone aware stamp`() {
        val line = AgentInboxExtractPolicy.sourceLine(
            index = 3,
            chatTitle = "产品群",
            sender = "Alice",
            text = "明天下午3点对一下",
            sentAtMillis = sentAt,
            zoneId = ZoneId.of("Asia/Shanghai"),
        )

        assertEquals("[3] 产品群/Alice (2026-12-08 10:00): 明天下午3点对一下", line)
    }

    @Test
    fun `source line flattens message newlines so one message stays one line`() {
        val line = AgentInboxExtractPolicy.sourceLine(
            index = 1,
            chatTitle = "产品群",
            sender = "Alice",
            text = "第一行\n第二行\t带制表符",
            sentAtMillis = sentAt,
            zoneId = ZoneId.of("Asia/Shanghai"),
        )

        assertTrue(!line.contains('\n'))
        assertTrue(line.endsWith("第一行 第二行 带制表符"))
    }

    @Test
    fun `handled key is stable for the same extracted item`() {
        val items = AgentInboxExtractPolicy.assemble(
            sources = listOf(source(1, "帮我确认预算")),
            candidates = listOf(InboxExtractCandidate(InboxExtractKind.QUESTION, 1, null)),
        )

        assertEquals(items.single().key, items.single().key)
        assertTrue(items.single().key.contains("c-1"))
    }
}
