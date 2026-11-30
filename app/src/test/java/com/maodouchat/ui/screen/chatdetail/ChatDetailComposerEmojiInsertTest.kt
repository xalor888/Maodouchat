package com.maodouchat.ui.screen.chatdetail

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatDetailComposerEmojiInsertTest {
    @Test
    fun `emoji is inserted at the cursor instead of the end of the text`() {
        // 回归：表情面板此前把 emoji 直接拼到文本末尾，用户在中间打字时 emoji 会跑到最后。
        val (text, cursor) = insertAtSelection("abc", selectionStart = 1, selectionEnd = 1, insert = "😀")
        assertEquals("a😀bc", text)
        // emoji 是增补平面字符，UTF-16 长度 2，光标按 UTF-16 计数。
        assertEquals(1 + "😀".length, cursor)
    }

    @Test
    fun `cursor stays right after the inserted emoji`() {
        val (text, cursor) = insertAtSelection("ac", selectionStart = 1, selectionEnd = 1, insert = "😀")
        assertEquals("a😀c", text)
        assertEquals("光标必须停在插入的 emoji 之后", 1 + "😀".length, cursor)
    }

    @Test
    fun `non empty selection is replaced rather than appended`() {
        val (text, cursor) = insertAtSelection("hello world", selectionStart = 0, selectionEnd = 5, insert = "😀")
        assertEquals("😀 world", text)
        assertEquals("😀".length, cursor)
    }

    @Test
    fun `reversed selection is normalised before replacing`() {
        val (text, cursor) = insertAtSelection("hello", selectionStart = 4, selectionEnd = 1, insert = "😀")
        assertEquals("h😀o", text)
        assertEquals(1 + "😀".length, cursor)
    }

    @Test
    fun `out of range selection is clamped instead of crashing`() {
        val (text, cursor) = insertAtSelection("ab", selectionStart = 99, selectionEnd = 99, insert = "😀")
        assertEquals("ab😀", text)
        assertEquals(2 + "😀".length, cursor)
    }

    @Test
    fun `inserting into an empty text puts the emoji first`() {
        val (text, cursor) = insertAtSelection("", selectionStart = 0, selectionEnd = 0, insert = "😀")
        assertEquals("😀", text)
        assertEquals("😀".length, cursor)
    }
}
