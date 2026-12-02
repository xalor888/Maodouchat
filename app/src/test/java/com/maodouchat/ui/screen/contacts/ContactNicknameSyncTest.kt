package com.maodouchat.ui.screen.contacts

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.User
import com.maodouchat.data.local.AppDatabase
import com.maodouchat.data.local.entity.ChatEntity
import com.maodouchat.data.repository.ChatRepository
import com.maodouchat.data.repository.UserRepository
import com.maodouchat.domain.contacts.ContactsFriendListPolicy
import com.maodouchat.domain.conversation.ChatListDisplayNamePolicy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * W32 补验：`ContactsViewModel.setContactNickname` 的落库与三处读取口径。
 *
 * 期望：通讯录列表、会话列表、聊天详情标题同时显示备注名，并且杀进程重启后仍是备注名。
 * 这条路径此前从未实测过——`ContactsDialogs` → `ContactsViewModel` → `ContactMutationUseCase`
 * → `UserRepository.setNickname` 全是内存/DAO 层，没有任何 UI 断言。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ContactNicknameSyncTest {

    private lateinit var dbFile: File
    private lateinit var database: AppDatabase

    private val ownerId = "u_owner"
    private val peerId = "u_peer"
    private val chatId = "c_direct_1"

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        dbFile = File(context.cacheDir, "nickname-sync-test.db")
        if (dbFile.exists()) dbFile.delete()
        database = open()
    }

    @After
    fun tearDown() {
        if (::database.isInitialized) database.close()
        if (dbFile.exists()) dbFile.delete()
    }

    private fun open(): AppDatabase =
        Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            AppDatabase::class.java,
            dbFile.absolutePath,
        ).allowMainThreadQueries().build()

    private suspend fun seedPeerChat() {
        database.userDao().insertUsers(
            listOf(
                com.maodouchat.data.local.entity.UserEntity(id = ownerId, name = "Owner"),
                com.maodouchat.data.local.entity.UserEntity(id = peerId, name = "Alice"),
            )
        )
        database.chatDao().insertChats(
            listOf(
                ChatEntity(
                    id = chatId,
                    lastMessage = "hi",
                    lastMessageType = "TEXT",
                    lastMessageTime = 1_000L,
                    isGroup = false,
                    chatType = "DIRECT",
                    participantIds = "$peerId,$ownerId",
                )
            )
        )
    }

    @Test
    fun `nickname persists and shows in contacts list and chat list title`() = runTest {
        seedPeerChat()
        val users = UserRepository(database.userDao())
        val chats = ChatRepository(database.chatDao(), database.userDao())

        users.setNickname(peerId, "BFF")

        // 通讯录列表读取口径：UserDao → getAllUsers → ContactsFriendListPolicy
        val contacts = ContactsFriendListPolicy.visibleFriends(
            users.getAllUsers().first(),
            ownerUserId = ownerId,
            friendIds = setOf(peerId),
        )
        assertEquals("BFF", contacts.single().displayName, "通讯录列表必须显示备注名")

        // 会话列表读取口径：ChatDao + UserDao 合并 → ChatListDisplayNamePolicy
        val chat = chats.getActiveChats().first().single()
        assertEquals(
            "BFF",
            ChatListDisplayNamePolicy.resolve(chat, false, "频道", "群聊", "未知"),
            "会话列表标题必须显示备注名",
        )
        assertEquals("BFF", chat.participants.single { it.id == peerId }.displayName)
    }

    @Test
    fun `nickname survives a process restart`() = runTest {
        seedPeerChat()
        UserRepository(database.userDao()).setNickname(peerId, "BFF")

        // 模拟杀进程：关闭数据库后重新打开同一个文件
        database.close()
        database = open()

        val reopenedUser = UserRepository(database.userDao()).getUserById(peerId)
        assertEquals("BFF", reopenedUser?.nickname, "备注名必须落库，重启后不能丢")
        assertEquals("BFF", reopenedUser?.displayName, "重启后读取到的必须是备注名而不是原名")
    }

    @Test
    fun `clearing a nickname falls back to the original name`() = runTest {
        seedPeerChat()
        val users = UserRepository(database.userDao())

        users.setNickname(peerId, "BFF")
        users.setNickname(peerId, "")

        val chat = ChatRepository(database.chatDao(), database.userDao()).getActiveChats().first().single()
        assertEquals(
            "Alice",
            ChatListDisplayNamePolicy.resolve(chat, false, "频道", "群聊", "未知"),
            "清空备注后会话标题必须回到原名",
        )
        assertEquals("Alice", users.getUserById(peerId)?.displayName)
    }
}
