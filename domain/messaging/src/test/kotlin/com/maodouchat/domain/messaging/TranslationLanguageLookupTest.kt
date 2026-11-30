package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.MessageMetaJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * W21A 缺陷②（展示侧）：首选语言用 ISO 码记录时，译文按首选键查不到，
 * 回退链把**另一种语言**的译文顶上来——用户要英文却看到中文。
 *
 * 根因：翻译有两个写入方，各记各的语言键（自动翻译记 ISO 码，手动翻译记展示名）。
 * 修法在 core/model 的 `TranslationLanguagePolicy`：不改存储格式，只让查找在别名之间兜底。
 */
class TranslationLanguageLookupTest {

    @Test
    fun `preferred iso code finds the translation stored under the display name`() {
        val meta = MessageMeta(
            translations = mapOf("English" to "Hello", "中文" to "你好"),
            preferredTranslationLanguage = "en",
        )

        assertEquals("Hello", meta.displayedTranslation())
    }

    @Test
    fun `preferred display name finds the translation stored under the iso code`() {
        val meta = MessageMeta(
            translations = mapOf("en" to "Hello", "中文" to "你好"),
            preferredTranslationLanguage = "English",
        )

        assertEquals("Hello", meta.displayedTranslation())
    }

    @Test
    fun `preferred chinese iso code still resolves to the chinese entry`() {
        val meta = MessageMeta(
            translations = mapOf("English" to "Hello", "中文" to "你好"),
            preferredTranslationLanguage = "zh",
        )

        assertEquals("你好", meta.displayedTranslation())
    }

    @Test
    fun `duplicate spellings of one language keep the exact key deterministic`() {
        // 自动翻译写 "en"，手动翻译写 "English"：同一条消息里两种键都在。
        // 精确键优先：结果确定、可复现，不随 map 迭代顺序漂移。
        val meta = MessageMeta(
            translations = mapOf("en" to "Hello", "English" to "Hi"),
            preferredTranslationLanguage = "en",
        )

        assertEquals("Hello", meta.displayedTranslation())

        val preferredByDisplay = meta.copy(preferredTranslationLanguage = "English")
        assertEquals("Hi", preferredByDisplay.displayedTranslation())
    }

    @Test
    fun `chinese fallback finds the translation stored under the iso code`() {
        // 自动翻译在中文界面下写的是 "zh"：中文回退只认 "中文" 就会落空，
        // 回退链退化成「随便挑一条译文」——显示哪种语言取决于 map 的迭代顺序。
        val isoFirst = MessageMeta(
            translations = mapOf("zh" to "你好", "en" to "Hello"),
        )
        assertEquals("你好", isoFirst.displayedTranslation(), "中文译文必须优先于英文译文")

        val displayFirst = MessageMeta(
            translations = mapOf("en" to "Hello", "zh" to "你好"),
        )
        assertEquals("你好", displayFirst.displayedTranslation(), "顺序反过来也要选中文")
    }

    @Test
    fun `decoded meta resolves the iso code of the preferred language`() {
        val json = """
            {"translations":{"English":"Hello","中文":"你好"},"preferredTranslationLanguage":"en"}
        """.trimIndent()

        val meta = MessageMetaJson.fromJsonString(json)

        assertEquals("Hello", meta.displayedTranslation())
    }

    @Test
    fun `decoded translations stay alias aware without changing the stored keys`() {
        val json = """{"translations":{"English":"Hello"}}"""

        val meta = MessageMetaJson.fromJsonString(json)

        // 存储格式不变：键与条目原样。
        assertEquals(mapOf("English" to "Hello"), meta.translations)
        // 查找别名感知：ISO 码也能命中（自动翻译查缓存用得到）。
        assertEquals("Hello", meta.translations["en"])
    }

    @Test
    fun `missing preferred language still falls back to chinese then to any translation`() {
        val chinese = MessageMeta(
            translations = mapOf("English" to "Hello", "中文" to "你好"),
            preferredTranslationLanguage = "Français",
        )
        assertEquals("你好", chinese.displayedTranslation())

        val other = MessageMeta(translations = mapOf("English" to "Hello"))
        assertEquals("Hello", other.displayedTranslation())

        val none = MessageMeta(translations = mapOf("English" to "  "))
        assertNull(none.displayedTranslation())
    }
}
