package com.maodouchat.core.model

/**
 * 翻译语言键的别名表。
 *
 * 同一门语言在历史上有**两套键**：
 *
 | 写入方 | 键形态 | 例 |
 * |---|---|---|
 * | 自动翻译（按 App 语言模式推导目标语言） | ISO 639-1 码 | `"en"` / `"zh"` |
 * | 手动翻译（按语言选择器） | 展示名（= 语言选择器的 `wireValue`） | `"English"` / `"中文"` |
 *
 * 两套键互不认识，后果是**同一条消息被翻译两次**：
 * 自动翻译写下 `"en"` 之后，手动选择「English」时按展示名去查缓存必然落空，
 * 于是又走一次 provider 调用（额度与时间双倍），同一条消息里也会留下两份同语种译文。
 *
 * 这里**不改存储格式**（键与条目原样保留），只把「查得到哪一条」变成别名感知：
 * ISO 码与展示名互相兜底。
 */
object TranslationLanguagePolicy {

    /** ISO 639-1 码 → 展示名（与语言选择器的 `wireValue` 一致）。 */
    private val CANONICAL_BY_ISO: Map<String, String> = mapOf(
        "en" to "English",
        "zh" to "中文",
        "ja" to "Japanese",
        "ko" to "Korean",
        "es" to "Spanish",
        "fr" to "French",
        "de" to "German",
        "pt" to "Portuguese",
        "ru" to "Russian",
        "ar" to "Arabic",
        "th" to "Thai",
        "vi" to "Vietnamese",
        "id" to "Indonesian",
        "hi" to "Hindi",
        "it" to "Italian",
        "tr" to "Turkish",
        "nl" to "Dutch",
        "pl" to "Polish",
        "sv" to "Swedish",
        "ms" to "Malay",
        "fi" to "Finnish",
        "el" to "Greek",
        "cs" to "Czech",
        "ro" to "Romanian",
    )

    /** 大小写不敏感查表：展示名自身 + ISO 码都指向同一个规范键。 */
    private val CANONICAL_BY_LOWER: Map<String, String> = buildMap {
        CANONICAL_BY_ISO.forEach { (iso, canonical) -> put(iso, canonical) }
        CANONICAL_BY_ISO.values.forEach { canonical -> put(canonical.lowercase(), canonical) }
    }

    /**
     * 归一到规范键（展示名）；未知语言按原样（去空白）返回，不丢自定义语言。
     */
    fun canonicalKey(language: String?): String? {
        val raw = language?.trim().orEmpty()
        if (raw.isEmpty()) return null
        return CANONICAL_BY_LOWER[raw.lowercase()] ?: raw
    }

    /**
     * 别名感知的查找：精确命中 → 去空白命中 → 规范键命中 → 该语言的其它别名形态命中。
     *
     * 翻译表里同一种语言可能同时存在 ISO 码（`"en"`）与展示名（`"English"`）两种键，
     * 精确查找会漏掉另一种形态，于是「缓存命中不了 / 首选语言查不到译文」都从这里冒出来。
     *
     * 精确命中优先：键自身存在时永远返回它自己的译文，不受别名影响（结果确定、可复现）。
     */
    fun find(translations: Map<String, String>, language: String?): String? {
        val raw = language ?: return null
        // 精确命中必须排在「空串早退」之前：翻译表的键不做非空校验，
        // 历史数据里存在空串键——早退会把「表里明明有这条」查成 null，
        // 别名感知视图的 Map 等价语义随即与原始表不一致（两个内容相同的表判不等）。
        translations[raw]?.let { return it }
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed != raw) translations[trimmed]?.let { return it }
        val canonical = canonicalKey(trimmed) ?: return null
        translations[canonical]?.let { return it }
        // 反向兜底：查的是展示名，表里存的是 ISO 码（或反之）。
        CANONICAL_BY_ISO.forEach { (alias, aliasCanonical) ->
            if (aliasCanonical == canonical) translations[alias]?.let { return it }
        }
        return null
    }
}

/**
 * 翻译表的**别名感知视图**：键集合与条目内容保持原样（存储格式不变），
 * 但查找会在 ISO 码与展示名之间互相兜底。
 *
 * 为什么需要它：翻译有两个写入方——自动翻译记 ISO 码（`"en"`），手动翻译记展示名
 * （`"English"`）。两套键互不认识，于是手动翻译查缓存 `translations["English"]`
 * 查不到自动翻译写下的 `"en"` → **同一条消息被翻译两次**（多一次 provider 调用）。
 *
 * 这里不改键、不改存储格式，只改「查得到哪一条」的语义。
 *
 * 注意：`get`/`containsKey` 会为**别名键**返回命中，而别名键并不在 [keys] 里——
 * 这是有意为之的语义扩展（查得到哪一条）；内容语义（[equals]/[hashCode]/[entries]）
 * 仍严格按原始表计算，因此与普通 Map 可互换。
 */
class TranslationLookupMap(
    private val delegate: Map<String, String>,
) : Map<String, String> {

    override val entries: Set<Map.Entry<String, String>> get() = delegate.entries
    override val keys: Set<String> get() = delegate.keys
    override val size: Int get() = delegate.size
    override val values: Collection<String> get() = delegate.values

    override fun isEmpty(): Boolean = delegate.isEmpty()

    override fun containsKey(key: String): Boolean =
        delegate.containsKey(key) || TranslationLanguagePolicy.find(delegate, key) != null

    override fun containsValue(value: String): Boolean = delegate.containsValue(value)

    override fun get(key: String): String? = TranslationLanguagePolicy.find(delegate, key)

    // Map 的内容语义（键值对相同即相等）——视图不改变内容，只改变查找。
    override fun equals(other: Any?): Boolean = delegate == other

    override fun hashCode(): Int = delegate.hashCode()

    override fun toString(): String = delegate.toString()
}
