// Fuzz / random-oracle tests for ImageOcrPolicy.isAlreadyIndexed /
// withOcrResult (checklist line 931, 221st block). Test-only, zero
// production changes. The oracle transcribes production by hand:
// parsedMeta/parsedContent (Message.kt), the two OCR fields' JSON decode
// rules (MessageMetaJson.fromJsonString) and Kotlin Char.isWhitespace.
// It never calls parsedMeta/parsedContent/composeContentWithMeta.
package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

class ImageOcrPolicyIndexFuzzTest {

    // ---------- oracle: Kotlin blank set (28 UTF-16 units, block 121 probe) ----------

    private val blankUnits221 = setOf(
        0x09, 0x0A, 0x0B, 0x0C, 0x0D, 0x1C, 0x1D, 0x1E, 0x1F, 0x20,
        0xA0, 0x1680,
        0x2000, 0x2001, 0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007,
        0x2008, 0x2009, 0x200A,
        0x2028, 0x2029, 0x202F, 0x205F, 0x3000
    )

    private fun isBlankOracle221(s: String): Boolean {
        for (c in s) {
            if (c.code !in blankUnits221) return false
        }
        return true
    }

    // ---------- oracle: ChatTextDisplayPolicy.unescapeHtmlEntities ----------

    private val numericDecimal221 = Regex("&#([0-9]{1,7});")
    private val numericHex221 = Regex("&#x([0-9a-fA-F]{1,6});", RegexOption.IGNORE_CASE)

    private fun unescapeOracle221(raw: String): String {
        if (raw.isEmpty() || raw.indexOf('&') < 0) return raw
        var out = raw
        out = numericDecimal221.replace(out) { m ->
            m.groupValues[1].toIntOrNull()?.takeIf { it in 1..0x10FFFF }?.let { code ->
                String(intArrayOf(code), 0, 1)
            } ?: m.value
        }
        out = numericHex221.replace(out) { m ->
            m.groupValues[1].toIntOrNull(16)?.takeIf { it in 1..0x10FFFF }?.let { code ->
                String(intArrayOf(code), 0, 1)
            } ?: m.value
        }
        return out
            .replace("&nbsp;", " ")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
    }

    // ---------- oracle: Message.parsedContent / parsedMeta (two OCR fields) ----------

    private fun stripMetaLiteralsOracle221(s: String): String {
        if (!s.contains("</meta>") && !s.contains("<meta>")) return s
        return s.replace("</meta>", "").replace("<meta>", "")
    }

    private fun parsedContentOracle221(content: String): String {
        val idx = content.lastIndexOf("<meta>")
        val body = if (idx < 0) content else content.substring(0, idx)
        return unescapeOracle221(body)
    }

    private fun decodeMetaOracle221(jsonText: String): MessageMeta {
        val element = Json.parseToJsonElement(jsonText).jsonObject
        val analyses = (element["aiImageAnalyses"] as? JsonObject)
            ?.mapValues { (_, v) ->
                if (v is JsonPrimitive) v.contentOrNull.orEmpty() else ""
            }
            ?.filterValues { !isBlankOracle221(it) }
            .orEmpty()
        val preferred = (element["preferredImageAnalysisMode"] as? JsonPrimitive)?.contentOrNull
        return MessageMeta(
            aiImageAnalyses = analyses,
            preferredImageAnalysisMode = preferred
        )
    }

    private fun parsedMetaOracle221(content: String, baseMeta: MessageMeta): MessageMeta {
        val idx = content.lastIndexOf("<meta>")
        if (idx < 0) return baseMeta
        val json = content.substring(idx + "<meta>".length).substringBefore("</meta>")
        return runCatching { decodeMetaOracle221(json) }.getOrDefault(baseMeta)
    }

    private fun expectedMeta221(baseMeta: MessageMeta, ocrText: String): MessageMeta =
        baseMeta.copy(
            aiImageAnalyses = baseMeta.aiImageAnalyses + (ImageOcrPolicy.OCR_MODE to ocrText),
            preferredImageAnalysisMode = ImageOcrPolicy.OCR_MODE
        )

    private fun expectedParsedMeta221(expectedMeta: MessageMeta): MessageMeta =
        MessageMeta(
            aiImageAnalyses = expectedMeta.aiImageAnalyses.filterValues { !isBlankOracle221(it) },
            preferredImageAnalysisMode = expectedMeta.preferredImageAnalysisMode
        )

    // ---------- generators (BMP only, so unit-wise blank checks are exact) ----------

    private val wsChars221 = charArrayOf(
        '\u0009', '\u000A', '\u000B', '\u000C', '\u000D', '\u001C', '\u001D',
        '\u001E', '\u001F', ' ', '\u00A0', '\u1680', '\u2000', '\u2001', '\u2002',
        '\u2003', '\u2004', '\u2005', '\u2006', '\u2007', '\u2008', '\u2009',
        '\u200A', '\u2028', '\u2029', '\u202F', '\u205F', '\u3000'
    )

