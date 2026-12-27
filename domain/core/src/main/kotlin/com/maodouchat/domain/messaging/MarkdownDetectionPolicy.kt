package com.maodouchat.domain.messaging

// Markdown 判定：一段文本是否含 Markdown 语法。
// 由 :core:model 的 ChatMarkdown 迁入；toPlainText 已随 ChatMarkdown 迁入 :domain:messaging。
object MarkdownDetectionPolicy {
    // 原先这三个 matcher 声明在 ui/component/MarkdownParser.kt（internal），
    // 只有 looksLikeMarkdown 在用；跟着搬过来，避免 messaging -> ui 的反向引用。
    private val MD_LINK_REGEX = Regex("""\[[^\]]+\]\([^\)]+\)""")
    private val MD_IMAGE_REGEX = Regex("""!\[[^\]]*\]\([^\)]+\)""")
    private val MD_ORDERED_LIST_ML_REGEX = Regex("""^\d+\.\s""", RegexOption.MULTILINE)
    private val MARKER_TOKENS = arrayOf(
        "~cite:", "~~cite:", "~abbr:", "~note:", "~tip:", "~warn:", "~lock:", "~pin:",
        "~draft:", "~at:", "~inv:", "~nudge:", "~code:", "~qr:", "~card:", "~blur:",
        "~dl:", "~loc:", "~file:", "~sec:", "~wm:", "~vc:", "~vd:", "~wp:",
        "~fs:", "~ur:", "~rg:", "~sd:", "~pv:", "~ph:", "~tk:", "~qd:",
        "~oa:", "~cl:", "~hz:", "~an:", "~nv:", "~sh:", "~cp:", "~ex:",
        "~lw:", "~fw:", "~ce:", "~vf:", "~ss:", "~pq:", "~cr:", "~mk:",
        "~ft:", "~sr:", "~ll:", "~pm:", "~uf:", "~rx:", "~st:", "~mf:",
        "~tp:", "~rr:", "~ps:", "~ls:", "~rc:", "~img:", "~vid:", "~sum:",
        "~rw:", "~sg:", "~tx:", "~az:", "~ga:", "~df:", "~sm:", "~gf:",
        "~tr:",
    )

    fun looksLikeMarkdown(text: String): Boolean {
        if (text.isBlank()) return false
        val lines = text.lines()
        if (lines.any { it.startsWith("#") || it.startsWith("> ") || it.startsWith("- ") || it.startsWith("* ") || it.startsWith("```") }) return true
        if (text.contains("**") || text.contains("__") || text.contains("`") || text.contains("~~") || text.contains("||")) return true
        if (MD_LINK_REGEX.containsMatchIn(text)) return true
        if (MD_ORDERED_LIST_ML_REGEX.containsMatchIn(text)) return true
        // GFM-ish table rows: a|b with a separator line of dashes
        if (lines.any { line -> line.contains("|") && line.count { it == '|' } >= 2 }) return true
        // Task list / footnotes / images
        if (lines.any {
                val t = it.trimStart()
                t.startsWith("- [ ]") || t.startsWith("- [x]") || t.startsWith("- [X]")
            }) return true
        if (MD_IMAGE_REGEX.containsMatchIn(text)) return true
        if (text.contains("==") && text.indexOf("==") != text.lastIndexOf("==")) return true
        if (text.contains("++") && text.indexOf("++") != text.lastIndexOf("++")) return true
        if (text.contains("~~sub:") || text.contains("^sup:")) return true
        if (text.contains("[[") && text.contains("]]")) return true
        if (text.contains("[^") && text.contains("]")) return true
        if (text.contains("www.") || text.contains("mailto:")) return true
        if (text.contains("%%") && text.indexOf("%%") != text.lastIndexOf("%%")) return true
        if (MARKER_TOKENS.any { text.contains(it) }) return true
        if (lines.any { val t = it.trim(); t == "---" || t == "***" || t == "___" }) return true
        // Definition-style lines: Term: definition
        if (lines.any { line ->
            val t = line.trim()
            ':' in t && !t.startsWith("http") && t.indexOf(':') in 1..40 && t.substringAfter(':').isNotBlank()
        } && lines.size >= 2) return true
        return false
    }

}
