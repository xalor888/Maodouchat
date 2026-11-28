package com.maodouchat.core.model

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// ---------- oracle ----------

// 生产侧 LEGACY_PLACEHOLDERS 的独立转录（逐字抄自 DecryptPlaceholderPolicy.kt）。
private val PLACEHOLDERS216 = setOf(
    "无法解密",
    "解密失败",
    "群密钥缺失",
    "密钥缺失",
    "decrypt failed",
    "session missing",
    "identity changed",
    "[无法解密的消息]",
    "[无法解密的群聊消息]",
    "[加密消息]",
    "[缺少会话密钥，请等待对方重新发送]",
    "[对方安全码已变化，请验证身份]",
    "[群成员安全码已变化，请验证身份]",
    "[缺少群聊 sender key，请等待成员重新发送]",
    "[群聊密钥 epoch 较新，请刷新群信息]",
    "[无法解密的图片]",
    "[无法解密的 gif]",
    "[无法解密的贴纸]",
    "[无法解密的位置]",
    "[无法解密的视频]",
    "[无法解密的语音]",
    "[无法解密的文件]",
    "[unable to decrypt message]",
    "[unable to decrypt group message]",
    "[encrypted message]",
    "[missing session key. waiting for resend]",
    "[safety number changed. verify identity]",
    "[member safety number changed. verify identity]",
    "[missing group sender key. waiting for redistribution]",
    "[newer group key epoch. refresh group info]",
    "[unable to decrypt image]",
    "[unable to decrypt gif]",
    "[unable to decrypt sticker]",
    "[unable to decrypt location]",
    "[unable to decrypt video]",
    "[unable to decrypt voice message]",
    "[unable to decrypt file]",
)

private data class DecryptCase216(
    val content: String,
    val localized: List<String> = emptyList(),
)

private fun decryptOracle216a(c: DecryptCase216): Boolean {
    val normalized = c.content.trim().lowercase()
    if (normalized.isEmpty()) return false
    if (normalized in PLACEHOLDERS216) return true
    return c.localized.any { it.trim().lowercase() == normalized }
}

private fun decryptProd216a(c: DecryptCase216): Boolean =
    DecryptPlaceholderPolicy.isPlaceholder(c.content, *c.localized.toTypedArray())

// ---------- generators ----------

private val DECRYPT_FRAGMENTS216 = listOf(
    "无法解密", "解密失败", "密钥缺失", "decrypt failed", "session missing",
    "identity changed", "[无法解密的消息]", "[encrypted message]",
    "[unable to decrypt image]", "hello", "消息", "abc", "XYZ", "123",
    "[", "]", " ", "  ", ".", "群", "key", "KEY", "Decrypt Failed",
    "SESSION MISSING", "Identity Changed", "解密", "失败", "missing",
)

private fun randomDecryptCase216a(r: Random): DecryptCase216 {
    val content = buildString {
        val parts = r.nextInt(1, 4)
        repeat(parts) {
            append(DECRYPT_FRAGMENTS216[r.nextInt(DECRYPT_FRAGMENTS216.size)])
            if (r.nextInt(3) == 0) append(' ')
        }
        // 随机尾部空白，命中 trim 分支。
        if (r.nextInt(4) == 0) append(" ".repeat(r.nextInt(1, 3)))
    }.let {
        val lead = if (r.nextInt(4) == 0) " ".repeat(r.nextInt(1, 3)) else ""
        lead + it
    }
    val localized = List(r.nextInt(0, 3)) {
        when (r.nextInt(3)) {
            0 -> PLACEHOLDERS216.elementAt(r.nextInt(PLACEHOLDERS216.size))
            1 -> DECRYPT_FRAGMENTS216[r.nextInt(DECRYPT_FRAGMENTS216.size)]
            else -> content
        }
    }
    return DecryptCase216(content, localized)
}

private fun boundaryDecryptCase216a(r: Random): DecryptCase216 {
    val exact = PLACEHOLDERS216.elementAt(r.nextInt(PLACEHOLDERS216.size))
    return when (r.nextInt(20)) {
        0 -> DecryptCase216("")
        1 -> DecryptCase216(" ")
        2 -> DecryptCase216("   \t\n  ")
        3 -> DecryptCase216(exact)
        4 -> DecryptCase216(exact.uppercase())
        5 -> DecryptCase216("  $exact  ")
        6 -> DecryptCase216("\t$exact\n")
        7 -> DecryptCase216(exact + "x")
        8 -> DecryptCase216("x$exact")
        9 -> DecryptCase216(exact.replace(" ", "  "))
        10 -> DecryptCase216(exact, listOf(exact))
        11 -> DecryptCase216(exact.uppercase(), listOf(exact))
        12 -> DecryptCase216("not a placeholder", listOf(exact))
        13 -> DecryptCase216("not a placeholder", listOf("  ${exact.uppercase()} "))
        14 -> DecryptCase216("not a placeholder", listOf(exact + "!"))
        15 -> DecryptCase216(exact, listOf(""))
        16 -> DecryptCase216("解密失败", listOf("解密失败"))
        17 -> DecryptCase216("DECRYPT FAILED")
        18 -> DecryptCase216("[Unable To Decrypt Message]")
        else -> DecryptCase216("decrypt failed ", listOf("session missing"))
    }
}

// ---------- tests ----------

class DecryptPlaceholderPolicyFuzzTest {

    @Test
    fun randomCases() {
        val r = Random(216101)
        repeat(300) {
            val c = randomDecryptCase216a(r)
            assertEquals(decryptOracle216a(c), decryptProd216a(c))
        }
    }

    @Test
    fun boundaryCases() {
        val r = Random(216102)
        repeat(200) {
            val c = boundaryDecryptCase216a(r)
            assertEquals(decryptOracle216a(c), decryptProd216a(c))
        }
    }

    @Test
    fun pinnedCases() {
        val cases = listOf(
            DecryptCase216(""),
            DecryptCase216("   "),
            DecryptCase216("无法解密"),
            DecryptCase216("无法解密 "),
            DecryptCase216(" 无法解密"),
            DecryptCase216("DECRYPT FAILED"),
            DecryptCase216("Decrypt Failed"),
            DecryptCase216("[unable to decrypt message]"),
            DecryptCase216("[UNABLE TO DECRYPT MESSAGE]"),
            DecryptCase216("无法解密的消息"),
            DecryptCase216("[无法解密的消息]"),
            DecryptCase216("解密失败了"),
            DecryptCase216("decrypt failed!"),
            DecryptCase216("hello", listOf("hello")),
            DecryptCase216("HELLO", listOf("  hello ")),
            DecryptCase216("hello", listOf("world")),
            DecryptCase216("密钥缺失", listOf("群密钥缺失")),
            DecryptCase216("[缺少群聊 sender key，请等待成员重新发送]"),
            DecryptCase216("[MISSING GROUP SENDER KEY. WAITING FOR REDISTRIBUTION]"),
            DecryptCase216("[unable to decrypt voice message]"),
        )
        for (c in cases) {
            assertEquals(decryptOracle216a(c), decryptProd216a(c))
        }
    }
}
