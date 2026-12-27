package com.maodouchat.domain.groups

import com.maodouchat.core.model.ApiException
import com.maodouchat.core.model.ApiFailureKind
import com.maodouchat.core.model.ChatDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChannelSettingsPolicyTest {

    @Test
    fun `username draft normalization and clear check match server rules`() {
        assertEquals("", ChannelSettingsPolicy.normalizeUsernameDraft("  "))
        assertEquals("maodou_news", ChannelSettingsPolicy.normalizeUsernameDraft(" @Maodou_News "))
        assertTrue(ChannelSettingsPolicy.isValidUsernameOrClear(""))
        assertTrue(ChannelSettingsPolicy.isValidUsernameOrClear("@ab_1-c"))
        assertFalse(ChannelSettingsPolicy.isValidUsernameOrClear("ab"))
        assertFalse(ChannelSettingsPolicy.isValidUsernameOrClear("bad!name"))
        assertFalse(ChannelSettingsPolicy.isValidUsernameOrClear("a".repeat(51)))
    }

    @Test
    fun `buildPublicChannelLink normalizes base url and username`() {
        assertEquals(
            "https://chat.mdou.me/ch/maodou_news",
            ChannelSettingsPolicy.buildPublicChannelLink("https://chat.mdou.me///", "@Maodou_News"),
        )
        assertNull(ChannelSettingsPolicy.buildPublicChannelLink("", "maodou_news"))
        assertNull(ChannelSettingsPolicy.buildPublicChannelLink("https://chat.mdou.me", "ab"))
    }

    @Test
    fun `parseUpdatedUsername handles set clear and malformed responses`() {
        assertEquals(
            "maodou_news",
            ChannelSettingsPolicy.parseUpdatedUsername("""{"ok":true,"username":"@Maodou_News"}""").getOrNull(),
        )
        assertNull(
            ChannelSettingsPolicy.parseUpdatedUsername("""{"ok":true,"username":null}""").getOrThrow(),
        )
        assertNull(
            ChannelSettingsPolicy.parseUpdatedUsername("""{"ok":true}""").getOrThrow(),
        )
        assertTrue(ChannelSettingsPolicy.parseUpdatedUsername("""{"ok":false,"username":"news"}""").isFailure)
        assertTrue(ChannelSettingsPolicy.parseUpdatedUsername("not-json").isFailure)
    }

    @Test
    fun `classifyUsernameError maps server codes statuses and network failures`() {
        assertEquals(
            ChannelUsernameErrorKind.CHANNELS_DISABLED,
            ChannelSettingsPolicy.classifyUsernameError(
                ApiException(ApiFailureKind.HTTP, statusCode = 403, serverCode = "CHANNELS_DISABLED"),
            ),
        )
        assertEquals(
            ChannelUsernameErrorKind.INVALID,
            ChannelSettingsPolicy.classifyUsernameError(
                ApiException(ApiFailureKind.HTTP, statusCode = 400, serverCode = "CHANNEL_USERNAME_INVALID"),
            ),
        )
        assertEquals(
            ChannelUsernameErrorKind.TAKEN,
            ChannelSettingsPolicy.classifyUsernameError(
                ApiException(ApiFailureKind.HTTP, statusCode = 409, serverCode = "CHANNEL_USERNAME_TAKEN"),
            ),
        )
        assertEquals(
            ChannelUsernameErrorKind.NOT_MEMBER,
            ChannelSettingsPolicy.classifyUsernameError(
                ApiException(ApiFailureKind.HTTP, statusCode = 403, serverCode = "GROUP_ACTOR_NOT_MEMBER"),
            ),
        )
        assertEquals(
            ChannelUsernameErrorKind.PERMISSION_DENIED,
            ChannelSettingsPolicy.classifyUsernameError(
                ApiException(ApiFailureKind.HTTP, statusCode = 403, serverCode = "GROUP_PERMISSION_DENIED"),
            ),
        )
        assertEquals(
            ChannelUsernameErrorKind.NOT_FOUND,
            ChannelSettingsPolicy.classifyUsernameError(
                ApiException(ApiFailureKind.HTTP, statusCode = 404, serverCode = "CHANNEL_NOT_FOUND"),
            ),
        )
        assertEquals(
            ChannelUsernameErrorKind.TAKEN,
            ChannelSettingsPolicy.classifyUsernameError(ApiException(ApiFailureKind.HTTP, statusCode = 409)),
        )
        assertEquals(
            ChannelUsernameErrorKind.NETWORK,
            ChannelSettingsPolicy.classifyUsernameError(ApiException(ApiFailureKind.TIMEOUT)),
        )
        assertEquals(
            ChannelUsernameErrorKind.UNKNOWN,
            ChannelSettingsPolicy.classifyUsernameError(IllegalStateException("boom")),
        )
    }

    @Test
    fun `parseDiscussionMutationOk and classifyDiscussionError cover server contract`() {
        assertTrue(ChannelSettingsPolicy.parseDiscussionMutationOk("""{"ok":true,"unbound":true}"""))
        assertFalse(ChannelSettingsPolicy.parseDiscussionMutationOk("""{"ok":false}"""))
        assertFalse(ChannelSettingsPolicy.parseDiscussionMutationOk("bad"))

        assertEquals(
            ChannelDiscussionErrorKind.CHANNEL_NOT_FOUND,
            ChannelSettingsPolicy.classifyDiscussionError(
                ApiException(ApiFailureKind.HTTP, statusCode = 404, serverCode = "CHANNEL_NOT_FOUND"),
            ),
        )
        assertEquals(
            ChannelDiscussionErrorKind.NOT_A_CHANNEL,
            ChannelSettingsPolicy.classifyDiscussionError(
                ApiException(ApiFailureKind.HTTP, statusCode = 400, serverCode = "NOT_A_CHANNEL"),
            ),
        )
        assertEquals(
            ChannelDiscussionErrorKind.OWNER_REQUIRED,
            ChannelSettingsPolicy.classifyDiscussionError(
                ApiException(ApiFailureKind.HTTP, statusCode = 403, serverCode = "CHANNEL_OWNER_REQUIRED"),
            ),
        )
        assertEquals(
            ChannelDiscussionErrorKind.GROUP_NOT_FOUND,
            ChannelSettingsPolicy.classifyDiscussionError(
                ApiException(ApiFailureKind.HTTP, statusCode = 404, serverCode = "DISCUSSION_GROUP_NOT_FOUND"),
            ),
        )
        assertEquals(
            ChannelDiscussionErrorKind.INVALID_GROUP,
            ChannelSettingsPolicy.classifyDiscussionError(
                ApiException(ApiFailureKind.HTTP, statusCode = 400, serverCode = "INVALID_DISCUSSION_GROUP"),
            ),
        )
        assertEquals(
            ChannelDiscussionErrorKind.GROUP_ADMIN_REQUIRED,
            ChannelSettingsPolicy.classifyDiscussionError(
                ApiException(ApiFailureKind.HTTP, statusCode = 403, serverCode = "DISCUSSION_GROUP_ADMIN_REQUIRED"),
            ),
        )
        assertEquals(
            ChannelDiscussionErrorKind.NETWORK,
            ChannelSettingsPolicy.classifyDiscussionError(ApiException(ApiFailureKind.NETWORK)),
        )
        assertEquals(
            ChannelDiscussionErrorKind.UNKNOWN,
            ChannelSettingsPolicy.classifyDiscussionError(IllegalArgumentException("x")),
        )
    }

    @Test
    fun `candidateDiscussionGroups keeps only unique regular groups excluding current channel`() {
        val chats = listOf(
            ChatDto(id = "ch_1", isGroup = true, chatType = "CHANNEL", groupName = "Self channel"),
            ChatDto(id = "ch_2", isGroup = true, chatType = "CHANNEL", groupName = "Other channel"),
            ChatDto(id = "dm_1", isGroup = false, chatType = "DIRECT"),
            ChatDto(id = "sec_1", isGroup = false, chatType = "SECRET"),
            ChatDto(id = "grp_b", isGroup = true, chatType = "GROUP", groupName = "Beta Group"),
            ChatDto(id = "grp_a", isGroup = true, chatType = "GROUP", groupName = "alpha group"),
            ChatDto(id = "grp_a", isGroup = true, chatType = "GROUP", groupName = "alpha dup"),
            ChatDto(id = "grp_blank", isGroup = true, chatType = "GROUP", groupName = "  "),
            ChatDto(id = "", isGroup = true, chatType = "GROUP", groupName = "Empty id"),
        )
        assertEquals(
            listOf(
                ChannelDiscussionCandidate(chatId = "grp_a", title = "alpha group"),
                ChannelDiscussionCandidate(chatId = "grp_b", title = "Beta Group"),
                ChannelDiscussionCandidate(chatId = "grp_blank", title = "grp_blank"),
            ),
            ChannelSettingsPolicy.candidateDiscussionGroups(chats, channelId = "ch_1"),
        )
    }
}
