package com.maodouchat.server

import at.favre.lib.crypto.bcrypt.BCrypt
import com.maodouchat.server.db.AnnouncementAcks
import com.maodouchat.server.db.CommentLikes
import com.maodouchat.server.db.DeviceEventConsistencyLog
import com.maodouchat.server.db.DeviceEventSequences
import com.maodouchat.server.db.GroupChainEntries
import com.maodouchat.server.db.GroupChains
import com.maodouchat.server.db.GroupCheckins
import com.maodouchat.server.db.GroupPkRounds
import com.maodouchat.server.db.GroupPkVotes
import com.maodouchat.server.db.PostComments
import com.maodouchat.server.db.PostImageClaims
import com.maodouchat.server.db.Posts
import com.maodouchat.server.db.SystemAnnouncements
import com.maodouchat.server.db.UserTagAssignments
import com.maodouchat.server.db.UserTags
import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.FriendRequests
import com.maodouchat.server.db.GroupInvitations
import com.maodouchat.server.db.Users
import com.maodouchat.server.db.initDatabase
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.deleteAccount
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.sql.Database
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.or
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AccountDeactivationCleanupTest {

    @Test
    fun `account deactivation removes per user operational and group records`() = runBlocking {
        val dbUrl =
            "jdbc:h2:mem:deactivate-test-${kotlin.random.Random.nextInt(1_000_000)}-${AtomicInteger().incrementAndGet()};DB_CLOSE_DELAY=-1"
        Database.connect(dbUrl, driver = "org.h2.Driver", user = "sa", password = "")
        initDatabase()

        val password = "correct horse battery staple"
        val now = System.currentTimeMillis()
        transaction {
            insertUser("u_del", password)
            insertUser("u_other", password)
            insertUser("u_third", password)
            Chats.insert {
                it[Chats.id] = "g_inv"
            }
            FriendRequests.insert {
                it[FriendRequests.id] = "fr_1"
                it[FriendRequests.fromUserId] = "u_del"
                it[FriendRequests.toUserId] = "u_other"
                it[FriendRequests.message] = "hi"
                it[FriendRequests.status] = "PENDING"
                it[FriendRequests.createdAt] = now
                it[FriendRequests.updatedAt] = now
            }
            FriendRequests.insert {
                it[FriendRequests.id] = "fr_2"
                it[FriendRequests.fromUserId] = "u_other"
                it[FriendRequests.toUserId] = "u_del"
                it[FriendRequests.message] = "hello"
                it[FriendRequests.status] = "PENDING"
                it[FriendRequests.createdAt] = now
                it[FriendRequests.updatedAt] = now
            }
            FriendRequests.insert {
                it[FriendRequests.id] = "fr_3"
                it[FriendRequests.fromUserId] = "u_other"
                it[FriendRequests.toUserId] = "u_third"
                it[FriendRequests.message] = "keep"
                it[FriendRequests.status] = "PENDING"
                it[FriendRequests.createdAt] = now
                it[FriendRequests.updatedAt] = now
            }
            GroupInvitations.insert {
                it[GroupInvitations.id] = "gi_1"
                it[GroupInvitations.chatId] = "g_inv"
                it[GroupInvitations.userId] = "u_del"
                it[GroupInvitations.inviterId] = "u_other"
                it[GroupInvitations.status] = "PENDING"
                it[GroupInvitations.createdAt] = now
                it[GroupInvitations.updatedAt] = now
            }
            GroupInvitations.insert {
                it[GroupInvitations.id] = "gi_2"
                it[GroupInvitations.chatId] = "g_inv"
                it[GroupInvitations.userId] = "u_other"
                it[GroupInvitations.inviterId] = "u_del"
                it[GroupInvitations.status] = "PENDING"
                it[GroupInvitations.createdAt] = now
                it[GroupInvitations.updatedAt] = now
            }
            GroupInvitations.insert {
                it[GroupInvitations.id] = "gi_3"
                it[GroupInvitations.chatId] = "g_inv"
                it[GroupInvitations.userId] = "u_third"
                it[GroupInvitations.inviterId] = "u_other"
                it[GroupInvitations.status] = "PENDING"
                it[GroupInvitations.createdAt] = now
                it[GroupInvitations.updatedAt] = now
            }
            UserTags.insert {
                it[UserTags.id] = "tag_1"
                it[UserTags.name] = "Test"
                it[UserTags.color] = "#000000"
                it[UserTags.riskLevel] = "NONE"
                it[UserTags.createdAt] = now
                it[UserTags.updatedAt] = now
            }
            SystemAnnouncements.insert {
                it[SystemAnnouncements.id] = "ann_1"
                it[SystemAnnouncements.title] = "Notice"
                it[SystemAnnouncements.content] = "Hello"
                it[SystemAnnouncements.startsAt] = now
                it[SystemAnnouncements.expiresAt] = now + 86_400_000L
                it[SystemAnnouncements.createdAt] = now
                it[SystemAnnouncements.updatedAt] = now
            }
            GroupChains.insert {
                it[GroupChains.id] = "chain_1"
                it[GroupChains.chatId] = "g_1"
                it[GroupChains.creatorId] = "u_other"
                it[GroupChains.title] = "Chain"
                it[GroupChains.topic] = "Topic"
                it[GroupChains.maxEntries] = 200
                it[GroupChains.active] = true
                it[GroupChains.createdAt] = now
            }
            GroupChains.insert {
                it[GroupChains.id] = "chain_2"
                it[GroupChains.chatId] = "g_1"
                it[GroupChains.creatorId] = "u_del"
                it[GroupChains.title] = "Deleted Chain"
                it[GroupChains.topic] = "Topic"
                it[GroupChains.maxEntries] = 200
                it[GroupChains.active] = true
                it[GroupChains.createdAt] = now
            }
            GroupPkRounds.insert {
                it[GroupPkRounds.id] = "pk_1"
                it[GroupPkRounds.chatId] = "g_1"
                it[GroupPkRounds.creatorId] = "u_other"
                it[GroupPkRounds.leftTitle] = "Left"
                it[GroupPkRounds.rightTitle] = "Right"
                it[GroupPkRounds.active] = true
                it[GroupPkRounds.createdAt] = now
            }
            GroupPkRounds.insert {
                it[GroupPkRounds.id] = "pk_2"
                it[GroupPkRounds.chatId] = "g_1"
                it[GroupPkRounds.creatorId] = "u_del"
                it[GroupPkRounds.leftTitle] = "Left"
                it[GroupPkRounds.rightTitle] = "Right"
                it[GroupPkRounds.active] = true
                it[GroupPkRounds.createdAt] = now
            }

            AnnouncementAcks.insert {
                it[AnnouncementAcks.announcementId] = "ann_1"
                it[AnnouncementAcks.userId] = "u_del"
                it[AnnouncementAcks.ackedAt] = now
            }
            AnnouncementAcks.insert {
                it[AnnouncementAcks.announcementId] = "ann_1"
                it[AnnouncementAcks.userId] = "u_other"
                it[AnnouncementAcks.ackedAt] = now
            }
            UserTagAssignments.insert {
                it[UserTagAssignments.tagId] = "tag_1"
                it[UserTagAssignments.userId] = "u_del"
                it[UserTagAssignments.assignmentSource] = "MANUAL"
                it[UserTagAssignments.assignedBy] = "admin"
                it[UserTagAssignments.createdAt] = now
            }
            UserTagAssignments.insert {
                it[UserTagAssignments.tagId] = "tag_1"
                it[UserTagAssignments.userId] = "u_other"
                it[UserTagAssignments.assignmentSource] = "MANUAL"
                it[UserTagAssignments.assignedBy] = "admin"
                it[UserTagAssignments.createdAt] = now
            }
            DeviceEventSequences.insert {
                it[DeviceEventSequences.userId] = "u_del"
                it[DeviceEventSequences.deviceId] = 1
                it[DeviceEventSequences.eventType] = "WS_SYNC"
                it[DeviceEventSequences.lastAppliedSeq] = 3L
                it[DeviceEventSequences.lastEventAt] = now
            }
            DeviceEventConsistencyLog.insert {
                it[DeviceEventConsistencyLog.id] = "dev_1"
                it[DeviceEventConsistencyLog.userId] = "u_del"
                it[DeviceEventConsistencyLog.deviceId] = 1
                it[DeviceEventConsistencyLog.eventType] = "WS_SYNC"
                it[DeviceEventConsistencyLog.seq] = 3L
                it[DeviceEventConsistencyLog.status] = "DUPLICATE"
                it[DeviceEventConsistencyLog.firstSeenAt] = now
                it[DeviceEventConsistencyLog.lastSeenAt] = now
            }
            GroupCheckins.insert {
                it[GroupCheckins.chatId] = "g_1"
                it[GroupCheckins.userId] = "u_del"
                it[GroupCheckins.checkinDate] = "2026-08-13"
                it[GroupCheckins.streak] = 1
                it[GroupCheckins.totalCount] = 1
                it[GroupCheckins.checkedAt] = now
            }
            GroupCheckins.insert {
                it[GroupCheckins.chatId] = "g_1"
                it[GroupCheckins.userId] = "u_other"
                it[GroupCheckins.checkinDate] = "2026-08-13"
                it[GroupCheckins.streak] = 1
                it[GroupCheckins.totalCount] = 1
                it[GroupCheckins.checkedAt] = now
            }
            GroupChainEntries.insert {
                it[GroupChainEntries.id] = "ce_1"
                it[GroupChainEntries.chainId] = "chain_1"
                it[GroupChainEntries.userId] = "u_del"
                it[GroupChainEntries.sequence] = 1
                it[GroupChainEntries.content] = "entry"
                it[GroupChainEntries.createdAt] = now
            }
            GroupChainEntries.insert {
                it[GroupChainEntries.id] = "ce_2"
                it[GroupChainEntries.chainId] = "chain_1"
                it[GroupChainEntries.userId] = "u_other"
                it[GroupChainEntries.sequence] = 2
                it[GroupChainEntries.content] = "keep"
                it[GroupChainEntries.createdAt] = now
            }
            GroupPkVotes.insert {
                it[GroupPkVotes.pkId] = "pk_1"
                it[GroupPkVotes.userId] = "u_del"
                it[GroupPkVotes.choice] = "left"
                it[GroupPkVotes.votedAt] = now
            }
            GroupPkVotes.insert {
                it[GroupPkVotes.pkId] = "pk_1"
                it[GroupPkVotes.userId] = "u_other"
                it[GroupPkVotes.choice] = "right"
                it[GroupPkVotes.votedAt] = now
            }
            GroupPkVotes.insert {
                it[GroupPkVotes.pkId] = "pk_2"
                it[GroupPkVotes.userId] = "u_other"
                it[GroupPkVotes.choice] = "left"
                it[GroupPkVotes.votedAt] = now
            }
            Posts.insert {
                it[Posts.id] = "post_1"
                it[Posts.authorId] = "u_other"
                it[Posts.content] = "Post"
                it[Posts.imageUrls] = "[]"
                it[Posts.visibility] = "PUBLIC"
                it[Posts.createdAt] = now
            }
            Posts.insert {
                it[Posts.id] = "post_2"
                it[Posts.authorId] = "u_del"
                it[Posts.content] = "Deleted Post"
                it[Posts.imageUrls] = """["http://localhost:8080/api/files/post-image/post_u_del_12345678.jpg"]"""
                it[Posts.visibility] = "PUBLIC"
                it[Posts.createdAt] = now
            }
            PostImageClaims.insert {
                it[PostImageClaims.filename] = "post_u_del_12345678.jpg"
                it[PostImageClaims.postId] = "post_2"
                it[PostImageClaims.claimedAt] = now
            }
            PostComments.insert {
                it[PostComments.id] = "comment_1"
                it[PostComments.postId] = "post_1"
                it[PostComments.authorId] = "u_other"
                it[PostComments.content] = "Comment"
                it[PostComments.createdAt] = now
            }
            CommentLikes.insert {
                it[CommentLikes.commentId] = "comment_1"
                it[CommentLikes.userId] = "u_del"
                it[CommentLikes.createdAt] = now
            }
            CommentLikes.insert {
                it[CommentLikes.commentId] = "comment_1"
                it[CommentLikes.userId] = "u_other"
                it[CommentLikes.createdAt] = now
            }
        }

        val result = UserRepository().deleteAccount("u_del", password)
        assertNotNull(result, "deleteAccount should complete")

        transaction {
            assertTrue(AnnouncementAcks.selectAll().where { AnnouncementAcks.userId eq "u_del" }.empty())
            assertTrue(UserTagAssignments.selectAll().where { UserTagAssignments.userId eq "u_del" }.empty())
            assertTrue(DeviceEventSequences.selectAll().where { DeviceEventSequences.userId eq "u_del" }.empty())
            assertTrue(DeviceEventConsistencyLog.selectAll().where { DeviceEventConsistencyLog.userId eq "u_del" }.empty())
            assertTrue(GroupCheckins.selectAll().where { GroupCheckins.userId eq "u_del" }.empty())
            assertTrue(GroupChainEntries.selectAll().where { GroupChainEntries.userId eq "u_del" }.empty())
            assertTrue(GroupPkVotes.selectAll().where { GroupPkVotes.userId eq "u_del" }.empty())
            assertTrue(CommentLikes.selectAll().where { CommentLikes.userId eq "u_del" }.empty())
            assertTrue(PostImageClaims.selectAll().where { PostImageClaims.postId eq "post_2" }.empty())
            assertTrue(GroupChains.selectAll().where { GroupChains.id eq "chain_2" }.empty())
            assertTrue(GroupChainEntries.selectAll().where { GroupChainEntries.chainId eq "chain_2" }.empty())
            assertTrue(GroupPkRounds.selectAll().where { GroupPkRounds.id eq "pk_2" }.empty())
            assertTrue(GroupPkVotes.selectAll().where { GroupPkVotes.pkId eq "pk_2" }.empty())
            // 注销账号相关的好友申请（双向）与群邀请（被邀/邀请）必须清掉。
            assertTrue(
                FriendRequests.selectAll().where {
                    (FriendRequests.fromUserId eq "u_del") or (FriendRequests.toUserId eq "u_del")
                }.empty()
            )
            assertTrue(
                GroupInvitations.selectAll().where {
                    (GroupInvitations.userId eq "u_del") or (GroupInvitations.inviterId eq "u_del")
                }.empty()
            )
            // 无关账号的行保留。
            assertTrue(FriendRequests.selectAll().where { FriendRequests.id eq "fr_3" }.count() == 1L)
            assertTrue(GroupInvitations.selectAll().where { GroupInvitations.id eq "gi_3" }.count() == 1L)

            assertTrue(AnnouncementAcks.selectAll().where { AnnouncementAcks.userId eq "u_other" }.count() == 1L)
            assertTrue(UserTagAssignments.selectAll().where { UserTagAssignments.userId eq "u_other" }.count() == 1L)
            assertTrue(GroupCheckins.selectAll().where { GroupCheckins.userId eq "u_other" }.count() == 1L)
            assertTrue(GroupChainEntries.selectAll().where { GroupChainEntries.userId eq "u_other" }.count() == 1L)
            assertTrue(GroupPkVotes.selectAll().where { GroupPkVotes.userId eq "u_other" }.count() == 1L)
            assertTrue(CommentLikes.selectAll().where { CommentLikes.userId eq "u_other" }.count() == 1L)
            assertTrue(GroupChains.selectAll().where { GroupChains.id eq "chain_1" }.count() == 1L)
            assertTrue(GroupPkRounds.selectAll().where { GroupPkRounds.id eq "pk_1" }.count() == 1L)
        }
    }

    private fun insertUser(id: String, password: String) {
        Users.insert {
            it[Users.id] = id
            it[Users.name] = id
            it[Users.email] = "$id@test.local"
            it[Users.passwordHash] = BCrypt.withDefaults().hashToString(12, password.toCharArray())
        }
    }
}
