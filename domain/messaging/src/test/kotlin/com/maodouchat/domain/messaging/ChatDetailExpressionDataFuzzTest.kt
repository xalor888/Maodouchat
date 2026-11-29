// Fuzz / random-oracle tests for ChatDetailExpressionData (checklist line 931,
// 229th block). Test-only, zero production changes. Oracle is hand-written:
// the alias map and built-in list transcribed from the production file.
package com.maodouchat.domain.messaging

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val ALIAS_ORACLE_229 = mapOf(
    "☀️" to listOf("sun", "sunny", "太阳", "晴"),
    "☕" to listOf("coffee", "tea", "咖啡", "茶"),
    "⚽" to listOf("soccer", "football", "足球"),
    "✅" to listOf("check", "done", "ok", "完成", "对"),
    "✈️" to listOf("plane", "travel", "飞机", "旅行"),
    "✨" to listOf("sparkle", "shine", "亮", "闪光"),
    "❌" to listOf("cross", "no", "错", "叉"),
    "❓" to listOf("question", "?", "问"),
    "❗" to listOf("exclaim", "!", "感叹"),
    "❤️" to listOf("heart", "love", "心", "爱"),
    "⭐" to listOf("star", "星"),
    "🌈" to listOf("rainbow", "彩虹"),
    "🌙" to listOf("moon", "night", "月亮", "夜"),
    "🌟" to listOf("star", "glow", "星"),
    "🍔" to listOf("burger", "food", "汉堡"),
    "🍕" to listOf("pizza", "food", "披萨", "吃"),
    "🍺" to listOf("beer", "drink", "啤酒"),
    "🎁" to listOf("gift", "present", "礼物"),
    "🎂" to listOf("cake", "birthday", "蛋糕", "生日"),
    "🎉" to listOf("party", "tada", "庆祝", "撒花"),
    "🎧" to listOf("music", "headphones", "音乐", "耳机"),
    "🎮" to listOf("game", "play", "游戏"),
    "🏀" to listOf("basketball", "篮球"),
    "🏆" to listOf("trophy", "win", "冠军", "奖杯"),
    "🐯" to listOf("tiger", "虎"),
    "🐱" to listOf("cat", "猫"),
    "🐵" to listOf("monkey", "猴"),
    "🐶" to listOf("dog", "狗"),
    "🐸" to listOf("frog", "蛙"),
    "👀" to listOf("eyes", "look", "看", "👀"),
    "👌" to listOf("ok hand", "perfect", "没问题", "好的"),
    "👍" to listOf("ok", "yes", "like", "赞", "好"),
    "👎" to listOf("no", "dislike", "踩", "不好"),
    "👏" to listOf("clap", "applaud", "鼓掌"),
    "💀" to listOf("skull", "dead", "死", "骷髅"),
    "💔" to listOf("broken", "heartbreak", "心碎"),
    "💡" to listOf("idea", "bulb", "灵感", "灯泡"),
    "💤" to listOf("zzz", "sleep", "困"),
    "💪" to listOf("strong", "muscle", "加油", "💪"),
    "💯" to listOf("100", "perfect", "满分"),
    "📌" to listOf("pin", "bookmark", "图钉", "标记"),
    "📚" to listOf("books", "study", "书", "学习"),
    "🔥" to listOf("fire", "hot", "火", "热"),
    "😂" to listOf("laugh", "lol", "笑", "哈哈"),
    "😊" to listOf("smile", "happy", "笑", "开心"),
    "😍" to listOf("love", "heart eyes", "爱", "喜欢"),
    "😎" to listOf("cool", "酷"),
    "😘" to listOf("kiss", "亲", "么么"),
    "😡" to listOf("angry", "怒", "生气"),
    "😭" to listOf("cry", "sad", "哭", "泪"),
    "😴" to listOf("sleep", "困", "睡"),
    "🙌" to listOf("raise hands", "celebration", "举手", "耶"),
    "🙏" to listOf("pray", "please", "thanks", "拜托", "谢谢"),
    "🚀" to listOf("rocket", "launch", "火箭", "起飞"),
    "🛡️" to listOf("shield", "protect", "盾牌", "防护"),
    "🤔" to listOf("think", "thinking", "思考", "嗯"),
    "🤝" to listOf("handshake", "deal", "握手", "合作"),
    "🤣" to listOf("rofl", "laugh hard", "大笑", "笑哭"),
    "🤩" to listOf("star eyes", "wow", "惊喜", "崇拜"),
    "🤯" to listOf("mind blown", "震惊", "炸"),
    "🥰" to listOf("love", "cute", "爱", "可爱"),
    "🥲" to listOf("tear smile", "bittersweet", "含泪笑", "无奈"),
    "🥳" to listOf("party", "庆祝", "派对"),
    "🦁" to listOf("lion", "狮"),
    "🧩" to listOf("puzzle", "piece", "拼图"),
    "🧭" to listOf("compass", "navigate", "导航", "指南针"),
    "🫠" to listOf("melt", "awkward", "融化", "尴尬"),
    "🫡" to listOf("salute", "respect", "敬礼", "收到"),
    "🫶" to listOf("heart hands", "care", "比心", "爱心"),
)

