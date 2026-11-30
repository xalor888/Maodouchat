package com.maodouchat.core.model

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * W21A 缺陷②：翻译语言键没有统一。
 *
 * 自动翻译按 App 语言模式推导目标语言，记的是 ISO 码（`"en"` / `"zh"`）；
 * 手动翻译按语言选择器，记的是展示名（`"English"` / `"中文"`）。两套键互不认识：
 *
 * - 手动翻译按展示名查缓存，查不到自动翻译写下的 ISO 码那条 → 同一条消息被翻译两次；
 * - 首选语言记的是 `"en"` 时按首选键取译文必然落空 → 回退链把**另一种语言**顶上来。
 *
 * 修法是**不改存储格式**、只改查找语义：键与条目原样保留，查找在别名之间兜底。
 */
class TranslationLanguagePolicyTest {

    @Test
    fun `iso codes canonicalize to the display names used by the language picker`() {
        assertEquals("English", TranslationLanguagePolicy.canonicalKey("en"))
        assertEquals("中文", TranslationLanguagePolicy.canonicalKey("zh"))
        assertEquals("Japanese", TranslationLanguagePolicy.canonicalKey("ja"))
        assertEquals("English", TranslationLanguagePolicy.canonicalKey(" english "))
        assertEquals("English", TranslationLanguagePolicy.canonicalKey("ENGLISH"))
    }

    @Test
    fun `unknown languages are kept as they are`() {
        assertEquals("Français", TranslationLanguagePolicy.canonicalKey("Français"))
        assertNull(TranslationLanguagePolicy.canonicalKey("  "))
        assertNull(TranslationLanguagePolicy.canonicalKey(null))
    }

    @Test
    fun `find falls back across the iso and display spellings`() {
        val byDisplay = mapOf("English" to "Hello")
        assertEquals("Hello", TranslationLanguagePolicy.find(byDisplay, "en"))
        assertEquals("Hello", TranslationLanguagePolicy.find(byDisplay, "English"))

        val byIso = mapOf("en" to "Hello")
        assertEquals("Hello", TranslationLanguagePolicy.find(byIso, "English"))
        assertEquals("Hello", TranslationLanguagePolicy.find(byIso, "en"))

        val chineseByIso = mapOf("zh" to "你好")
        assertEquals("你好", TranslationLanguagePolicy.find(chineseByIso, "中文"))
    }

    @Test
    fun `find does not confuse different languages`() {
        val translations = mapOf("中文" to "你好")
        assertNull(TranslationLanguagePolicy.find(translations, "en"))
        assertEquals("你好", TranslationLanguagePolicy.find(translations, "zh"))
    }

    @Test
    fun `exact key wins over the alias`() {
        val translations = mapOf("en" to "Hello", "English" to "Hi")
        assertEquals("Hello", TranslationLanguagePolicy.find(translations, "en"))
        assertEquals("Hi", TranslationLanguagePolicy.find(translations, "English"))
    }

    @Test
    fun `blank translation is still an exact hit`() {
        // 精确命中优先于「非空」判断：空白译文要交给调用方决定是否回退，
        // 不能在策略层被悄悄换成另一种语言的译文。
        val translations = mapOf("en" to "  ", "中文" to "你好")
        assertEquals("  ", TranslationLanguagePolicy.find(translations, "en"))
    }

    @Test
    fun `find returns null for a blank language`() {
        assertNull(TranslationLanguagePolicy.find(mapOf("" to "x"), "  "))
        assertNull(TranslationLanguagePolicy.find(mapOf("en" to "Hello"), null))
    }

    @Test
    fun `find keeps the empty string key reachable`() {
        // 翻译表的键不做非空校验：空串键是合法条目，查得到就不能返回 null，
        // 否则「两张内容相同的表」会被判成不等（Map 等价语义被破坏）。
        assertEquals("x", TranslationLanguagePolicy.find(mapOf("" to "x"), ""))
    }

    @Test
    fun `lookup view keeps the stored keys and entries untouched`() {
        val stored = mapOf("en" to "Hello")
        val view = TranslationLookupMap(stored)

        assertEquals(setOf("en"), view.keys, "键集合不变：存储格式不动")
        assertEquals(1, view.size)
        assertEquals("Hello", view["en"])
        assertEquals("Hello", view["English"], "别名感知：展示名也要能查到 ISO 码那条")
        assertTrue(view.containsKey("English"))
        assertFalse(view.containsKey("中文"))
    }

    @Test
    fun `lookup view compares by content so it stays interchangeable with a plain map`() {
        val stored = mapOf("en" to "Hello")
        val view = TranslationLookupMap(stored)

        assertEquals(stored, view)
        assertEquals(view, stored)
        assertEquals(stored.hashCode(), view.hashCode())
    }

    @Test
    fun `lookup view of an empty map is empty and equal to the empty map`() {
        val view = TranslationLookupMap(emptyMap())

        assertTrue(view.isEmpty())
        assertEquals(emptyMap(), view)
        assertNull(view["en"])
    }

    @Test
    fun `decoded translations are alias aware without changing the stored keys`() {
        val meta = MessageMetaJson.fromJsonString("""{"translations":{"English":"Hello"}}""")

        // 存储格式不变：键与条目原样落库。
        assertEquals(mapOf("English" to "Hello"), meta.translations)
        // 查找别名感知：ISO 码也能命中自动翻译写下的那条。
        assertEquals("Hello", meta.translations["en"])
    }
}