    private fun randomText221(r: Random, maxLen: Int = 24): String {
        val len = when (r.nextInt(8)) {
            0 -> 0; 1 -> 1; 2 -> 2; 3 -> 3; 4 -> 8; 5 -> 16; 6 -> 32
            else -> r.nextInt(0, maxLen + 1)
        }
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 .,;:!?-_()[]/\"'\\"
        val sb = StringBuilder()
        repeat(len) {
            when (r.nextInt(10)) {
                0 -> sb.append(wsChars221[r.nextInt(wsChars221.size)])
                1 -> sb.append(r.choice221(arrayOf('\u0085', '\u200B', '\uFEFF')))
                2 -> sb.append(r.choice221(arrayOf('你', '好', '图', '片', '识', '别')))
                else -> sb.append(alphabet[r.nextInt(alphabet.length)])
            }
        }
        return sb.toString()
    }

    private fun <T> Random.choice221(values: Array<T>): T = values[nextInt(values.size)]

    private fun randomBaseMeta221(r: Random): MessageMeta {
        val analyses = mutableMapOf<String, String>()
        repeat(r.nextInt(3)) {
            val key = r.choice221(arrayOf("ocr", "describe", "safety", "mode1", "", "OCR"))
            analyses[key] = randomText221(r, 12)
        }
        return MessageMeta(
            aiImageAnalyses = analyses,
            preferredImageAnalysisMode = r.choice221(
                arrayOf<String?>(null, "ocr", "describe", "safety", "weird", "")
            )
        )
    }

    private fun randomMessage221(r: Random): Message = Message(
        id = "m1",
        chatId = "c1",
        senderId = "u1",
        content = randomText221(r, 24),
        timestamp = 1_700_000_000_000L,
        meta = randomBaseMeta221(r)
    )

    private fun randomMetaSegmentMessage221(r: Random): Message {
        val text = randomText221(r, 16)
        val innerAnalyses = mutableMapOf<String, String>()
        repeat(r.nextInt(3)) {
            innerAnalyses[r.choice221(arrayOf("ocr", "describe", "safety"))] = randomText221(r, 12)
        }
        val innerPref = r.choice221(arrayOf<String?>(null, "ocr", "describe", "safety"))
        val json = buildJsonObject {
            putJsonObject("aiImageAnalyses") {
                for ((k, v) in innerAnalyses) put(k, v)
            }
            if (innerPref != null) put("preferredImageAnalysisMode", innerPref)
        }
        val content = text + "<meta>" + Json.encodeToString(JsonObject.serializer(), json) + "</meta>"
        return Message(
            id = "m2",
            chatId = "c1",
            senderId = "u1",
            content = content,
            timestamp = 1_700_000_000_000L,
            meta = randomBaseMeta221(r)
        )
    }

    private fun checkWithOcr221(msg: Message, ocrText: String) {
        val base = parsedMetaOracle221(msg.content, msg.meta)
        val expectedMeta = expectedMeta221(base, ocrText)
        val expectedParsed = expectedParsedMeta221(expectedMeta)
        val expectedBody = unescapeOracle221(
            stripMetaLiteralsOracle221(parsedContentOracle221(msg.content))
        )
        val result = ImageOcrPolicy.withOcrResult(msg, ocrText)
        assertEquals(expectedMeta, result.meta, "meta mismatch")
        assertEquals(expectedParsed, result.parsedMeta(), "parsedMeta mismatch")
        assertEquals(expectedBody, result.parsedContent(), "parsedContent mismatch")
        assertEquals(
            expectedParsed.aiImageAnalyses.containsKey(ImageOcrPolicy.OCR_MODE),
            ImageOcrPolicy.isAlreadyIndexed(result),
            "isAlreadyIndexed mismatch"
        )
        assertEquals(msg.id, result.id)
        assertEquals(msg.chatId, result.chatId)
        assertEquals(msg.senderId, result.senderId)
        assertEquals(msg.type, result.type)
        assertEquals(msg.timestamp, result.timestamp)
        assertEquals(msg.status, result.status)
    }

    @Test
    fun ocrRandom() {
        val r = Random(221)
        repeat(300) {
            val msg = randomMessage221(r)
            val ocrText = randomText221(r, 24)
            assertEquals(
                ImageOcrPolicy.OCR_MODE in parsedMetaOracle221(msg.content, msg.meta).aiImageAnalyses,
                ImageOcrPolicy.isAlreadyIndexed(msg)
            )
            checkWithOcr221(msg, ocrText)
        }
    }

