package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChatFolderRulePolicyTest {

    private val selfUser = User(id = "me", name = "SelfName", email = "self@example.com")
    private val aliceUser = User(id = "alice", name = "Alice", nickname = "Product Lead", email = "alice@secret.test")

    private fun directChat(
        id: String = "d1",
        unread: Int = 0,
        markedUnread: Boolean = false,
        muted: Boolean = false,
        archived: Boolean = false,
        participants: List<User> = listOf(selfUser, aliceUser),
        lastMessage: String = "body-only-token",
    ) = Chat(
        id = id,
        isGroup = false,
        chatType = "DIRECT",
        unreadCount = unread,
        markedUnread = markedUnread,
        notificationsMuted = muted,
        archived = archived,
        participants = participants,
        lastMessage = lastMessage,
    )

    private fun groupChat(
        id: String = "g1",
        name: String = "Core Team",
        unread: Int = 0,
        muted: Boolean = false,
    ) = Chat(
        id = id,
        isGroup = true,
        chatType = "GROUP",
        groupName = name,
        unreadCount = unread,
        notificationsMuted = muted,
    )

    private fun channelChat(
        id: String = "ch1",
        name: String = "Release Notes",
        unread: Int = 0,
        muted: Boolean = false,
    ) = Chat(
        id = id,
        isGroup = true,
        chatType = "CHANNEL",
        groupName = name,
        unreadCount = unread,
        notificationsMuted = muted,
    )

    @Test
    fun `type filters separate direct group and channel chats`() {
        val direct = directChat()
        val group = groupChat()
        val channel = channelChat()
        val secret = Chat(id = "s1", chatType = "SECRET")

        val groupsAndChannels = ChatFolderRule(includeGroups = true, includeChannels = true)
        assertFalse(ChatFolderRulePolicy.matchesDynamicRule(groupsAndChannels, direct))
        assertTrue(ChatFolderRulePolicy.matchesDynamicRule(groupsAndChannels, group))
        assertTrue(ChatFolderRulePolicy.matchesDynamicRule(groupsAndChannels, channel))
        assertFalse(ChatFolderRulePolicy.matchesDynamicRule(groupsAndChannels, secret))

        val directOnly = ChatFolderRule(includeDirect = true)
        assertTrue(ChatFolderRulePolicy.matchesDynamicRule(directOnly, direct))
        assertFalse(ChatFolderRulePolicy.matchesDynamicRule(directOnly, group))
        assertFalse(ChatFolderRulePolicy.matchesDynamicRule(directOnly, channel))
        assertFalse(
            ChatFolderRulePolicy.matchesDynamicRule(
                directOnly,
                direct,
                secretChatIds = setOf(direct.id),
            ),
        )
    }

    @Test
    fun `status filters enforce unread and mute rules`() {
        val unreadRule = ChatFolderRule(unreadOnly = true)
        assertTrue(ChatFolderRulePolicy.matchesDynamicRule(unreadRule, directChat(unread = 1)))
        assertTrue(ChatFolderRulePolicy.matchesDynamicRule(unreadRule, directChat(markedUnread = true)))
        assertFalse(ChatFolderRulePolicy.matchesDynamicRule(unreadRule, directChat()))

        val excludeMuted = ChatFolderRule(mutedFilter = FolderMutedFilter.EXCLUDE_MUTED)
        assertTrue(ChatFolderRulePolicy.matchesDynamicRule(excludeMuted, directChat(muted = false)))
        assertFalse(ChatFolderRulePolicy.matchesDynamicRule(excludeMuted, directChat(muted = true)))

        val onlyMuted = ChatFolderRule(mutedFilter = FolderMutedFilter.ONLY_MUTED)
        assertTrue(ChatFolderRulePolicy.matchesDynamicRule(onlyMuted, directChat(muted = true)))
        assertFalse(ChatFolderRulePolicy.matchesDynamicRule(onlyMuted, directChat(muted = false)))
    }

    @Test
    fun `keyword matches title and non self participants only`() {
        val chat = directChat(lastMessage = "classified-body")
        assertTrue(
            ChatFolderRulePolicy.matchesDynamicRule(
                ChatFolderRule(keyword = "  product   lead "),
                chat,
                currentUserId = "me",
            ),
        )
        assertFalse(
            ChatFolderRulePolicy.matchesDynamicRule(
                ChatFolderRule(keyword = "SelfName"),
                chat,
                currentUserId = "me",
            ),
        )
        assertFalse(
            ChatFolderRulePolicy.matchesDynamicRule(
                ChatFolderRule(keyword = "classified-body"),
                chat,
                currentUserId = "me",
            ),
        )
        assertFalse(
            ChatFolderRulePolicy.matchesDynamicRule(
                ChatFolderRule(keyword = "alice@secret.test"),
                chat,
                currentUserId = "me",
            ),
        )
        assertTrue(
            ChatFolderRulePolicy.matchesDynamicRule(
                ChatFolderRule(keyword = "core"),
                groupChat(name = "Core Team"),
                currentUserId = "me",
            ),
        )
    }

    @Test
    fun `precedence is secret then excluded then manual then dynamic rule`() {
        val folder = ChatFolder(id = "work", name = "Work", chatIds = listOf("d1", "d2"))
        val rule = ChatFolderRule(includeGroups = true, excludedChatIds = setOf("d2", "g1"))
        val manualOnly = directChat(id = "d1")
        val excludedManual = directChat(id = "d2")
        val excludedRule = groupChat(id = "g1")
        val includedRule = groupChat(id = "g2")
        val secret = directChat(id = "s1")

        assertEquals(ChatFolderMembership.MANUAL, ChatFolderRulePolicy.membershipStatus(folder, rule, manualOnly))
        assertEquals(ChatFolderMembership.EXCLUDED, ChatFolderRulePolicy.membershipStatus(folder, rule, excludedManual))
        assertEquals(ChatFolderMembership.EXCLUDED, ChatFolderRulePolicy.membershipStatus(folder, rule, excludedRule))
        assertEquals(ChatFolderMembership.RULE, ChatFolderRulePolicy.membershipStatus(folder, rule, includedRule))
        assertEquals(
            ChatFolderMembership.NONE,
            ChatFolderRulePolicy.membershipStatus(folder, rule, secret, secretChatIds = setOf("s1")),
        )
        assertTrue(ChatFolderRulePolicy.includesChat(folder, rule, manualOnly))
        assertFalse(ChatFolderRulePolicy.includesChat(folder, rule, excludedManual))
        assertFalse(ChatFolderRulePolicy.includesChat(folder, rule, excludedRule))
        assertTrue(ChatFolderRulePolicy.includesChat(folder, rule, includedRule))
        assertFalse(ChatFolderRulePolicy.includesChat(folder, rule, secret, secretChatIds = setOf("s1")))
    }

    @Test
    fun `toggleChatMembership supports multi folder and exclusion transitions`() {
        val f1 = ChatFolder(id = "f1", name = "Work", chatIds = emptyList())
        val f2 = ChatFolder(id = "f2", name = "Unread", chatIds = emptyList())
        val group = groupChat(id = "g1")
        val rules = mapOf("f2" to ChatFolderRule(includeGroups = true))

        val addedToF1 = ChatFolderRulePolicy.toggleChatMembership(listOf(f1, f2), rules, "f1", group)
        assertEquals(listOf("g1"), addedToF1.folders.first { it.id == "f1" }.chatIds)
        assertEquals(
            ChatFolderMembership.RULE,
            ChatFolderRulePolicy.membershipStatus(addedToF1.folders.first { it.id == "f2" }, addedToF1.rules["f2"], group),
        )

        val excludedFromF2 = ChatFolderRulePolicy.toggleChatMembership(addedToF1.folders, addedToF1.rules, "f2", group)
        assertEquals(setOf("g1"), excludedFromF2.rules["f2"]?.excludedChatIds)
        assertEquals(listOf("g1"), excludedFromF2.folders.first { it.id == "f1" }.chatIds)

        val reIncludedInF2 = ChatFolderRulePolicy.toggleChatMembership(
            excludedFromF2.folders,
            excludedFromF2.rules,
            "f2",
            group,
        )
        assertTrue(reIncludedInF2.rules["f2"]?.excludedChatIds.isNullOrEmpty())
        assertTrue(reIncludedInF2.folders.first { it.id == "f2" }.chatIds.isEmpty())

        val removedFromF1 = ChatFolderRulePolicy.toggleChatMembership(
            reIncludedInF2.folders,
            reIncludedInF2.rules,
            "f1",
            group,
        )
        assertTrue(removedFromF1.folders.first { it.id == "f1" }.chatIds.isEmpty())
    }

    @Test
    fun `removeChatFromAllFolders clears manual entries and excludes matching rules`() {
        val folders = listOf(
            ChatFolder(id = "f1", name = "Manual", chatIds = listOf("g1", "d1")),
            ChatFolder(id = "f2", name = "Groups"),
            ChatFolder(id = "f3", name = "Direct"),
        )
        val rules = mapOf(
            "f2" to ChatFolderRule(includeGroups = true),
            "f3" to ChatFolderRule(includeDirect = true),
        )
        val result = ChatFolderRulePolicy.removeChatFromAllFolders(folders, rules, groupChat(id = "g1"))
        assertEquals(listOf("d1"), result.folders.first { it.id == "f1" }.chatIds)
        assertEquals(setOf("g1"), result.rules["f2"]?.excludedChatIds)
        assertTrue(result.rules["f3"]?.excludedChatIds.isNullOrEmpty())
    }

    @Test
    fun `countMatches and visible chat filtering respect rules and archived flag`() {
        val folder = ChatFolder(id = "f1", name = "Channels", chatIds = listOf("d1"))
        val rule = ChatFolderRule(includeChannels = true, unreadOnly = true)
        val chats = listOf(
            directChat(id = "d1"),
            channelChat(id = "ch1", unread = 2),
            channelChat(id = "ch2", unread = 0),
            Chat(id = "ch3", isGroup = true, chatType = "CHANNEL", unreadCount = 3, archived = true),
            Chat(id = "s1", chatType = "SECRET", unreadCount = 5),
        )

        assertEquals(2, ChatFolderRulePolicy.countMatches(folder, rule, chats))
        val visible = ChatListVisibleChats.filterVisibleChats(
            chats = chats,
            showArchived = false,
            selectedFolderId = "f1",
            folders = listOf(folder),
            secretChatIds = emptySet(),
            lockedChatIds = emptySet(),
            searchQuery = "",
            messageMatchedChatIds = emptySet(),
            drafts = emptyMap(),
            unreadPriorityEnabled = false,
            folderRules = mapOf("f1" to rule),
        )
        assertEquals(setOf("d1", "ch1"), visible.map { it.id }.toSet())
    }

    @Test
    fun `json codec round trips rules drops empties and survives malformed input`() {
        val rules = mapOf(
            "f1" to ChatFolderRule(
                includeDirect = true,
                includeChannels = true,
                unreadOnly = true,
                mutedFilter = FolderMutedFilter.EXCLUDE_MUTED,
                keyword = "  Project   Alpha  ",
                excludedChatIds = setOf("c2", "c1", " "),
            ),
            "empty" to ChatFolderRule(),
        )
        val encoded = ChatFolderRuleJsonPolicy.encodeRules(rules)
        val decoded = ChatFolderRuleJsonPolicy.decodeRules(encoded)

        assertEquals(setOf("f1"), decoded.keys)
        assertEquals(
            ChatFolderRule(
                includeDirect = true,
                includeChannels = true,
                unreadOnly = true,
                mutedFilter = FolderMutedFilter.EXCLUDE_MUTED,
                keyword = "Project Alpha",
                excludedChatIds = setOf("c1", "c2"),
            ),
            decoded["f1"],
        )
        assertTrue(ChatFolderRuleJsonPolicy.decodeRules("not-json").isEmpty())
        val unknownEnum = ChatFolderRuleJsonPolicy.decodeRules(
            """{"f1":{"mutedFilter":"BOGUS","includeGroups":true}}""",
        )
        assertEquals(FolderMutedFilter.ANY, unknownEnum["f1"]?.mutedFilter)
        assertTrue(unknownEnum["f1"]?.includeGroups == true)
    }

    @Test
    fun `withRule removes empty rules and pruneToExistingFolders drops deleted ids`() {
        val initial = mapOf(
            "f1" to ChatFolderRule(includeGroups = true),
            "f2" to ChatFolderRule(includeDirect = true),
        )
        val cleared = ChatFolderRulePolicy.withRule(initial, "f1", ChatFolderRule(keyword = "   "))
        assertEquals(setOf("f2"), cleared.keys)

        val pruned = ChatFolderRulePolicy.pruneToExistingFolders(
            initial,
            listOf(ChatFolder(id = "f1", name = "Groups")),
        )
        assertEquals(setOf("f1"), pruned.keys)
    }
}
