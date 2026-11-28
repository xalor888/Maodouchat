package com.maodouchat.domain.conversation

import com.maodouchat.core.model.ChatDetailUiState
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// ---------- oracle ----------

// Kotlin 的 Char.isWhitespace（stdlib 2.4.0 实测，全 BMP 扫过）：控制符
// \t \n \u000B \f \r \u001C..\u001F，加 Unicode 空格类 Zs/Zl/Zp 全集。
// 跟 Java Character.isWhitespace 是反的：\u00A0/\u2007/\u202F 算空白，
// \u0085 不算。trim()/isBlank() 用的都是这一套。
private fun isKotlinWs217(c: Char): Boolean = when (c) {
    '\t', '\n', '\u000B', '\u000C', '\r', '\u001C', '\u001D', '\u001E', '\u001F' -> true
    else -> when (Character.getType(c)) {
        // Java 的 Character.*_SEPARATOR 是 Byte 常量，getType 返回 Int，必须显式提升。
        Character.SPACE_SEPARATOR.toInt(),
        Character.LINE_SEPARATOR.toInt(),
        Character.PARAGRAPH_SEPARATOR.toInt(),
        -> true
        else -> false
    }
}

private fun isBlank217(s: String): Boolean = s.all { isKotlinWs217(it) }

// 手写 trim + take(80) + ifBlank：不用生产同款的 trim()/take()/isBlank() 链，
// 两端按 Kotlin 空白（见上）逐下标找边界；长度按 UTF-16 单位。
private fun safeName217(raw: String): String {
    var start = 0
    var end = raw.length
    while (start < end && isKotlinWs217(raw[start])) start++
    while (end > start && isKotlinWs217(raw[end - 1])) end--
    val trimmed = raw.substring(start, end)
    val taken = if (trimmed.length <= 80) trimmed else trimmed.substring(0, 80)
    return if (taken.all { isKotlinWs217(it) }) "contact" else taken
}

private fun cardOracle217(enabled: Boolean, isSecret: Boolean, target: String, name: String): String {
    if (!enabled) return "W:[CONTACT_CARD_DISABLED];S:-"
    if (isSecret) return "W:[CONTACT_CARD_SECRET_BLOCKED];S:-"
    if (isBlank217(target)) return "W:-;S:-"
    return "W:-;S:👤 ${safeName217(name)}\n[contactUser:$target]"
}

private data class CardCase217(
    val enabled: Boolean,
    val isSecret: Boolean,
    val target: String,
    val name: String,
)

private fun cardProd217(c: CardCase217): String {
    var live = ChatDetailUiState(isSecretChat = c.isSecret)
    val sent = mutableListOf<String>()
    val controller = ChatContactCardController(
        contactCardEnabled = { c.enabled },
        text = { message -> "[${message.name}]" },
        currentState = { live },
        updateState = { transform -> live = transform(live) },
        sendMessage = { sent += it },
    )
    controller.sendContactCard(c.target, c.name)
    val warning = live.groupEncryptionWarning ?: "-"
    val sentContent = if (sent.isEmpty()) "-" else sent.joinToString("¦")
    return "W:$warning;S:$sentContent"
}

private val NAME_FRAGS217 = listOf(
    "Alice", "Bob", "陈", "小明", "a", "Z", "0", " ", "  ", "\t", "\n",
    "\u00A0", "\u2007", "\u202F", "\u0085", "\u200B", "\u001C", "\u1680",
    "\u2000", "\u2003", "\u2028", "\u2029", "\u3000", "\u2006", "\u200A",
    "👤", "😀", "🎉", "é", "x".repeat(79), "n".repeat(80), "n".repeat(81), "y".repeat(200),
    "a b", " a ", "  x  y  ", ".", "-", "_", "[x]", ":", "\r", "\u000B", "\u000C",
)
private val TARGETS217 = listOf(
    "", " ", "  ", "\t", "\u00A0", "\u001C", "\u2007", "u9", "alice", "me",
    "bot_helper", "  u9  ", "u\n9", "u\u00A09", "x".repeat(100), "0", "-",
)

private fun randomCardCase217(r: Random): CardCase217 {
    val name = buildString {
        repeat(r.nextInt(4) + 1) { append(NAME_FRAGS217[r.nextInt(NAME_FRAGS217.size)]) }
    }
    val target = if (r.nextInt(4) == 0) {
        TARGETS217[r.nextInt(TARGETS217.size)]
    } else {
        // 逐个拼单字符片段（👤 是代理对，不能按 Char 索引取）。
        val alphabet = listOf("a", "b", "c", "x", "y", "z", " ", "_", "\t", "\u00A0", "👤")
        buildString {
            repeat(r.nextInt(6)) {
                append(alphabet[r.nextInt(alphabet.size)])
            }
        }
    }
    return CardCase217(
        enabled = r.nextBoolean(),
        isSecret = r.nextBoolean(),
        target = target,
        name = name,
    )
}

