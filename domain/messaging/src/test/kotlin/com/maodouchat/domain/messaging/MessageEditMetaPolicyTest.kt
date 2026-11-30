package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageMeta
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * W21A 缺陷④：编辑正文后译文缓存没作废。
 *
 * 译文凭的是**旧正文**。编辑路径此前只清了 AI 改写标记（`aiAssisted` /
 * `aiAssistantMode`），把译文留在原地——用户把「I go home today」改成
 * 「I stay home today」之后，气泡里挂的还是旧正文的英文译文「I go home」。
 *
 * 译文与 AI 标记同源（都由正文派生），失效必须同步。
 */
class MessageEditMetaPolicyTest {

    @Test
    fun `editing drops the translations of the previous body`() {
        val edited = MessageEditMetaPolicy.invalidateContentDerived(
            MessageMeta(
                translations = mapOf("en" to "I go home", "中文" to "我回家"),
                preferredTranslationLanguage = "en",
            ),
        )

        assertTrue(edited.translations.isEmpty(), "旧正文的译文必须作废")
        assertNull(edited.preferredTranslationLanguage, "首选语言指向的也是旧译文，必须一起清")
    }

    @Test
    fun `editing still clears the ai rewrite marks`() {
        val edited = MessageEditMetaPolicy.invalidateContentDerived(
            MessageMeta(aiAssisted = true, aiAssistantMode = "rewrite"),
        )

        assertFalse(edited.aiAssisted)
        assertNull(edited.aiAssistantMode)
    }

    @Test
    fun `editing keeps the attachment derived analyses`() {
        // 改的是正文，附件没变——附件的分析结果依然成立，不能一起清。
        val meta = MessageMeta(
            aiImageAnalyses = mapOf("general" to "a cat"),
            aiFileAnalyses = mapOf("summary" to "doc"),
            aiFileLastQuestion = "what is this?",
            fileName = "a.pdf",
            attachmentId = "att_1",
        )

        val edited = MessageEditMetaPolicy.invalidateContentDerived(meta)

        assertEquals(mapOf("general" to "a cat"), edited.aiImageAnalyses)
        assertEquals(mapOf("summary" to "doc"), edited.aiFileAnalyses)
        assertEquals("what is this?", edited.aiFileLastQuestion)
        assertEquals("a.pdf", edited.fileName)
        assertEquals("att_1", edited.attachmentId)
    }

    @Test
    fun `editing keeps the identity fields`() {
        val meta = MessageMeta(
            mentions = listOf("u1"),
            replyToId = "m-0",
            forwardedFrom = "Alice",
            viewOnce = true,
            silent = true,
        )

        val edited = MessageEditMetaPolicy.invalidateContentDerived(meta)

        assertEquals(listOf("u1"), edited.mentions)
        assertEquals("m-0", edited.replyToId)
        assertEquals("Alice", edited.forwardedFrom)
        assertTrue(edited.viewOnce)
        assertTrue(edited.silent)
    }
}
