package com.maodouchat.ui.component

import com.maodouchat.domain.groups.GroupPlayPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 群玩文案策略：闸门不许漏掉任何玩法前缀，解析结果与原来内联在 `TextBubble` 里的链一致。
 */
class MessagePlayLabelTest {

    // 前缀常量还散在 domain 的 internal 委托对象里，编译期不可见，用类名反射。
    private val prefixOwners: List<Class<*>> = listOf(
        GroupPlayPolicy::class.java,
        "com.maodouchat.domain.groups.GroupPlayClassicDelegates",
        "com.maodouchat.domain.groups.GroupPlayClassicPolicy",
        "com.maodouchat.domain.groups.GroupPlayClassicDuel",
        "com.maodouchat.domain.groups.GroupPlayClassicWordGames",
        "com.maodouchat.domain.groups.GroupPlayModeDelegates",
    ).map { if (it is String) Class.forName(it) else it as Class<*> }

    @Test
    fun everyGroupPlayPrefixPassesGate() {
        val prefixes = prefixOwners.flatMap { owner ->
            owner.declaredFields
                .filter { it.name.endsWith("_PREFIX") && it.type == String::class.java }
                .map { it.isAccessible = true; it.get(null) as String }
        }.distinct()
        assertTrue("没有反射到任何 *_PREFIX，守卫失效", prefixes.size > 100)
        prefixes.forEach { prefix ->
            assertTrue("玩法前缀 `$prefix` 被闸门拦掉了，普通文本会走不到它", MessagePlayLabel.isCandidate(prefix))
        }
    }

    @Test
    fun ordinaryTextSkipsTheChain() {
        assertFalse(MessagePlayLabel.isCandidate(""))
        assertFalse(MessagePlayLabel.isCandidate("第 1 条消息，长度用来撑开气泡，模拟真实会话内容。"))
        assertFalse(MessagePlayLabel.isCandidate("hello world"))
        assertFalse(MessagePlayLabel.isCandidate("emoji 🙂 开头"))
        assertEquals(null, MessagePlayLabel.of("第 1 条消息"))
    }

    @Test
    fun labelsMatchTheInlineChain() {
        assertEquals("Dice 4 / 6", MessagePlayLabel.of("DICE:6:4"))
        assertEquals("RPS: rock", MessagePlayLabel.of("RPS:rock"))
        assertEquals("Lucky: alice -> bob", MessagePlayLabel.of("LUCKY:alice|bob"))
        assertEquals("小明", MessagePlayLabel.of("CHECKIN:3|小明"))
        assertEquals("Truth: 答案", MessagePlayLabel.of("TRUTH:问题|答案"))
        assertEquals("苹果", MessagePlayLabel.of("WORD:seed|苹果"))
    }

    @Test
    fun candidateWithoutKnownPrefixFallsThrough() {
        // 大写开头但不是任何玩法载荷：闸门放行，链走完返回 null。
        assertEquals(null, MessagePlayLabel.of("Hello, this is a normal sentence."))
    }
}