private fun boundaryCardCase217(r: Random): CardCase217 {
    val base = CardCase217(enabled = true, isSecret = false, target = "u9", name = "Alice")
    return when (r.nextInt(26)) {
        0 -> base.copy(name = "")
        1 -> base.copy(name = "   ")
        2 -> base.copy(name = "n".repeat(79))
        3 -> base.copy(name = "n".repeat(80))
        4 -> base.copy(name = "n".repeat(81))
        5 -> base.copy(name = "👤".repeat(40))
        6 -> base.copy(name = "👤".repeat(41))
        7 -> base.copy(name = "👤".repeat(39) + "a👤")
        8 -> base.copy(name = "\u0085")
        9 -> base.copy(name = "\u00A0")
        10 -> base.copy(name = "\u200B")
        11 -> base.copy(name = "\u001C")
        12 -> base.copy(name = "  Alice  ")
        13 -> base.copy(name = "a\u0085b")
        14 -> base.copy(name = "a\nb")
        15 -> base.copy(target = "")
        16 -> base.copy(target = " ")
        17 -> base.copy(target = "\u00A0")
        18 -> base.copy(target = "\u001C")
        19 -> base.copy(target = "  u9  ")
        20 -> base.copy(target = "u\n9")
        21 -> base.copy(enabled = false)
        22 -> base.copy(isSecret = true)
        23 -> base.copy(enabled = false, isSecret = true)
        24 -> base.copy(name = "y".repeat(200))
        else -> base.copy(name = "é".repeat(50))
    }
}

// ---------- tests ----------

class ChatContactCardControllerFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(217101)
        repeat(300) {
            val c = randomCardCase217(r)
            assertEquals(cardOracle217(c.enabled, c.isSecret, c.target, c.name), cardProd217(c))
        }
    }

    @Test
    fun boundaryCases() {
        val r = Random(217102)
        repeat(200) {
            val c = boundaryCardCase217(r)
            assertEquals(cardOracle217(c.enabled, c.isSecret, c.target, c.name), cardProd217(c))
        }
    }

    @Test
    fun pinnedCases() {
        val cases = listOf(
            CardCase217(true, false, "u9", "Alice"),
            CardCase217(true, false, "u9", "   "),
            CardCase217(true, false, "u9", "n".repeat(80)),
            CardCase217(true, false, "u9", "n".repeat(81)),
            CardCase217(true, false, "u9", "👤".repeat(40)),
            CardCase217(true, false, "u9", "👤".repeat(41)),
            CardCase217(true, false, "u9", "👤".repeat(39) + "a👤"),
            CardCase217(true, false, "u9", "\u0085"),
            CardCase217(true, false, "u9", "\u00A0"),
            CardCase217(true, false, "u9", "\u200B"),
            CardCase217(true, false, "u9", "  Alice  "),
            CardCase217(true, false, "", "Alice"),
            CardCase217(true, false, " ", "Alice"),
            CardCase217(true, false, "\u00A0", "Alice"),
            CardCase217(true, false, "\u001C", "Alice"),
            CardCase217(true, false, "  u9  ", "Alice"),
            CardCase217(false, false, "u9", "Alice"),
            CardCase217(true, true, "u9", "Alice"),
            CardCase217(false, true, "u9", "Alice"),
            CardCase217(true, false, "u9", "y".repeat(200)),
        )
        for (c in cases) {
            assertEquals(cardOracle217(c.enabled, c.isSecret, c.target, c.name), cardProd217(c))
        }
        // 最容易错的几处直接写死期望，不走 oracle：\u00A0 是 Kotlin 空白、
        // trim 会把它 strip 掉；\u0085 不是空白、原样保留；emoji 按 UTF-16 单位截断。
        assertEquals(
            "W:-;S:👤 Alice\n[contactUser:u9]",
            cardProd217(CardCase217(true, false, "u9", "Alice")),
        )
        assertEquals(
            "W:-;S:👤 \u0085\n[contactUser:u9]",
            cardProd217(CardCase217(true, false, "u9", "\u0085")),
        )
        assertEquals(
            "W:-;S:👤 contact\n[contactUser:u9]",
            cardProd217(CardCase217(true, false, "u9", "\u00A0")),
        )
        assertEquals(
            "W:-;S:👤 ${"👤".repeat(40)}\n[contactUser:u9]",
            cardProd217(CardCase217(true, false, "u9", "👤".repeat(41))),
        )
        assertEquals(
            "W:-;S:👤 Alice\n[contactUser:  u9  ]",
            cardProd217(CardCase217(true, false, "  u9  ", "Alice")),
        )
        assertEquals(
            "W:-;S:-",
            cardProd217(CardCase217(true, false, "\u00A0", "Alice")),
        )
    }
}
