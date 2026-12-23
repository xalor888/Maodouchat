package com.maodouchat.channel

import com.maodouchat.network.api.parseChannelDiscussionBinding
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChannelDiscussionBindingParseTest {

    @Test
    fun `bound channel with group id parses as shareable`() {
        val binding = assertNotNull(
            parseChannelDiscussionBinding("""{"channelId":"ch_1","bound":true,"groupId":"grp_1"}"""),
        )
        assertEquals("ch_1", binding.channelId)
        assertEquals("grp_1", binding.groupId)
        assertTrue(binding.isBound)
    }

    @Test
    fun `unbound channel parses but is not shareable`() {
        val binding = assertNotNull(parseChannelDiscussionBinding("""{"channelId":"ch_1","bound":false}"""))
        assertNull(binding.groupId)
        assertFalse(binding.isBound)
    }

    @Test
    fun `bound flag false wins even if groupId is present`() {
        val binding = assertNotNull(
            parseChannelDiscussionBinding("""{"channelId":"ch_1","bound":false,"groupId":"grp_1"}"""),
        )
        assertNull(binding.groupId, "bound=false 时不得把 groupId 当作可分享目标")
        assertFalse(binding.isBound)
    }

    @Test
    fun `blank group id is treated as unbound`() {
        val binding = assertNotNull(
            parseChannelDiscussionBinding("""{"channelId":"ch_1","bound":true,"groupId":"   "}"""),
        )
        assertFalse(binding.isBound)
    }

    @Test
    fun `missing channel id or malformed json fails parsing`() {
        assertNull(parseChannelDiscussionBinding("""{"bound":true,"groupId":"grp_1"}"""))
        assertNull(parseChannelDiscussionBinding("""{"channelId":"   ","bound":true,"groupId":"grp_1"}"""))
        assertNull(parseChannelDiscussionBinding("not json"))
    }
}