    @Test
    fun ocrMetaSegmentRandom() {
        val r = Random(7)
        repeat(300) {
            val msg = randomMetaSegmentMessage221(r)
            val ocrText = randomText221(r, 24)
            assertEquals(
                ImageOcrPolicy.OCR_MODE in parsedMetaOracle221(msg.content, msg.meta).aiImageAnalyses,
                ImageOcrPolicy.isAlreadyIndexed(msg)
            )
            checkWithOcr221(msg, ocrText)
        }
    }

    @Test
    fun ocrEdgeRandom() {
        val r = Random(42)
        val pool = arrayOf(
            "", " ", "   ", "\u00A0", "\u2007\u202F", "done", "识别完成",
            "a\u0085b", "\u200b", "\uFEFF", "x".repeat(100), "ocr", "OCR",
            "line1\nline2", "a\"b\\c", "  padded  "
        )
        repeat(200) {
            val msg = randomMessage221(r)
            checkWithOcr221(msg, r.choice221(pool))
        }
    }

    @Test
    fun ocrPinned() {
        assertEquals("ocr", ImageOcrPolicy.OCR_MODE)
        assertEquals(6_000, ImageOcrPolicy.OCR_RESULT_MAX_CHARS)

        fun msg(content: String, meta: MessageMeta = MessageMeta()) = Message(
            id = "m", chatId = "c", senderId = "u", content = content,
            timestamp = 1_700_000_000_000L, meta = meta
        )

        // Blank OCR text is stored in meta but dropped on decode, so the
        // written message no longer counts as indexed.
        val blankWritten = ImageOcrPolicy.withOcrResult(msg("photo"), "")
        assertEquals("", blankWritten.meta.aiImageAnalyses["ocr"])
        assertEquals("ocr", blankWritten.meta.preferredImageAnalysisMode)
        assertFalse(ImageOcrPolicy.isAlreadyIndexed(blankWritten))
        val nbspWritten = ImageOcrPolicy.withOcrResult(msg("photo"), "\u00A0\u2007")
        assertFalse(ImageOcrPolicy.isAlreadyIndexed(nbspWritten))
        // NEL / ZWSP / BOM are not Kotlin whitespace: the value survives.
        val nelWritten = ImageOcrPolicy.withOcrResult(msg("photo"), "a\u0085b")
        assertTrue(ImageOcrPolicy.isAlreadyIndexed(nelWritten))
        assertEquals("a\u0085b", nelWritten.parsedMeta().aiImageAnalyses["ocr"])
        val zwspWritten = ImageOcrPolicy.withOcrResult(msg("photo"), "\u200b")
        assertTrue(ImageOcrPolicy.isAlreadyIndexed(zwspWritten))

        // Overwrite keeps the other modes and flips the preferred mode.
        val base = MessageMeta(
            aiImageAnalyses = mapOf("ocr" to "old", "describe" to "d"),
            preferredImageAnalysisMode = "describe"
        )
        val overwritten = ImageOcrPolicy.withOcrResult(msg("photo", base), "new")
        assertEquals("new", overwritten.meta.aiImageAnalyses["ocr"])
        assertEquals("d", overwritten.meta.aiImageAnalyses["describe"])
        assertEquals("ocr", overwritten.meta.preferredImageAnalysisMode)
        assertEquals("new", overwritten.parsedMeta().aiImageAnalyses["ocr"])

        // Entities in the body are unescaped once by parsedContent.
        assertEquals("a & b", ImageOcrPolicy.withOcrResult(msg("a &amp; b"), "x").parsedContent())
        assertEquals("A", ImageOcrPolicy.withOcrResult(msg("&#65;"), "x").parsedContent())
        assertEquals("<", ImageOcrPolicy.withOcrResult(msg("&#38;lt;"), "x").parsedContent())
        // A literal <meta> in the body is stripped, not treated as a meta tag.
        assertEquals("x", ImageOcrPolicy.withOcrResult(msg("x<meta>y"), "x").parsedContent())

        // isAlreadyIndexed reads the decoded meta, not the raw meta field.
        assertTrue(ImageOcrPolicy.isAlreadyIndexed(msg("photo", MessageMeta(aiImageAnalyses = mapOf("ocr" to "done")))))
        assertFalse(ImageOcrPolicy.isAlreadyIndexed(msg("photo", MessageMeta(aiImageAnalyses = mapOf("describe" to "d")))))
        assertFalse(ImageOcrPolicy.isAlreadyIndexed(msg("photo")))
        val segmented = msg(
            "photo<meta>{\"aiImageAnalyses\":{\"ocr\":\"done\"},\"preferredImageAnalysisMode\":\"ocr\"}</meta>"
        )
        assertTrue(ImageOcrPolicy.isAlreadyIndexed(segmented))
        val segmentedBlank = msg(
            "photo<meta>{\"aiImageAnalyses\":{\"ocr\":\"   \"},\"preferredImageAnalysisMode\":\"ocr\"}</meta>"
        )
        assertFalse(ImageOcrPolicy.isAlreadyIndexed(segmentedBlank))
    }
}