private val BUILT_IN_ORACLE_229 = listOf(
    "😀", "😃", "😄", "😁", "😆", "😅",
    "😂", "🤣", "🥹", "😊", "😇", "🙂",
    "😉", "😍", "🥰", "😘", "😗", "😙",
    "😚", "😋", "😜", "🤪", "😝", "🤑",
    "🤗", "🤭", "🤫", "🤔", "🤐", "🤨",
    "😐", "😑", "😶", "😏", "😒", "🙄",
    "😬", "😮‍💨", "🤥", "😌", "😔", "😪",
    "🤤", "😴", "😷", "🤒", "🤕", "🤢",
    "🤮", "🥵", "🥶", "🥴", "😵", "🤯",
    "🤠", "🥳", "😎", "🤓", "🧐", "😕",
    "😟", "🙁", "☹️", "😮", "😯", "😲",
    "😳", "🥺", "😦", "😧", "😨", "😰",
    "😥", "😢", "😭", "😱", "😖", "😣",
    "😞", "😓", "😩", "😫", "🥱", "😤",
    "😡", "😠", "🤬", "😈", "👿", "💀",
    "👍", "👎", "👊", "✊", "🤛", "🤜",
    "👏", "🙌", "👐", "🤲", "🤝", "🙏",
    "💪", "🦾", "🦵", "🦶", "👂", "👃",
    "👀", "👁️", "👅", "👄", "💋", "💘",
    "❤️", "🧡", "💛", "💚", "💙", "💜",
    "🖤", "🤍", "🤎", "💔", "❣️", "💕",
    "💞", "💓", "💗", "💖", "💝", "💟",
    "🔥", "✨", "⭐", "🌟", "💫", "🎉",
    "🎊", "🎈", "🎁", "🏆", "🥇", "💯",
    "✅", "❌", "❗", "❓", "💤", "💢",
    "🫡", "🫠", "🫥", "🫢", "🫣", "🫤",
    "🫶", "🫰", "🫵", "🖖", "🤙", "👋",
    "🚀", "🌈", "🍀", "🌸", "☀️", "🌙",
    "🐱", "🐶", "🐼", "🦊", "🐰", "🐻",
    "🐯", "🦁", "🐨", "🐸", "🐵", "🐔",
    "🍕", "🍔", "☕", "🍺", "🎂", "🍩",
    "⚽", "🏀", "🎮", "🎧", "📚", "✈️",
    "💡", "🎯", "🧭", "📌", "🧩", "🛡️",
    "🔔", "📎", "🔗", "📝",
)
private val EMOJI_POOL_229 = listOf(
    "😀", "😂", "🤣", "😍", "🥰", "😘", "😎", "🤔", "😴", "😭", "😡",
    "🤯", "🥳", "👍", "👎", "👏", "🙏", "💪", "🤝", "😊", "🙌", "🤩",
    "🥲", "👌", "🫶", "❤️", "💔", "🔥", "✨", "🎉", "💯", "✅", "❌",
    "👀", "💀", "💤", "🎁", "🏆", "⭐", "🌟", "❓", "❗", "🫡", "🫠",
    "🚀", "🍕", "🍔", "☕", "🍺", "🎂", "⚽", "🏀", "🎮", "🎧", "📚",
    "✈️", "🐯", "🦁", "🐸", "🐵", "🌈", "🐱", "🐶", "☀️", "🌙", "💡",
    "🧭", "📌", "🧩", "🛡️", "🔔", "📎", "🔗", "📝", "😃", "🙂", "🤐"
)

