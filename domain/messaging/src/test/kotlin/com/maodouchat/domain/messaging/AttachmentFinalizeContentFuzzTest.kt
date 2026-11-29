package com.maodouchat.domain.messaging

import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageMetaJson
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// 收尾消息正文拼装的 fuzz 测试（清单 931 行 228 块）：
// composeFinalizeContent 此前零 FuzzTest 覆盖（composeContentWithMeta 另有专测，
// 两者语义不同：这里默认 meta 仍保留 meta 段，且不剥离正文里的 <meta> 字面量）。
// oracle：结构断言 + meta JSON 往返，不直接复用生产 encode。
class AttachmentFinalizeContentFuzzTest {

    private companion object {
        private const val TEXT_ALPHABET =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 .,!?<>\"'\\/\n\t:;|_#中文"
        private const val STRING_ALPHABET =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 ._-/<>\"'\\:;|@中文"
    }

    private fun randomText(random: Random, alphabet: String, minLength: Int, maxLength: Int): String {
        val length = random.nextInt(minLength, maxLength + 1)
        return buildString { repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) } }
    }

    private fun randomString(random: Random): String =
        randomText(random, STRING_ALPHABET, 0, 24)

    private fun randomMeta(random: Random): MessageMeta {
        fun maybeString(): String? = if (random.nextBoolean()) randomString(random) else null
        fun maybeLong(min: Long, max: Long): Long? =
            if (random.nextBoolean()) random.nextLong(min, max) else null
        fun nonBlankMap(): Map<String, String> {
            val size = random.nextInt(0, 4)
            return (0 until size).associate {
                "k$it" to randomText(random, STRING_ALPHABET, 1, 12)
            }
        }
        return MessageMeta(
            mentions = List(random.nextInt(0, 4)) { "u${random.nextInt(100)}" },
            replyToId = maybeString(),
            forwardedFrom = maybeString(),
            voiceTranscript = maybeString(),
            voiceDurationMs = maybeLong(0L, 3_600_001L),
            translations = nonBlankMap(),
            preferredTranslationLanguage = maybeString(),
            aiImageAnalyses = nonBlankMap(),
            preferredImageAnalysisMode = maybeString(),
            aiFileAnalyses = nonBlankMap(),
            preferredFileAnalysisMode = maybeString(),
            aiFileLastQuestion = maybeString(),
            aiAssisted = random.nextBoolean(),
            markdown = random.nextBoolean(),
            aiAssistantMode = maybeString(),
            fileName = maybeString(),
            fileMimeType = maybeString(),
            fileSizeBytes = maybeLong(0L, 200_000_000L),
            attachmentId = maybeString(),
            attachmentKeyBase64 = maybeString(),
            attachmentIvBase64 = maybeString(),
            attachmentCipherSha256 = maybeString(),
            attachmentPlainSha256 = maybeString(),
            attachmentCipherSize = maybeLong(0L, 200_000_000L),
            viewOnce = random.nextBoolean(),
            viewOnceOpened = random.nextBoolean(),
            silent = random.nextBoolean(),
            spoilerMedia = random.nextBoolean(),
            spoilerRevealed = random.nextBoolean(),
            inlineKeyboard = emptyList(),
            forceReply = random.nextBoolean(),
        )
    }

    // 解码会丢 map 里的空白值，oracle 先做同样过滤。
    private fun expectedDecoded(meta: MessageMeta): MessageMeta = meta.copy(
        translations = meta.translations.filterValues { it.isNotBlank() },
        aiImageAnalyses = meta.aiImageAnalyses.filterValues { it.isNotBlank() },
        aiFileAnalyses = meta.aiFileAnalyses.filterValues { it.isNotBlank() },
    )

    private fun assertComposed(text: String, meta: MessageMeta, iteration: Int) {
        val result = composeFinalizeContent(text, meta)
        assertTrue(result.startsWith(text), "fuzz 迭代 #$iteration：结果必须以正文开头")
        assertTrue(result.endsWith("</meta>"), "fuzz 迭代 #$iteration：结果必须以 </meta> 结尾")
        val middle = result.substring(text.length, result.length - "</meta>".length)
        assertTrue(middle.startsWith("<meta>"), "fuzz 迭代 #$iteration：正文后必须是 <meta> 段")
        val decoded = MessageMetaJson.fromJsonString(middle.removePrefix("<meta>"))
        assertEquals(expectedDecoded(meta), decoded, "fuzz 迭代 #$iteration：meta JSON 必须往返恒等")
    }

    @Test
    fun `random text and meta round trip`() {
        val random = Random(0x2280C)
        repeat(300) { i ->
            val text = randomText(random, TEXT_ALPHABET, 0, 120)
            assertComposed(text, randomMeta(random), i)
        }
    }

    @Test
    fun `boundary texts and values`() {
        val edgeTexts = listOf(
            "",
            "<meta>",
            "</meta>",
            "<meta></meta>",
            "a<meta>b</meta>c",
            "<",
            ">",
            "   ",
            "\n\t",
            "x".repeat(500),
            "<meta>".repeat(10),
        )
        for ((index, text) in edgeTexts.withIndex()) {
            assertComposed(text, validMeta228(), index)
        }
        // 边界值抖动：空串、极值 Long、空白 map 值。
        val random = Random(0x2280D)
        repeat(200) { i ->
            val text = when (random.nextInt(4)) {
                0 -> ""
                1 -> "<meta>"
                2 -> randomText(random, TEXT_ALPHABET, 0, 8)
                else -> randomText(random, TEXT_ALPHABET, 100, 200)
            }
            val meta = validMeta228().copy(
                fileSizeBytes = listOf(0L, -1L, Long.MAX_VALUE, Long.MIN_VALUE)[random.nextInt(4)],
                voiceDurationMs = listOf(0L, -1L, Long.MAX_VALUE, Long.MIN_VALUE)[random.nextInt(4)],
                translations = mapOf("en" to "", "zh" to "你好"),
                fileName = listOf("", " ", "a".repeat(200))[random.nextInt(3)],
            )
            assertComposed(text, meta, 1000 + i)
        }
    }

    private fun validMeta228(): MessageMeta = MessageMeta(
        fileName = "photo.jpg",
        fileMimeType = "image/jpeg",
        fileSizeBytes = 1_000L,
    )

    @Test
    fun `pinned cases`() {
        // 默认 meta 也追加 meta 段（与 composeContentWithMeta 不同，后者全默认时只返正文）。
        val defaultResult = composeFinalizeContent("hi", MessageMeta())
        assertTrue(defaultResult.startsWith("hi<meta>"), "默认 meta 也必须追加 meta 段")
        assertEquals(
            MessageMeta(),
            MessageMetaJson.fromJsonString(
                defaultResult.removePrefix("hi<meta>").removeSuffix("</meta>")
            ),
            "默认 meta 段解回必须是空 meta"
        )
        // 正文里的 <meta> 字面量原样保留，不剥离。
        val literal = composeFinalizeContent("a<meta>b", validMeta228())
        assertTrue(literal.startsWith("a<meta>b<meta>"), "正文字面 <meta> 必须原样保留")
        assertEquals(
            "a<meta>b",
            Message(content = literal, id = "m1", chatId = "c1", senderId = "u1").parsedContent(),
            "含字面 <meta> 的正文解析后必须完整"
        )
        // 正文含 </meta> 字面量同样原样保留。
        val closeLiteral = composeFinalizeContent("x</meta>y", validMeta228())
        assertTrue(closeLiteral.startsWith("x</meta>y<meta>"), "正文字面 </meta> 必须原样保留")
        assertEquals(
            "x</meta>y",
            Message(content = closeLiteral, id = "m1", chatId = "c1", senderId = "u1").parsedContent(),
            "含字面 </meta> 的正文解析后必须完整"
        )
        // 空正文：结果就是 meta 段本身。
        val empty = composeFinalizeContent("", validMeta228())
        assertTrue(empty.startsWith("<meta>"), "空正文结果必须以 <meta> 开头")
        assertEquals(
            validMeta228(),
            MessageMetaJson.fromJsonString(empty.removePrefix("<meta>").removeSuffix("</meta>")),
            "空正文 meta 段解回必须恒等"
        )
    }

    @Test
    fun `special strings survive json round trip`() {
        val random = Random(0x2280E)
        val tricky = listOf(
            "quote\"back\\slash",
            "line\nbreak\ttab\rcarriage",
            "emoji 😀 中文 《》",
            "a/b?c=d&e#f",
            "{\"json\":\"like\"}",
            "trailing space ",
            " leading space",
        )
        for ((index, s) in tricky.withIndex()) {
            val meta = validMeta228().copy(fileName = s, forwardedFrom = s, voiceTranscript = s)
            assertComposed("t$index", meta, index)
        }
        repeat(150) { i ->
            val s = randomText(random, STRING_ALPHABET + "\"\\\n\t😀", 0, 40)
            val meta = validMeta228().copy(fileName = s, replyToId = s)
            assertComposed("r$i", meta, 100 + i)
        }
    }
}
