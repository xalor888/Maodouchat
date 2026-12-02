package com.maodouchat.ui.screen.chatdetail

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 编辑草稿不能比发送输入框更短：输入框上限 4000，编辑却截到 2000 会静默丢字。
 */
class EditDraftLengthTest {

    @Test
    fun draftOverLegacyLimitKeepsAllCharacters() {
        val draft = "字".repeat(3000)
        assertEquals(3000, clipEditDraft(draft).length)
    }

    @Test
    fun draftStillClipsAtComposerLimit() {
        assertEquals(4000, clipEditDraft("x".repeat(4001)).length)
    }
}
