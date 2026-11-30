package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageMeta
import com.maodouchat.core.model.TranslationLanguagePolicy

// 展示用译文：优先用户选的语言，回退中文，再回退最后一个非空译文。自 app 侧 ChatDetailLocalizedLabels.kt 逐字平移。
fun MessageMeta.displayedTranslation(): String? {
    // 首选语言与中文回退都走**别名感知**查找：自动翻译记的是 ISO 码（"en"/"zh"），
    // 手动翻译记的是展示名（"English"/"中文"），两套键互不认识。
    // 不兜底的后果：
    // - 首选语言记的是 "en"、译文存在 "English" 下 → 按首选键必然落空，
    //   回退链把**另一种语言**的译文顶上来（用户要英文却看到中文）；
    // - 中文回退只认 "中文"，自动翻译写下的 "zh" 译文找不到 → 回退链退化成
    //   「随便挑一条译文」，显示哪种语言取决于 map 的迭代顺序。
    val preferred = TranslationLanguagePolicy.find(translations, preferredTranslationLanguage)
    return preferred?.takeIf { it.isNotBlank() }
        ?: TranslationLanguagePolicy.find(translations, "中文")?.takeIf { it.isNotBlank() }
        ?: translations.values.lastOrNull { it.isNotBlank() }
}
