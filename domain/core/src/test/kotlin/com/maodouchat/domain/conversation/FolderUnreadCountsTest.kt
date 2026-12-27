package com.maodouchat.domain.conversation

import com.maodouchat.core.model.Chat
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 单遍统计必须与逐个 `unreadInFolder` 逐字一致。
 *
 * `ChatListContent` 原来给每个文件夹 chip 各调一次 `unreadInFolder`：每个 chip
 * 内部至少两次 `filter`+`map`，一次组合要扫 8+ 遍全量会话。改成单遍统计后，
 * 这里用随机语料把两套实现钉在一起，防止以后改判定条件时只改一边。
 */
class FolderUnreadCountsTest {

    private val systemIds = listOf(
        ChatFolderPolicy.SYSTEM_UNREAD_ID,
        ChatFolderPolicy.SYSTEM_GROUPS_ID,
        ChatFolderPolicy.SYSTEM_DIRECT_ID,
        ChatFolderPolicy.SYSTEM_SECRET_ID,
        ChatFolderPolicy.SYSTEM_LOCKED_ID,
    )

    @Test
    fun singlePassMatchesPerFolderQueries() {
        repeat(300) { round ->
            val random = Random(round)
            val chats = List(random.nextInt(0, 25)) { index ->
                Chat(
                    id = "c$index",
                    isGroup = random.nextBoolean(),
                    chatType = if (random.nextInt(4) == 0) "SECRET" else "DIRECT",
                    unreadCount = random.nextInt(0, 6),
                    markedUnread = random.nextInt(5) == 0,
                    archived = random.nextInt(6) == 0,
                )
            }
            val secretIds = chats.filter { random.nextBoolean() }.map { it.id }.toSet()
            val lockedIds = chats.filter { random.nextBoolean() }.map { it.id }.toSet()
            val folders = List(random.nextInt(0, 4)) { f ->
                ChatFolder(
                    id = "f$f",
                    name = "Folder $f",
                    chatIds = chats.filter { random.nextBoolean() }.map { it.id },
                )
            }
            val counts = ChatListVisibleChats.folderUnreadCounts(chats, folders, secretIds, lockedIds)

            assertEquals(
                "未读 chip 与逐个查询不一致（round=$round）",
                ChatListVisibleChats.unreadInFolder(chats, folders, secretIds, lockedIds, ChatFolderPolicy.SYSTEM_UNREAD_ID),
                counts.unread,
            )
            for (id in systemIds.drop(1)) {
                assertEquals(
                    "系统 chip $id 与逐个查询不一致（round=$round）",
                    ChatListVisibleChats.unreadInFolder(chats, folders, secretIds, lockedIds, id),
                    counts.forFolder(id),
                )
            }
            for (folder in folders) {
                assertEquals(
                    "自定义文件夹 ${folder.id} 与逐个查询不一致（round=$round）",
                    ChatListVisibleChats.unreadInFolder(chats, folders, secretIds, lockedIds, folder.id),
                    counts.forFolder(folder.id),
                )
            }
            assertEquals(
                "未知文件夹应为 0",
                0,
                counts.forFolder("missing-folder"),
            )
        }
    }

    @Test
    fun pinnedExampleCounts() {
        val folder = ChatFolder(id = "f1", name = "工作", chatIds = listOf("a", "b"))
        val chats = listOf(
            Chat(id = "a", unreadCount = 2, lastMessageTime = 300L),
            Chat(id = "b", unreadCount = 0, lastMessageTime = 200L),
            Chat(id = "group", isGroup = true, unreadCount = 3, lastMessageTime = 100L),
            Chat(id = "secret", chatType = "SECRET", unreadCount = 5, lastMessageTime = 50L),
        )
        val counts = ChatListVisibleChats.folderUnreadCounts(chats, listOf(folder), emptySet(), emptySet())
        assertEquals(2, counts.forFolder(ChatFolderPolicy.SYSTEM_UNREAD_ID))
        assertEquals(1, counts.forFolder(ChatFolderPolicy.SYSTEM_GROUPS_ID))
        assertEquals(1, counts.forFolder(ChatFolderPolicy.SYSTEM_DIRECT_ID))
        assertEquals(1, counts.forFolder(ChatFolderPolicy.SYSTEM_SECRET_ID))
        assertEquals(0, counts.forFolder(ChatFolderPolicy.SYSTEM_LOCKED_ID))
        // 自定义文件夹按「未读条数」累加（与 ChatFolderPolicy.unreadInFolder 一致）：a=2 + b=0。
        assertEquals(2, counts.forFolder("f1"))
    }

    @Test
    fun singlePassMatchesPerFolderQueriesWithRules() {
        repeat(200) { round ->
            val random = Random(10_000 + round)
            val chats = List(random.nextInt(0, 25)) { index ->
                val type = when (random.nextInt(4)) {
                    0 -> "SECRET"
                    1 -> "CHANNEL"
                    2 -> "GROUP"
                    else -> "DIRECT"
                }
                Chat(
                    id = "c$index",
                    isGroup = type == "GROUP" || type == "CHANNEL",
                    chatType = type,
                    groupName = if (index % 2 == 0) "Project $index" else "Random $index",
                    unreadCount = random.nextInt(0, 6),
                    markedUnread = random.nextInt(5) == 0,
                    notificationsMuted = random.nextInt(3) == 0,
                    archived = random.nextInt(6) == 0,
                )
            }
            val secretIds = chats.filter { random.nextInt(5) == 0 }.map { it.id }.toSet()
            val lockedIds = chats.filter { random.nextInt(5) == 0 }.map { it.id }.toSet()
            val folders = List(random.nextInt(1, 5)) { folderIndex ->
                ChatFolder(
                    id = "f$folderIndex",
                    name = "Folder $folderIndex",
                    chatIds = chats.filter { random.nextInt(4) == 0 }.map { it.id },
                )
            }
            val rules = folders.associate { folder ->
                folder.id to ChatFolderRule(
                    includeDirect = random.nextBoolean(),
                    includeGroups = random.nextBoolean(),
                    includeChannels = random.nextBoolean(),
                    unreadOnly = random.nextBoolean(),
                    mutedFilter = FolderMutedFilter.entries[random.nextInt(FolderMutedFilter.entries.size)],
                    keyword = if (random.nextBoolean()) "project" else "",
                    excludedChatIds = chats.filter { random.nextInt(6) == 0 }.map { it.id }.toSet(),
                )
            }

            val counts = ChatListVisibleChats.folderUnreadCounts(
                chats = chats,
                folders = folders,
                secretChatIds = secretIds,
                lockedChatIds = lockedIds,
                folderRules = rules,
            )
            for (folder in folders) {
                assertEquals(
                    "规则文件夹 ${folder.id} 未读数不一致（round=$round）",
                    ChatListVisibleChats.unreadInFolder(
                        chats = chats,
                        folders = folders,
                        secretChatIds = secretIds,
                        lockedChatIds = lockedIds,
                        folderId = folder.id,
                        folderRules = rules,
                    ),
                    counts.forFolder(folder.id),
                )
            }
        }
    }
}
