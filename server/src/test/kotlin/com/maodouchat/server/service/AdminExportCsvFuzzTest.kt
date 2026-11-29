package com.maodouchat.server.service

import kotlin.test.Test
import kotlin.test.assertEquals

// 管理后台 CSV 行/表组装：只断言组装层（逗号连接、表头+行、行数），
// 单元格本身的转义与公式防护由 CsvCellFuzzTest 锁定。
class AdminExportCsvFuzzTest {

    private val service = AdminExportService()

    @Test
    fun `encodeRowJoinsCellsWithCommas`() {
        assertEquals("\"\",\"a\",\"1\",\"true\"", service.encodeRow(listOf(null, "a", 1, true)))
        assertEquals("", service.encodeRow(emptyList()))
        assertEquals("\"x\"", service.encodeRow(listOf("x")))
        // 单元格里的逗号留在引号内，不拆行。
        assertEquals("\"a,b\",\"c\"", service.encodeRow(listOf("a,b", "c")))
    }

    @Test
    fun `encodeRowFormulaGuardAndQuoteDoubling`() {
        assertEquals("\"'=CMD()\"", service.encodeRow(listOf("=CMD()")))
        assertEquals("\"' =CMD()\"", service.encodeRow(listOf(" =CMD()")))
        assertEquals("\"a\"\"b\"", service.encodeRow(listOf("a\"b")))
        assertEquals("\"a\nb\"", service.encodeRow(listOf("a\nb")))
        assertEquals("\"'+1\"", service.encodeRow(listOf("+1")))
    }

    @Test
    fun `csvAssemblesHeaderRowsAndRowCount`() {
        assertEquals(
            CsvExport("a,b\n\"1\",\"2\"\n\"3\",\"4\"\n", 2),
            service.csv("a,b", listOf(listOf(1, 2), listOf(3, 4))),
        )
        assertEquals(CsvExport("h\n", 0), service.csv("h", emptyList()))
        assertEquals(CsvExport("h\n\"x\"\n", 1), service.csv("h", listOf(listOf("x"))))
    }

    @Test
    fun `csvPreservesSpecialCellsVerbatim`() {
        val export = service.csv(
            "id,note",
            listOf(
                listOf(1, "a,b"),
                listOf(2, "say \"hi\""),
                listOf(3, "=HYPERLINK(\"http://x\")"),
            ),
        )
        assertEquals(
            "id,note\n\"1\",\"a,b\"\n\"2\",\"say \"\"hi\"\"\"\n\"3\",\"'=HYPERLINK(\"\"http://x\"\")\"\n",
            export.body,
        )
        assertEquals(3, export.rowCount)
    }
}