private fun randomEmojiKey229(r: Random, keys: List<String>): String =
    when (r.nextInt(10)) {
        in 0..5 -> keys[r.nextInt(keys.size)]
        in 6..7 -> EMOJI_POOL_229[r.nextInt(EMOJI_POOL_229.size)]
        else -> buildString {
            repeat(r.nextInt(0, 7)) { append("abcXYZ019_ ".random(r)) }
        }
    }

class ChatDetailExpressionDataFuzzTest {

    @Test
    fun randomAliasLookupsMatchOracle() {
        val r = Random(229201)
        repeat(300) {
            val key = randomEmojiKey229(r, ALIAS_ORACLE_229.keys.toList())
            assertEquals(ALIAS_ORACLE_229[key], EMOJI_SEARCH_ALIASES[key], key)
        }
    }

    @Test
    fun randomBuiltInMembershipMatchesOracle() {
        val r = Random(229202)
        val builtInSet = BUILT_IN_ORACLE_229.toSet()
        repeat(300) {
            val emoji = randomEmojiKey229(r, BUILT_IN_ORACLE_229)
            assertEquals(builtInSet.contains(emoji), BUILT_IN_EMOJIS.contains(emoji), emoji)
        }
    }

    @Test
    fun boundaryEmojiTables() {
        assertEquals(69, EMOJI_SEARCH_ALIASES.size)
        assertEquals(202, BUILT_IN_EMOJIS.size)
        assertEquals(202, BUILT_IN_EMOJIS.toSet().size)
        // Duplicate literal keys keep the last value, as mapOf does.
        assertEquals(listOf("rofl", "laugh hard", "大笑", "笑哭"), EMOJI_SEARCH_ALIASES["🤣"])
        assertEquals(listOf("heart hands", "care", "比心", "爱心"), EMOJI_SEARCH_ALIASES["🫶"])
        // Self aliases: the emoji itself is one of its own keywords.
        assertTrue(EMOJI_SEARCH_ALIASES.getValue("💪").contains("💪"))
        assertTrue(EMOJI_SEARCH_ALIASES.getValue("👀").contains("👀"))
        // Three alias keys have no built-in row; the tables are independent.
        assertTrue("🤩" !in BUILT_IN_EMOJIS)
        assertTrue("🥲" !in BUILT_IN_EMOJIS)
        assertTrue("👌" !in BUILT_IN_EMOJIS)
        assertNull(EMOJI_SEARCH_ALIASES[""])
        assertNull(EMOJI_SEARCH_ALIASES["not-an-emoji"])
        assertTrue(EMOJI_SEARCH_ALIASES.values.all { it.isNotEmpty() && it.all(String::isNotBlank) })
        assertTrue(BUILT_IN_EMOJIS.all(String::isNotBlank))
    }

    @Test
    fun pinnedEmojiTables() {
        assertEquals(ALIAS_ORACLE_229, EMOJI_SEARCH_ALIASES)
        assertEquals(BUILT_IN_ORACLE_229, BUILT_IN_EMOJIS)
        assertEquals("😀", BUILT_IN_EMOJIS.first())
        assertEquals("📝", BUILT_IN_EMOJIS.last())
    }
}
