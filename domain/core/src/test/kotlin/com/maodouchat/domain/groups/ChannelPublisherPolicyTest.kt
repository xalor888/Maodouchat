package com.maodouchat.domain.groups

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChannelPublisherPolicyTest {

    private fun member(
        userId: String,
        name: String,
        role: String = "MEMBER",
        title: String? = null,
        nickname: String? = null,
    ) = GroupMemberUi(
        userId = userId,
        name = name,
        role = role,
        title = title,
        groupNickname = nickname,
    )

    @Test
    fun `roleOf normalizes case whitespace and falls back to subscriber`() {
        assertEquals(ChannelPublisherRole.OWNER, ChannelPublisherPolicy.roleOf("OWNER"))
        assertEquals(ChannelPublisherRole.OWNER, ChannelPublisherPolicy.roleOf(" owner "))
        assertEquals(ChannelPublisherRole.ADMIN, ChannelPublisherPolicy.roleOf("admin"))
        assertEquals(ChannelPublisherRole.SUBSCRIBER, ChannelPublisherPolicy.roleOf("MEMBER"))
        assertEquals(ChannelPublisherRole.SUBSCRIBER, ChannelPublisherPolicy.roleOf(null))
        assertEquals(ChannelPublisherRole.SUBSCRIBER, ChannelPublisherPolicy.roleOf("UNKNOWN"))
    }

    @Test
    fun `capabilities and composer notices reflect server owner and admin admission`() {
        assertEquals(
            ChannelPublishCapability.SERVER_ENFORCED_OWNER,
            ChannelPublisherPolicy.capabilityOf(ChannelPublisherRole.OWNER),
        )
        assertEquals(
            ChannelPublishCapability.SERVER_ENFORCED_ADMIN,
            ChannelPublisherPolicy.capabilityOf(ChannelPublisherRole.ADMIN),
        )
        assertEquals(
            ChannelPublishCapability.READ_ONLY,
            ChannelPublisherPolicy.capabilityOf(ChannelPublisherRole.SUBSCRIBER),
        )
        assertTrue(ChannelPublisherPolicy.canPublishOnCurrentServer("OWNER"))
        assertTrue(ChannelPublisherPolicy.canPublishOnCurrentServer("ADMIN"))
        assertFalse(ChannelPublisherPolicy.canPublishOnCurrentServer("MEMBER"))
        assertFalse(ChannelPublisherPolicy.canPublishOnCurrentServer(null))

        assertEquals(
            ChannelComposerNoticeKind.NONE,
            ChannelPublisherPolicy.composerNoticeKind(isChannel = false, myRole = "MEMBER"),
        )
        assertEquals(
            ChannelComposerNoticeKind.NONE,
            ChannelPublisherPolicy.composerNoticeKind(isChannel = true, myRole = "OWNER"),
        )
        assertEquals(
            ChannelComposerNoticeKind.NONE,
            ChannelPublisherPolicy.composerNoticeKind(isChannel = true, myRole = "ADMIN"),
        )
        assertEquals(
            ChannelComposerNoticeKind.SUBSCRIBER_READ_ONLY,
            ChannelPublisherPolicy.composerNoticeKind(isChannel = true, myRole = "MEMBER"),
        )
        assertEquals(
            ChannelComposerNoticeKind.SUBSCRIBER_READ_ONLY,
            ChannelPublisherPolicy.composerNoticeKind(isChannel = true, myRole = null),
        )
    }

    @Test
    fun `permission helpers gate toggle and publisher role management`() {
        assertTrue(ChannelPublisherPolicy.canToggleSignMessages("OWNER"))
        assertTrue(ChannelPublisherPolicy.canToggleSignMessages("ADMIN"))
        assertFalse(ChannelPublisherPolicy.canToggleSignMessages("MEMBER"))

        assertTrue(ChannelPublisherPolicy.canManagePublishers("OWNER"))
        assertFalse(ChannelPublisherPolicy.canManagePublishers("ADMIN"))
        assertFalse(ChannelPublisherPolicy.canManagePublishers("MEMBER"))
    }

    @Test
    fun `buildRoster deduplicates by highest role and sorts deterministically`() {
        val roster = ChannelPublisherPolicy.buildRoster(
            listOf(
                member("u_blank", "Blank").copy(userId = "   "),
                member("u_sub2", "Zoe", role = "MEMBER"),
                member("u_admin2", "Clara", role = "ADMIN", title = "News"),
                member("u_owner", "Owner", role = "MEMBER"),
                member("u_owner", "Owner", role = "OWNER"),
                member("u_admin1", "ben", role = "ADMIN", title = "Editor"),
                member("u_sub1", "Alice", role = "MEMBER"),
                member("u_admin1", "ben-dup", role = "MEMBER"),
            ),
        )

        assertEquals("u_owner", roster.owner?.member?.userId)
        assertEquals(ChannelPublishCapability.SERVER_ENFORCED_OWNER, roster.owner?.capability)
        assertEquals(listOf("u_admin1", "u_admin2"), roster.admins.map { it.member.userId })
        assertTrue(roster.admins.all { it.capability == ChannelPublishCapability.SERVER_ENFORCED_ADMIN })
        assertEquals(listOf("u_sub1", "u_sub2"), roster.subscribers.map { it.userId })
        assertEquals(3, roster.activeServerPublisherCount)
        assertEquals(3, roster.configuredPublisherCount)
        assertEquals(2, roster.adminCount)
        assertEquals(2, roster.subscriberCount)
    }

    @Test
    fun `buildRoster search filters admins and subscribers while keeping owner visible`() {
        val roster = ChannelPublisherPolicy.buildRoster(
            members = listOf(
                member("u_owner", "Channel Owner", role = "OWNER"),
                member("u_admin1", "Maya", role = "ADMIN", title = "Photo Editor"),
                member("u_admin2", "Liam", role = "ADMIN", title = "Desk"),
                member("u_sub1", "Noah", role = "MEMBER"),
                member("u_sub2", "Sofia", role = "MEMBER", nickname = "Editor Fan"),
            ),
            query = "editor",
        )

        assertEquals("u_owner", roster.owner?.member?.userId)
        assertEquals(listOf("u_admin1"), roster.admins.map { it.member.userId })
        assertEquals(listOf("u_sub2"), roster.subscribers.map { it.userId })
    }

    @Test
    fun `shouldShowPostSignature checks channel flag toggle and author presence`() {
        assertTrue(ChannelPublisherPolicy.shouldShowPostSignature(true, true, "Alice"))
        assertFalse(ChannelPublisherPolicy.shouldShowPostSignature(false, true, "Alice"))
        assertFalse(ChannelPublisherPolicy.shouldShowPostSignature(true, false, "Alice"))
        assertFalse(ChannelPublisherPolicy.shouldShowPostSignature(true, true, "   "))
        assertFalse(ChannelPublisherPolicy.shouldShowPostSignature(true, true, null))
    }

    @Test
    fun `formatPostSignature handles whitespace titles duplicates and code point truncation`() {
        assertNull(ChannelPublisherPolicy.formatPostSignature("   ", "Editor", true))
        assertEquals(
            "Alice · Editor Lead",
            ChannelPublisherPolicy.formatPostSignature(" Alice\n", "  Editor\tLead ", true),
        )
        assertEquals(
            "Alice",
            ChannelPublisherPolicy.formatPostSignature("Alice", "Editor", includeCustomTitle = false),
        )
        assertEquals(
            "Alice",
            ChannelPublisherPolicy.formatPostSignature("Alice", "alice", includeCustomTitle = true),
        )

        val emojiLong = "😀".repeat(70)
        val truncated = ChannelPublisherPolicy.formatPostSignature(emojiLong, null, true)
        assertEquals("😀".repeat(ChannelPublisherPolicy.MAX_SIGNATURE_LENGTH) + "…", truncated)
    }

    @Test
    fun `json policy round trips settings and falls back safely on invalid json`() {
        val defaultSettings = ChannelPublisherSettings()
        assertTrue(defaultSettings.isDefault)
        assertEquals(defaultSettings, ChannelPublisherJsonPolicy.decodeSettings(null))
        assertEquals(defaultSettings, ChannelPublisherJsonPolicy.decodeSettings("  "))
        assertEquals(defaultSettings, ChannelPublisherJsonPolicy.decodeSettings("{not-json"))

        val custom = ChannelPublisherSettings(signMessages = true, includeCustomTitle = false)
        assertFalse(custom.isDefault)
        val encoded = ChannelPublisherJsonPolicy.encodeSettings(custom)
        assertEquals(custom, ChannelPublisherJsonPolicy.decodeSettings(encoded))
    }
}
