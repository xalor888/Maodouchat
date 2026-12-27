package com.maodouchat.server

import com.maodouchat.server.db.Chats
import com.maodouchat.server.db.ChatParticipants
import com.maodouchat.server.db.EncryptedAttachments
import com.maodouchat.server.db.GroupAuditLogs
import com.maodouchat.server.db.Users
import com.maodouchat.server.repository.create
import com.maodouchat.server.service.BlobStore
import com.maodouchat.server.service.deleteGroupAvatarUrl
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.security.MessageDigest
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 会话/群组授权矩阵：角色 × 资源 × 动作的真实 HTTP 断言。
 *
 * 角色：u1 群主 / u2 普通成员 / u3 非成员 / u4 管理员 / u5 备用成员 / u6 被封禁账号。
 */
class ServerAuthzMatrixRouteTest : ServerAuthzMatrixSupport() {

    private suspend fun io.ktor.client.HttpClient.createGroupViaApi(
        token: String,
        participantIds: List<String>,
        name: String,
        chatType: String? = null,
    ): String {
        val typeField = chatType?.let { ",\"chatType\":\"$it\"" } ?: ""
        val participants = participantIds.joinToString(prefix = "[", postfix = "]") { "\"$it\"" }
        val response = postJson(
            "/api/chats",
            token,
            """{"participantIds":$participants,"isGroup":true,"groupName":"$name"$typeField}""",
        )
        expect(response, HttpStatusCode.Created, "创建群聊 $name")
        return bodyJson(response.bodyAsText()).string("id")!!
    }

    private suspend fun io.ktor.client.HttpClient.createPoll(token: String, chatId: String): String {
        val response = postJson(
            "/api/chats/$chatId/polls",
            token,
            """{"question":"Q","options":["A","B"],"multi":false,"anonymous":false}""",
        )
        expect(response, HttpStatusCode.OK, "创建投票")
        return bodyJson(response.bodyAsText()).string("id")!!
    }

    private suspend fun io.ktor.client.HttpClient.createPk(token: String, chatId: String): String {
        val response = postJson(
            "/api/chats/$chatId/pk",
            token,
            """{"leftTitle":"L","rightTitle":"R"}""",
        )
        expect(response, HttpStatusCode.OK, "创建 PK")
        return bodyJson(response.bodyAsText()).string("id")!!
    }

    @Test
    fun `conversation read settings and leave matrix`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val outsider = client.login("bob@example.com")
        val admin = client.login("elena@example.com")
        val chatId = seedGroup(listOf("u2", "u4"), name = "Conversation Matrix")
        client.promoteToAdmin(owner, chatId, "u4")

        client.expect(client.getAuth("/api/chats/$chatId", member), HttpStatusCode.OK, "成员读会话")
        client.expect(client.getAuth("/api/chats/$chatId", outsider), HttpStatusCode.NotFound, "非成员读会话")
        client.expect(client.getAuth("/api/chats/$chatId", admin), HttpStatusCode.OK, "管理员读会话")
        client.expect(client.get("/api/chats/$chatId"), HttpStatusCode.Unauthorized, "匿名读会话")

        client.expect(
            client.putJson("/api/chats/$chatId/settings", member, """{"pinned":true,"notificationsMuted":true}"""),
            HttpStatusCode.OK,
            "成员改自己的会话设置",
        )
        client.expect(
            client.putJson("/api/chats/$chatId/settings", outsider, """{"pinned":true}"""),
            HttpStatusCode.NotFound,
            "非成员改会话设置",
        )

        val memberList = client.getAuth("/api/chats", member)
        client.expect(memberList, HttpStatusCode.OK, "成员会话列表")
        val ownerList = client.getAuth("/api/chats", owner)
        client.expect(ownerList, HttpStatusCode.OK, "群主会话列表")
        val memberChat = bodyArray(memberList.bodyAsText())
            .map { it.jsonObject }.first { it.string("id") == chatId }
        val ownerChat = bodyArray(ownerList.bodyAsText())
            .map { it.jsonObject }.first { it.string("id") == chatId }
        assertTrue(memberChat["pinnedAt"]!!.jsonPrimitive.content.toLong() > 0, "置顶应只写成员自己的设置")
        assertEquals(0L, ownerChat["pinnedAt"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L, "群主不应看到成员的置顶")
        assertEquals(false, ownerChat["notificationsMuted"]?.jsonPrimitive?.content?.toBoolean() ?: false)

        // 非群主不能影响其他成员：管理员给会话置顶不应写群主设置
        client.expect(
            client.putJson("/api/chats/$chatId/settings", admin, """{"markedUnread":true}"""),
            HttpStatusCode.OK,
            "管理员改自己的会话设置",
        )
        val ownerListAgain = bodyArray(client.getAuth("/api/chats", owner).bodyAsText())
            .map { it.jsonObject }.first { it.string("id") == chatId }
        assertEquals(false, ownerListAgain["markedUnread"]?.jsonPrimitive?.content?.toBoolean() ?: false)

        client.expect(client.deleteAuth("/api/chats/$chatId", outsider), HttpStatusCode.Forbidden, "非成员删会话")

        val leaveGroup = seedGroup(listOf("u2"), name = "Leave Group")
        client.expect(client.deleteAuth("/api/chats/$leaveGroup", member), HttpStatusCode.OK, "成员退群")
        client.expect(client.getAuth("/api/chats/$leaveGroup", member), HttpStatusCode.NotFound, "退群后读会话")

        val ownerBlocked = seedGroup(listOf("u2"), name = "Owner Transfer Required")
        val ownerLeave = client.deleteAuth("/api/chats/$ownerBlocked", owner)
        client.expect(ownerLeave, HttpStatusCode.Conflict, "群主有成员时退出")
        assertEquals("GROUP_OWNER_TRANSFER_REQUIRED", bodyJson(ownerLeave.bodyAsText()).code())
        client.expect(client.getAuth("/api/chats/$ownerBlocked", owner), HttpStatusCode.OK, "退群失败后群仍在")

        val solo = seedGroup(emptyList(), name = "Solo Owner")
        client.expect(client.deleteAuth("/api/chats/$solo", owner), HttpStatusCode.OK, "单人群主删群")
        client.expect(client.getAuth("/api/chats/$solo", owner), HttpStatusCode.NotFound, "删群后不可见")

        val transfer = seedGroup(listOf("u2"), name = "Transfer Group")
        client.expect(
            client.putJson("/api/chats/$transfer/members/u2/ownership", owner, "{}"),
            HttpStatusCode.OK,
            "群主转让",
        )
        client.expect(client.deleteAuth("/api/chats/$transfer", owner), HttpStatusCode.OK, "转让后原群主退群")
        client.expect(client.getAuth("/api/chats/$transfer", member), HttpStatusCode.OK, "新群主仍在群")
    }

    @Test
    fun `group profile and member list matrix`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val outsider = client.login("bob@example.com")
        val admin = client.login("elena@example.com")
        val chatId = seedGroup(listOf("u2", "u4"), name = "Profile Matrix")
        client.promoteToAdmin(owner, chatId, "u4")

        client.expect(
            client.putJson("/api/chats/$chatId/name", member, """{"groupName":"Member Rename"}"""),
            HttpStatusCode.Forbidden,
            "普通成员改名",
        )
        client.expect(
            client.putJson("/api/chats/$chatId/name", outsider, """{"groupName":"Outsider Rename"}"""),
            HttpStatusCode.Forbidden,
            "非成员改名",
        )
        client.expect(
            client.putJson("/api/chats/$chatId/name", admin, """{"groupName":"Admin Rename"}"""),
            HttpStatusCode.OK,
            "管理员改名",
        )
        client.expect(
            client.putJson("/api/chats/$chatId/announcement", member, """{"announcement":"member"}"""),
            HttpStatusCode.Forbidden,
            "普通成员改公告",
        )
        client.expect(
            client.putJson("/api/chats/$chatId/announcement", owner, """{"announcement":"owner"}"""),
            HttpStatusCode.OK,
            "群主改公告",
        )

        client.expect(
            client.postJson("/api/chats/$chatId/avatar", member, """{"base64Data":"AAAA"}"""),
            HttpStatusCode.Forbidden,
            "普通成员改头像",
        )
        client.expect(
            client.postJson("/api/chats/$chatId/avatar", outsider, """{"base64Data":"AAAA"}"""),
            HttpStatusCode.Forbidden,
            "非成员改头像",
        )
        // 管理员通过权限门后才会进入头像解析：非法图片应为 400，而不是 403。
        client.expect(
            client.postJson("/api/chats/$chatId/avatar", admin, """{"base64Data":"AAAA"}"""),
            HttpStatusCode.BadRequest,
            "管理员改头像（非法图片）",
        )

        client.expect(client.getAuth("/api/chats/$chatId/members", member), HttpStatusCode.OK, "成员读成员列表")
        client.expect(client.getAuth("/api/chats/$chatId/members", outsider), HttpStatusCode.Forbidden, "非成员读成员列表")
        client.expect(client.get("/api/chats/$chatId/members"), HttpStatusCode.Unauthorized, "匿名读成员列表")

        // 头像文件：成员可读，非成员 403，文件名与群不匹配 404，匿名 401
        val avatarUpload = client.postJson(
            "/api/chats/$chatId/avatar",
            owner,
            """{"base64Data":"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII="}""",
        )
        client.expect(avatarUpload, HttpStatusCode.OK, "群主上传合法头像")
        val avatarUrl = bodyJson(avatarUpload.bodyAsText()).string("avatarUrl")!!
        val avatarPath = java.net.URI(avatarUrl).path
        val avatarFilename = avatarPath.substringAfterLast('/')
        client.expect(client.getAuth(avatarPath, member), HttpStatusCode.OK, "成员读群头像文件")
        client.expect(client.getAuth(avatarPath, outsider), HttpStatusCode.Forbidden, "非成员读群头像文件")
        client.expect(client.getAuth(avatarPath, admin), HttpStatusCode.OK, "管理员读群头像文件")
        client.expect(
            client.getAuth("$avatarPath-copy", member),
            HttpStatusCode.NotFound,
            "头像文件名与群不匹配",
        )
        client.expect(
            client.getAuth("/api/chats/$chatId/avatar/file/group_${chatId}_deadbeef.jpg", member),
            HttpStatusCode.NotFound,
            "伪造头像文件名",
        )
        client.expect(client.get(avatarPath), HttpStatusCode.Unauthorized, "匿名读群头像文件")
        com.maodouchat.server.service.FileStorageService.deleteGroupAvatarUrl(avatarUrl, chatId)
        assertTrue(avatarFilename.startsWith("group_"))

        suspendUser("u4")
        client.expect(
            client.putJson("/api/chats/$chatId/name", admin, """{"groupName":"Suspended Rename"}"""),
            HttpStatusCode.Unauthorized,
            "封禁管理员改名",
        )
    }

    @Test
    fun `member management matrix`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val outsider = client.login("bob@example.com")
        val admin = client.login("elena@example.com")
        val spare = client.login("sarah@example.com")
        val chatId = seedGroup(listOf("u2", "u4", "u5"), name = "Member Management")
        client.promoteToAdmin(owner, chatId, "u4")

        client.expect(
            client.postJson("/api/chats/$chatId/members", member, """{"participantIds":["u6"]}"""),
            HttpStatusCode.Forbidden,
            "普通成员加人",
        )
        client.expect(
            client.postJson("/api/chats/$chatId/members", outsider, """{"participantIds":["u6"]}"""),
            HttpStatusCode.Forbidden,
            "非成员加人",
        )
        client.expect(
            client.postJson("/api/chats/$chatId/members", admin, """{"participantIds":["u6"]}"""),
            HttpStatusCode.OK,
            "管理员加人",
        )
        // 群主拉黑 u6 后，管理员在另一个群加 u6 必须被拒绝（双向拉黑）
        val blockGroup = seedGroup(listOf("u2", "u4"), name = "Blocked Add Matrix")
        client.promoteToAdmin(owner, blockGroup, "u4")
        client.expect(
            client.postJson("/api/users/block/u6", owner, "{}"),
            HttpStatusCode.OK,
            "群主拉黑待入群用户",
        )
        val blockedAdd = client.postJson("/api/chats/$blockGroup/members", admin, """{"participantIds":["u6"]}""")
        client.expect(blockedAdd, HttpStatusCode.Forbidden, "管理员加被拉黑用户")
        assertEquals("GROUP_MEMBER_BLOCKED", bodyJson(blockedAdd.bodyAsText()).code())

        client.expect(
            client.deleteAuth("/api/chats/$chatId/members/u5", member),
            HttpStatusCode.Forbidden,
            "普通成员踢人",
        )
        client.expect(
            client.deleteAuth("/api/chats/$chatId/members/u5", outsider),
            HttpStatusCode.Forbidden,
            "非成员踢人",
        )
        client.expect(
            client.deleteAuth("/api/chats/$chatId/members/u1", admin),
            HttpStatusCode.Forbidden,
            "管理员踢群主",
        )
        client.expect(
            client.deleteAuth("/api/chats/$chatId/members/u4", admin),
            HttpStatusCode.BadRequest,
            "管理员踢自己",
        )
        client.expect(
            client.deleteAuth("/api/chats/$chatId/members/u5", admin),
            HttpStatusCode.OK,
            "管理员踢普通成员",
        )

        val roleGroup = seedGroup(listOf("u2", "u4"), name = "Role Matrix")
        client.promoteToAdmin(owner, roleGroup, "u4")
        client.expect(
            client.putJson("/api/chats/$roleGroup/members/u2/role", member, """{"role":"ADMIN"}"""),
            HttpStatusCode.Forbidden,
            "普通成员改角色",
        )
        client.expect(
            client.putJson("/api/chats/$roleGroup/members/u2/role", admin, """{"role":"ADMIN"}"""),
            HttpStatusCode.Forbidden,
            "管理员改角色",
        )
        client.expect(
            client.putJson("/api/chats/$roleGroup/members/u2/role", owner, """{"role":"ADMIN"}"""),
            HttpStatusCode.OK,
            "群主升管理员",
        )
        client.expect(
            client.putJson("/api/chats/$roleGroup/members/u2/role", owner, """{"role":"MEMBER"}"""),
            HttpStatusCode.OK,
            "群主降管理员",
        )

        val ownershipGroup = seedGroup(listOf("u2", "u4"), name = "Ownership Matrix")
        client.promoteToAdmin(owner, ownershipGroup, "u4")
        client.expect(
            client.putJson("/api/chats/$ownershipGroup/members/u2/ownership", admin, "{}"),
            HttpStatusCode.Forbidden,
            "管理员转让群主",
        )
        client.expect(
            client.putJson("/api/chats/$ownershipGroup/members/u2/ownership", owner, "{}"),
            HttpStatusCode.OK,
            "群主转让",
        )

        val muteGroup = seedGroup(listOf("u2", "u4", "u5"), name = "Mute Matrix")
        client.promoteToAdmin(owner, muteGroup, "u4")
        val until = System.currentTimeMillis() + 600_000
        client.expect(
            client.putJson("/api/chats/$muteGroup/members/u5/mute", member, """{"mutedUntil":$until}"""),
            HttpStatusCode.Forbidden,
            "普通成员禁言",
        )
        client.expect(
            client.putJson("/api/chats/$muteGroup/members/u5/mute", admin, """{"mutedUntil":$until}"""),
            HttpStatusCode.OK,
            "管理员禁言成员",
        )
        client.expect(
            client.putJson("/api/chats/$muteGroup/members/u1/mute", admin, """{"mutedUntil":$until}"""),
            HttpStatusCode.Forbidden,
            "管理员禁言群主",
        )
        client.expect(
            client.putJson("/api/chats/$muteGroup/members/u4/mute", admin, """{"mutedUntil":$until}"""),
            HttpStatusCode.BadRequest,
            "管理员禁言自己",
        )
        client.expect(
            client.postJson("/api/chats/$muteGroup/mute-all", member, """{"mutedUntil":$until}"""),
            HttpStatusCode.Forbidden,
            "普通成员全员静音",
        )
        client.expect(
            client.postJson("/api/chats/$muteGroup/mute-all", admin, """{"mutedUntil":$until}"""),
            HttpStatusCode.OK,
            "管理员全员静音",
        )

        val titleGroup = seedGroup(listOf("u2", "u4", "u5"), name = "Title Matrix")
        client.promoteToAdmin(owner, titleGroup, "u4")
        client.expect(
            client.putJson("/api/chats/$titleGroup/members/u5/title", member, """{"title":"x"}"""),
            HttpStatusCode.Forbidden,
            "普通成员改头衔",
        )
        client.expect(
            client.putJson("/api/chats/$titleGroup/members/u5/title", admin, """{"title":"x"}"""),
            HttpStatusCode.OK,
            "管理员改成员头衔",
        )
        client.expect(
            client.putJson("/api/chats/$titleGroup/members/u1/title", admin, """{"title":"x"}"""),
            HttpStatusCode.Forbidden,
            "管理员改群主头衔",
        )
        client.expect(
            client.putJson("/api/chats/$titleGroup/members/me/nickname", member, """{"groupNickname":"Alice"}"""),
            HttpStatusCode.OK,
            "成员改自己的群昵称",
        )
        client.expect(
            client.putJson("/api/chats/$titleGroup/members/me/nickname", outsider, """{"groupNickname":"Bob"}"""),
            HttpStatusCode.Forbidden,
            "非成员改群昵称",
        )

        suspendUser("u4")
        client.expect(
            client.postJson("/api/chats/$titleGroup/members", admin, """{"participantIds":["u6"]}"""),
            HttpStatusCode.Unauthorized,
            "封禁管理员加人",
        )
        client.expect(
            client.deleteAuth("/api/chats/$titleGroup/members/u5", admin),
            HttpStatusCode.Unauthorized,
            "封禁管理员踢人",
        )
    }

    @Test
    fun `invite token matrix`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val outsider = client.login("bob@example.com")
        val outsider2 = client.login("sarah@example.com")
        val outsider3 = client.login("arthur@example.com")
        val admin = client.login("elena@example.com")
        val chatId = seedGroup(listOf("u2", "u4"), name = "Invite Matrix")
        client.promoteToAdmin(owner, chatId, "u4")

        client.expect(
            client.postJson("/api/chats/$chatId/invite-token", member, """{"expiresInSeconds":300,"maxUses":1}"""),
            HttpStatusCode.Forbidden,
            "普通成员签发邀请",
        )
        client.expect(
            client.postJson("/api/chats/$chatId/invite-token", outsider, """{"expiresInSeconds":300,"maxUses":1}"""),
            HttpStatusCode.Forbidden,
            "非成员签发邀请",
        )
        val issued = client.postJson(
            "/api/chats/$chatId/invite-token",
            admin,
            """{"expiresInSeconds":300,"maxUses":1}""",
        )
        client.expect(issued, HttpStatusCode.OK, "管理员签发邀请")
        val token = bodyJson(issued.bodyAsText()).string("token")!!

        val joined = client.postJson("/api/chats/join-by-invite", outsider, """{"token":"$token"}""")
        client.expect(joined, HttpStatusCode.OK, "第一名非成员凭链接入群")
        assertTrue(bodyJson(joined.bodyAsText()).string("id") == chatId)

        // 同一用户重放链接：不会重复入群；maxUses 用尽后返回 404（未泄露新权限）
        val replay = client.postJson("/api/chats/join-by-invite", outsider, """{"token":"$token"}""")
        assertTrue(
            replay.status == HttpStatusCode.OK || replay.status == HttpStatusCode.NotFound,
            "重放邀请不应产生新成员: ${replay.status} ${replay.bodyAsText()}",
        )
        client.expect(
            client.postJson("/api/chats/join-by-invite", outsider2, """{"token":"$token"}"""),
            HttpStatusCode.NotFound,
            "超过 maxUses 后第三人入群",
        )

        val issued2 = client.postJson(
            "/api/chats/$chatId/invite-token",
            owner,
            """{"expiresInSeconds":600,"maxUses":100}""",
        )
        client.expect(issued2, HttpStatusCode.OK, "群主签发新邀请")
        val token2 = bodyJson(issued2.bodyAsText()).string("token")!!
        client.expect(
            client.postJson("/api/chats/join-by-invite", outsider2, """{"token":"$token2"}"""),
            HttpStatusCode.OK,
            "新邀请第三人入群",
        )

        transaction {
            Chats.update({ Chats.id eq chatId }) {
                it[groupInviteExpiresAt] = System.currentTimeMillis() - 1_000
            }
        }
        client.expect(
            client.postJson("/api/chats/join-by-invite", outsider3, """{"token":"$token2"}"""),
            HttpStatusCode.NotFound,
            "过期邀请",
        )

        val issued3 = client.postJson(
            "/api/chats/$chatId/invite-token",
            owner,
            """{"expiresInSeconds":600,"maxUses":10}""",
        )
        client.expect(issued3, HttpStatusCode.OK, "签发第三枚邀请")
        val token3 = bodyJson(issued3.bodyAsText()).string("token")!!
        suspendUser("u6")
        client.expect(
            client.postJson("/api/chats/join-by-invite", outsider3, """{"token":"$token3"}"""),
            HttpStatusCode.Unauthorized,
            "封禁账号凭邀请入群",
        )
        transaction {
            com.maodouchat.server.db.Users.update({ com.maodouchat.server.db.Users.id eq "u6" }) {
                it[com.maodouchat.server.db.Users.suspendedUntil] = 0L
            }
        }
        client.expect(
            client.postJson("/api/users/block/u6", owner, "{}"),
            HttpStatusCode.OK,
            "群主拉黑待入群用户",
        )
        client.expect(
            client.postJson("/api/chats/join-by-invite", outsider3, """{"token":"$token3"}"""),
            HttpStatusCode.Forbidden,
            "被拉黑者凭邀请入群",
        )

        val channelId = client.createGroupViaApi(owner, listOf("u2"), "Channel Invite", chatType = "CHANNEL")
        client.expect(
            client.postJson("/api/chats/$channelId/invite-token", owner, """{"expiresInSeconds":300,"maxUses":1}"""),
            HttpStatusCode.Forbidden,
            "频道签发邀请链接",
        )

        val pendingGroup = client.createGroupViaApi(owner, listOf("u2"), "Pending Invite")
        val inbox = bodyArray(client.getAuth("/api/group-invitations", member).bodyAsText())
            .map { it.jsonObject }.first { it.string("chatId") == pendingGroup }
        val inviteId = inbox["id"]!!.jsonPrimitive.content
        client.expect(
            client.postJson("/api/group-invitations/$inviteId/accept", outsider, "{}"),
            HttpStatusCode.Forbidden,
            "非受邀人接受邀请",
        )
        client.expect(
            client.deleteAuth("/api/group-invitations/$inviteId", outsider),
            HttpStatusCode.Forbidden,
            "非受邀人撤销邀请",
        )
        client.expect(
            client.postJson("/api/group-invitations/$inviteId/decline", member, "{}"),
            HttpStatusCode.OK,
            "受邀人拒绝邀请",
        )
        client.expect(
            client.postJson("/api/group-invitations/$inviteId/accept", member, "{}"),
            HttpStatusCode.Conflict,
            "已拒绝的邀请再次接受",
        )

        client.expect(
            client.getAuth("/api/chats/$chatId/invitations", member),
            HttpStatusCode.Forbidden,
            "普通成员读邀请队列",
        )
        client.expect(
            client.getAuth("/api/chats/$chatId/invitations", admin),
            HttpStatusCode.OK,
            "管理员读邀请队列",
        )
        client.expect(
            client.getAuth("/api/chats/$chatId/invitations", outsider3),
            HttpStatusCode.NotFound,
            "非成员读邀请队列",
        )
    }

    @Test
    fun `group play matrix`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val outsider = client.login("bob@example.com")
        val admin = client.login("elena@example.com")
        val chatId = seedGroup(listOf("u2", "u4"), name = "Group Play Matrix")
        client.promoteToAdmin(owner, chatId, "u4")

        client.expect(
            client.postJson("/api/chats/$chatId/polls", outsider, """{"question":"Q","options":["A","B"]}"""),
            HttpStatusCode.Forbidden,
            "非成员创建投票",
        )
        val memberPoll = client.createPoll(member, chatId)
        client.expect(
            client.postJson("/api/polls/$memberPoll/vote", outsider, """{"optionIndexes":[0]}"""),
            HttpStatusCode.BadRequest,
            "非成员投票",
        )
        client.expect(
            client.postJson("/api/polls/$memberPoll/vote", member, """{"optionIndexes":[0]}"""),
            HttpStatusCode.OK,
            "成员投票",
        )
        val adminPoll = client.createPoll(admin, chatId)
        client.expect(
            client.postJson("/api/polls/$adminPoll/close", member, "{}"),
            HttpStatusCode.Forbidden,
            "成员关闭他人投票",
        )
        client.expect(
            client.postJson("/api/polls/$adminPoll/close", admin, "{}"),
            HttpStatusCode.OK,
            "创建者关闭投票",
        )
        client.expect(
            client.getAuth("/api/chats/$chatId/polls", outsider),
            HttpStatusCode.Forbidden,
            "非成员读投票列表",
        )
        client.expect(
            client.getAuth("/api/chats/$chatId/polls", member),
            HttpStatusCode.OK,
            "成员读投票列表",
        )

        client.expect(
            client.postJson("/api/chats/$chatId/chains", outsider, """{"title":"T","topic":"x","maxEntries":10}"""),
            HttpStatusCode.Forbidden,
            "非成员创建接龙",
        )
        val chain = client.postJson(
            "/api/chats/$chatId/chains",
            member,
            """{"title":"T","topic":"x","maxEntries":10}""",
        )
        client.expect(chain, HttpStatusCode.OK, "成员创建接龙")
        val chainId = bodyJson(chain.bodyAsText()).string("id")!!
        client.expect(
            client.getAuth("/api/chats/$chatId/chains", outsider),
            HttpStatusCode.Forbidden,
            "非成员读接龙",
        )
        client.expect(
            client.getAuth("/api/chats/$chatId/chains", member),
            HttpStatusCode.OK,
            "成员读接龙",
        )
        client.expect(
            client.postJson("/api/chains/$chainId/entries", outsider, """{"content":"x"}"""),
            HttpStatusCode.Forbidden,
            "非成员参与接龙",
        )
        client.expect(
            client.postJson("/api/chains/$chainId/entries", member, """{"content":"x"}"""),
            HttpStatusCode.OK,
            "成员参与接龙",
        )

        client.expect(
            client.postJson("/api/chats/$chatId/checkins", outsider, "{}"),
            HttpStatusCode.Forbidden,
            "非成员签到",
        )
        client.expect(
            client.postJson("/api/chats/$chatId/checkins", member, "{}"),
            HttpStatusCode.OK,
            "成员签到",
        )
        // 打卡排行/我的打卡/投票同步：成员可读，非成员 403
        client.expect(
            client.getAuth("/api/chats/$chatId/checkins/rank", member),
            HttpStatusCode.OK,
            "成员读打卡排行",
        )
        client.expect(
            client.getAuth("/api/chats/$chatId/checkins/rank", outsider),
            HttpStatusCode.Forbidden,
            "非成员读打卡排行",
        )
        client.expect(
            client.getAuth("/api/chats/$chatId/checkins/me", outsider),
            HttpStatusCode.Forbidden,
            "非成员读我的打卡",
        )
        client.expect(
            client.getAuth("/api/chats/$chatId/polls/sync", member),
            HttpStatusCode.OK,
            "成员读投票同步",
        )
        client.expect(
            client.getAuth("/api/chats/$chatId/polls/sync", outsider),
            HttpStatusCode.Forbidden,
            "非成员读投票同步",
        )
        client.expect(
            client.getAuth("/api/chains/$chainId", outsider),
            HttpStatusCode.NotFound,
            "非成员读接龙详情",
        )
        client.expect(
            client.getAuth("/api/chains/$chainId", member),
            HttpStatusCode.OK,
            "成员读接龙详情",
        )
        val memberPollDetail = client.createPoll(member, chatId)
        client.expect(
            client.getAuth("/api/polls/$memberPollDetail", outsider),
            HttpStatusCode.NotFound,
            "非成员读投票详情",
        )
        client.expect(
            client.getAuth("/api/polls/$memberPollDetail", member),
            HttpStatusCode.OK,
            "成员读投票详情",
        )

        client.expect(
            client.postJson("/api/chats/$chatId/pk", outsider, """{"leftTitle":"L","rightTitle":"R"}"""),
            HttpStatusCode.Forbidden,
            "非成员创建 PK",
        )
        val pkId = client.createPk(admin, chatId)
        client.expect(
            client.getAuth("/api/pk/$pkId", outsider),
            HttpStatusCode.NotFound,
            "非成员读 PK",
        )
        client.expect(
            client.getAuth("/api/pk/$pkId", member),
            HttpStatusCode.OK,
            "成员读 PK",
        )
        client.expect(
            client.postJson("/api/pk/$pkId/vote", outsider, """{"choice":"left"}"""),
            HttpStatusCode.Forbidden,
            "非成员投 PK",
        )
        client.expect(
            client.postJson("/api/pk/$pkId/vote", member, """{"choice":"left"}"""),
            HttpStatusCode.OK,
            "成员投 PK",
        )
        client.expect(
            client.postJson("/api/pk/$pkId/close", member, "{}"),
            HttpStatusCode.Forbidden,
            "成员关闭他人 PK",
        )
        client.expect(
            client.postJson("/api/pk/$pkId/close", admin, "{}"),
            HttpStatusCode.OK,
            "创建者关闭 PK",
        )

        // 被禁言成员不得参与群玩法写入
        val muteGroup = seedGroup(listOf("u2", "u4"), name = "Muted Play")
        client.promoteToAdmin(owner, muteGroup, "u4")
        val until = System.currentTimeMillis() + 600_000
        client.expect(
            client.putJson("/api/chats/$muteGroup/members/u2/mute", admin, """{"mutedUntil":$until}"""),
            HttpStatusCode.OK,
            "管理员禁言成员",
        )
        client.expect(
            client.postJson("/api/chats/$muteGroup/checkins", member, "{}"),
            HttpStatusCode.Forbidden,
            "禁言成员签到",
        )
        client.expect(
            client.postJson("/api/chats/$muteGroup/polls", member, """{"question":"Q","options":["A","B"]}"""),
            HttpStatusCode.Forbidden,
            "禁言成员创建投票",
        )
        client.expect(
            client.postJson("/api/chats/$muteGroup/chains", member, """{"title":"T","topic":"x","maxEntries":10}"""),
            HttpStatusCode.Forbidden,
            "禁言成员创建接龙",
        )
        client.expect(
            client.postJson("/api/chats/$muteGroup/pk", member, """{"leftTitle":"L","rightTitle":"R"}"""),
            HttpStatusCode.Forbidden,
            "禁言成员创建 PK",
        )
    }

    @Test
    fun `attachment ownership matrix`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val outsider = client.login("bob@example.com")
        val chatId = seedGroup(listOf("u2"), name = "Attachment Matrix")

        val messageId = "m_${UUID.randomUUID().toString().replace("-", "")}"
        val sha = "a".repeat(64)
        val createBody = """{"chatId":"$chatId","messageId":"$messageId","cipherSha256":"$sha","cipherSize":32}"""
        client.expect(
            client.postJson("/api/attachment-uploads", outsider, createBody),
            HttpStatusCode.Forbidden,
            "非成员创建附件上传会话",
        )
        val created = client.postJson("/api/attachment-uploads", member, createBody)
        client.expect(created, HttpStatusCode.Created, "成员创建附件上传会话")
        val attachmentId = bodyJson(created.bodyAsText()).string("id")!!

        client.expect(
            client.getAuth("/api/attachment-uploads/$attachmentId", member),
            HttpStatusCode.OK,
            "上传者查询附件状态",
        )
        client.expect(
            client.getAuth("/api/attachment-uploads/$attachmentId", outsider),
            HttpStatusCode.NotFound,
            "他人查询附件状态",
        )
        client.expect(
            client.getAuth("/api/attachment-uploads/$attachmentId", owner),
            HttpStatusCode.NotFound,
            "群主查询他人附件状态",
        )
        client.expect(
            client.deleteAuth("/api/attachments/$attachmentId", outsider),
            HttpStatusCode.NotFound,
            "他人删除附件",
        )
        client.expect(
            client.deleteAuth("/api/attachments/$attachmentId", owner),
            HttpStatusCode.NotFound,
            "群主删除他人附件",
        )
        client.expect(
            client.getAuth("/api/attachments/$attachmentId", outsider),
            HttpStatusCode.NotFound,
            "非成员下载未提交附件",
        )
        client.expect(
            client.deleteAuth("/api/attachments/$attachmentId", member),
            HttpStatusCode.OK,
            "上传者删除附件",
        )
    }

    @Test
    fun `suspension write matrix`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val admin = client.login("elena@example.com")
        val chatId = seedGroup(listOf("u2", "u4"), name = "Suspension Matrix")
        client.promoteToAdmin(owner, chatId, "u4")
        suspendUser("u2")

        client.expect(
            client.putJson("/api/chats/$chatId/name", member, """{"groupName":"No"}"""),
            HttpStatusCode.Unauthorized,
            "封禁成员改名",
        )
        client.expect(
            client.postJson("/api/chats/$chatId/members", member, """{"participantIds":["u6"]}"""),
            HttpStatusCode.Unauthorized,
            "封禁成员加人",
        )
        client.expect(
            client.postJson("/api/chats/$chatId/invite-token", member, """{"expiresInSeconds":300,"maxUses":1}"""),
            HttpStatusCode.Unauthorized,
            "封禁成员签发邀请",
        )
        client.expect(
            client.postJson("/api/chats/$chatId/polls", member, """{"question":"Q","options":["A","B"]}"""),
            HttpStatusCode.Unauthorized,
            "封禁成员创建投票",
        )
        client.expect(
            client.postJson("/api/chats/$chatId/chains", member, """{"title":"T","topic":"x","maxEntries":10}"""),
            HttpStatusCode.Unauthorized,
            "封禁成员创建接龙",
        )
        client.expect(
            client.postJson("/api/chats/$chatId/checkins", member, "{}"),
            HttpStatusCode.Unauthorized,
            "封禁成员签到",
        )
        client.expect(
            client.postJson("/api/chats/$chatId/pk", member, """{"leftTitle":"L","rightTitle":"R"}"""),
            HttpStatusCode.Unauthorized,
            "封禁成员创建 PK",
        )
        val messageId = "m_${UUID.randomUUID().toString().replace("-", "")}"
        client.expect(
            client.postJson(
                "/api/attachment-uploads",
                member,
                """{"chatId":"$chatId","messageId":"$messageId","cipherSha256":"${"a".repeat(64)}","cipherSize":32}""",
            ),
            HttpStatusCode.Unauthorized,
            "封禁成员上传附件",
        )
    }

    @Test
    fun `message pin and audit role gates`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val outsider = client.login("bob@example.com")
        val admin = client.login("elena@example.com")
        val chatId = seedGroup(listOf("u2", "u4"), name = "Pin Matrix")
        client.promoteToAdmin(owner, chatId, "u4")

        client.expect(
            client.postJson("/api/chats/$chatId/messages/m_missing/pin", member, "{}"),
            HttpStatusCode.Forbidden,
            "普通成员置顶消息",
        )
        client.expect(
            client.postJson("/api/chats/$chatId/messages/m_missing/pin", outsider, "{}"),
            HttpStatusCode.Forbidden,
            "非成员置顶消息",
        )
        client.expect(
            client.postJson("/api/chats/$chatId/messages/m_missing/pin", admin, "{}"),
            HttpStatusCode.NotFound,
            "管理员置顶不存在的消息（通过权限门）",
        )
        client.expect(client.getAuth("/api/chats/$chatId/pins", member), HttpStatusCode.OK, "成员读置顶列表")
        client.expect(client.getAuth("/api/chats/$chatId/pins", outsider), HttpStatusCode.Forbidden, "非成员读置顶列表")

        // 非成员读审计日志；管理员/群主已由独立 RED→GREEN 用例覆盖
        client.expect(
            client.getAuth("/api/chats/$chatId/audit", member),
            HttpStatusCode.Forbidden,
            "普通成员读审计",
        )
        client.expect(
            client.getAuth("/api/chats/$chatId/audit", outsider),
            HttpStatusCode.Forbidden,
            "非成员读审计",
        )
        client.expect(client.get("/api/chats/$chatId/audit"), HttpStatusCode.Unauthorized, "匿名读审计")
        client.expect(
            client.getAuth("/api/chats/$chatId/audit", admin),
            HttpStatusCode.OK,
            "管理员读审计",
        )
        client.expect(
            client.getAuth("/api/chats/$chatId/sender-key-distributions", outsider),
            HttpStatusCode.Forbidden,
            "非成员读密钥分发状态",
        )
        client.expect(
            client.getAuth("/api/chats/$chatId/sender-key-distributions", member),
            HttpStatusCode.OK,
            "成员读密钥分发状态",
        )

        // 频道：订阅者（普通群成员）也不得读管理员审计；频道主可读
        val channelId = seedGroup(listOf("u2", "u4"), name = "Audit Channel", chatType = "CHANNEL")
        client.promoteToAdmin(owner, channelId, "u4")
        client.expect(
            client.getAuth("/api/chats/$channelId/audit", member),
            HttpStatusCode.Forbidden,
            "频道订阅者读审计",
        )
        client.expect(
            client.getAuth("/api/chats/$channelId/audit", admin),
            HttpStatusCode.OK,
            "频道管理员读审计",
        )
        client.expect(
            client.getAuth("/api/chats/$channelId/audit", outsider),
            HttpStatusCode.Forbidden,
            "频道非成员读审计",
        )

        client.expect(
            client.getAuth("/api/chats/$chatId", member),
            HttpStatusCode.OK,
            "矩阵收尾：成员仍可读会话",
        )
        assertNotNull(admin)
    }

    @Test
    fun `messaging v2 snapshot send matrix`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val outsider = client.login("bob@example.com")
        val chatId = seedGroup(listOf("u2"), name = "V2 Matrix")
        bindDevices("u1", "u2", "u3")

        val revision = transaction {
            Chats.selectAll().where { Chats.id eq chatId }.single()[Chats.memberRevision]
        }
        client.expect(
            client.getAuth("/api/v2/conversations/$chatId/snapshot", member),
            HttpStatusCode.OK,
            "成员读 v2 快照",
        )
        client.expect(
            client.getAuth("/api/v2/conversations/$chatId/snapshot", outsider),
            HttpStatusCode.Forbidden,
            "非成员读 v2 快照",
        )
        client.expect(
            client.get("/api/v2/conversations/$chatId/snapshot"),
            HttpStatusCode.Unauthorized,
            "匿名读 v2 快照",
        )

        fun sendBody(messageId: String, targetUser: String, targetDevice: Int): String =
            """{"id":"$messageId","conversationId":"$chatId","kind":"DATA","clientTimestamp":${System.currentTimeMillis()},"groupRevision":$revision,"attachmentIds":[],"envelopes":[{"recipientUserId":"$targetUser","recipientDeviceId":$targetDevice,"ciphertextType":"SIGNAL","ciphertext":"CIPHERTEXT"}]}"""

        val memberMessageId = "m_${UUID.randomUUID().toString().replace("-", "")}"
        client.expect(
            client.postJson("/api/v2/messages", member, sendBody(memberMessageId, "u1", 1)),
            HttpStatusCode.Accepted,
            "成员向群发送 v2 消息",
        )
        val outsiderMessageId = "m_${UUID.randomUUID().toString().replace("-", "")}"
        client.expect(
            client.postJson("/api/v2/messages", outsider, sendBody(outsiderMessageId, "u1", 1)),
            HttpStatusCode.Forbidden,
            "非成员向群发送 v2 消息",
        )

        val channelAdmin = client.login("elena@example.com")
        bindDevices("u4")
        val channelId = seedGroup(listOf("u2", "u4"), name = "V2 Channel", chatType = "CHANNEL")
        client.promoteToAdmin(owner, channelId, "u4")
        fun currentChannelRevision(): Long = transaction {
            Chats.selectAll().where { Chats.id eq channelId }.single()[Chats.memberRevision]
        }
        fun channelBody(
            messageId: String,
            targetUsers: List<String>,
            revision: Long = currentChannelRevision(),
        ): String {
            val envelopes = targetUsers.joinToString(",") { targetUser ->
                """{"recipientUserId":"$targetUser","recipientDeviceId":1,"ciphertextType":"SIGNAL","ciphertext":"CIPHERTEXT"}"""
            }
            return """{"id":"$messageId","conversationId":"$channelId","kind":"DATA","clientTimestamp":${System.currentTimeMillis()},"groupRevision":$revision,"attachmentIds":[],"envelopes":[$envelopes]}"""
        }
        val staleRevisionBeforeDemote = currentChannelRevision()

        val subscriberDenied = client.postJson(
            "/api/v2/messages",
            member,
            channelBody("m_${UUID.randomUUID().toString().replace("-", "")}", listOf("u1", "u4")),
        )
        client.expect(subscriberDenied, HttpStatusCode.Forbidden, "频道订阅者发送广播消息")
        assertEquals("CHANNEL_READ_ONLY", bodyJson(subscriberDenied.bodyAsText()).code())
        client.expect(
            client.postJson(
                "/api/v2/messages",
                owner,
                channelBody("m_${UUID.randomUUID().toString().replace("-", "")}", listOf("u2", "u4")),
            ),
            HttpStatusCode.Accepted,
            "频道主发送广播消息",
        )
        client.expect(
            client.postJson(
                "/api/v2/messages",
                channelAdmin,
                channelBody("m_${UUID.randomUUID().toString().replace("-", "")}", listOf("u1", "u2")),
            ),
            HttpStatusCode.Accepted,
            "频道管理员发送广播消息",
        )
        client.expect(
            client.postJson(
                "/api/v2/messages",
                channelAdmin,
                channelBody("m_${UUID.randomUUID().toString().replace("-", "")}", listOf("u1")),
            ),
            HttpStatusCode.Conflict,
            "频道管理员缺少收件设备信封仍被拒绝",
        )
        client.expect(
            client.putJson("/api/chats/$channelId/members/u4/role", owner, """{"role":"MEMBER"}"""),
            HttpStatusCode.OK,
            "频道主降级管理员",
        )
        val demotedDenied = client.postJson(
            "/api/v2/messages",
            channelAdmin,
            channelBody(
                "m_${UUID.randomUUID().toString().replace("-", "")}",
                listOf("u1", "u2"),
                revision = staleRevisionBeforeDemote,
            ),
        )
        client.expect(demotedDenied, HttpStatusCode.Forbidden, "降级后原频道管理员不得发送广播消息")
        assertEquals("CHANNEL_READ_ONLY", bodyJson(demotedDenied.bodyAsText()).code())

        // 群内被禁言成员不得发送 DATA（v2 准入层）
        val until = System.currentTimeMillis() + 600_000
        val adminChat = seedGroup(listOf("u2", "u4"), name = "V2 Mute")
        client.promoteToAdmin(owner, adminChat, "u4")
        client.expect(
            client.putJson("/api/chats/$adminChat/members/u2/mute", owner, """{"mutedUntil":$until}"""),
            HttpStatusCode.OK,
            "群主禁言成员（v2）",
        )
        val mutedRevision = transaction {
            Chats.selectAll().where { Chats.id eq adminChat }.single()[Chats.memberRevision]
        }
        val mutedBody =
            """{"id":"m_${UUID.randomUUID().toString().replace("-", "")}","conversationId":"$adminChat","kind":"DATA","clientTimestamp":${System.currentTimeMillis()},"groupRevision":$mutedRevision,"attachmentIds":[],"envelopes":[{"recipientUserId":"u1","recipientDeviceId":1,"ciphertextType":"SIGNAL","ciphertext":"CIPHERTEXT"}]}"""
        client.expect(
            client.postJson("/api/v2/messages", member, mutedBody),
            HttpStatusCode.Forbidden,
            "禁言成员发送 v2 消息",
        )
    }

    @Test
    fun `dissolve owner only confirmation and cascade matrix`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val outsider = client.login("bob@example.com")
        val admin = client.login("elena@example.com")
        val chatId = seedGroup(listOf("u2", "u4"), name = "Dissolve Matrix")
        client.promoteToAdmin(owner, chatId, "u4")

        // 二次确认：缺 body / confirm=false 都被 400 拒绝，群保持原状
        val noBody = client.post("/api/chats/$chatId/dissolve") {
            header(HttpHeaders.Authorization, bearer(owner))
        }
        client.expect(noBody, HttpStatusCode.BadRequest, "解散缺确认 body")
        assertEquals("GROUP_DISSOLVE_CONFIRMATION_REQUIRED", bodyJson(noBody.bodyAsText()).code())
        val falseConfirm = client.postJson("/api/chats/$chatId/dissolve", owner, """{"confirm":false}""")
        client.expect(falseConfirm, HttpStatusCode.BadRequest, "解散 confirm=false")
        assertEquals("GROUP_DISSOLVE_CONFIRMATION_REQUIRED", bodyJson(falseConfirm.bodyAsText()).code())
        client.expect(client.getAuth("/api/chats/$chatId", owner), HttpStatusCode.OK, "未确认解散后群仍在")

        // 权限：成员 / 管理员 / 非成员都不得解散
        val memberAttempt = client.postJson("/api/chats/$chatId/dissolve", member, """{"confirm":true}""")
        client.expect(memberAttempt, HttpStatusCode.Forbidden, "普通成员解散")
        assertEquals("GROUP_PERMISSION_DENIED", bodyJson(memberAttempt.bodyAsText()).code())
        val adminAttempt = client.postJson("/api/chats/$chatId/dissolve", admin, """{"confirm":true}""")
        client.expect(adminAttempt, HttpStatusCode.Forbidden, "管理员解散")
        assertEquals("GROUP_PERMISSION_DENIED", bodyJson(adminAttempt.bodyAsText()).code())
        val outsiderAttempt = client.postJson("/api/chats/$chatId/dissolve", outsider, """{"confirm":true}""")
        client.expect(outsiderAttempt, HttpStatusCode.Forbidden, "非成员解散")
        assertEquals("GROUP_ACTOR_NOT_MEMBER", bodyJson(outsiderAttempt.bodyAsText()).code())
        client.expect(client.postJson("/api/chats/$chatId/dissolve", owner, "{}"), HttpStatusCode.BadRequest, "群主空 body")

        // 封禁群主：JWT 仍在但认证层 401，解散不得生效
        val suspendedGroup = seedGroup(listOf("u2"), name = "Suspended Dissolve")
        suspendUser("u1")
        client.expect(
            client.postJson("/api/chats/$suspendedGroup/dissolve", owner, """{"confirm":true}"""),
            HttpStatusCode.Unauthorized,
            "封禁群主解散",
        )
        transaction {
            Users.update({ Users.id eq "u1" }) { it[suspendedUntil] = 0L }
        }
        client.expect(client.getAuth("/api/chats/$suspendedGroup", owner), HttpStatusCode.OK, "封禁解除后群仍在")

        // 直聊不是群，不能解散
        val direct = com.maodouchat.server.repository.ConversationCreationRepository().create(listOf("u1", "u2"))
        val directAttempt = client.postJson("/api/chats/${direct.id}/dissolve", owner, """{"confirm":true}""")
        client.expect(directAttempt, HttpStatusCode.NotFound, "直聊解散")
        assertEquals("GROUP_NOT_FOUND", bodyJson(directAttempt.bodyAsText()).code())

        // 群主解散：200，随后群主/成员/管理员均不可见，会话列表不再返回
        val dissolved = client.postJson("/api/chats/$chatId/dissolve", owner, """{"confirm":true}""")
        client.expect(dissolved, HttpStatusCode.OK, "群主解散")
        assertEquals("dissolved", bodyJson(dissolved.bodyAsText()).string("status"))
        client.expect(client.getAuth("/api/chats/$chatId", owner), HttpStatusCode.NotFound, "解散后群主读会话")
        client.expect(client.getAuth("/api/chats/$chatId", member), HttpStatusCode.NotFound, "解散后成员读会话")
        client.expect(client.getAuth("/api/chats/$chatId", admin), HttpStatusCode.NotFound, "解散后管理员读会话")
        val ownerList = bodyArray(client.getAuth("/api/chats", owner).bodyAsText()).map { it.jsonObject }
        assertTrue(ownerList.none { it.string("id") == chatId }, "解散后群主会话列表仍含该群")
        val auditAfter = client.getAuth("/api/chats/$chatId/audit", owner)
        // 审计路由先校验参与者；群已删除 → 403（仍是否决访问，不泄露残留审计）
        client.expect(auditAfter, HttpStatusCode.Forbidden, "解散后审计不可读")

        // 级联删除：成员、审计、会话行本身全部清空
        transaction {
            assertEquals(
                0L,
                ChatParticipants.selectAll().where { ChatParticipants.chatId eq chatId }.count(),
                "解散后参与者未清空",
            )
            assertEquals(
                0L,
                GroupAuditLogs.selectAll().where { GroupAuditLogs.chatId eq chatId }.count(),
                "解散后审计未清空",
            )
            assertEquals(
                0L,
                Chats.selectAll().where { Chats.id eq chatId }.count(),
                "解散后会话行未删除",
            )
        }

        // 重复解散：404，不泄露旧群
        client.expect(
            client.postJson("/api/chats/$chatId/dissolve", owner, """{"confirm":true}"""),
            HttpStatusCode.NotFound,
            "重复解散",
        )
        // 另一个群不受影响
        val keep = seedGroup(listOf("u2"), name = "Keep Matrix")
        client.expect(client.getAuth("/api/chats/$keep", member), HttpStatusCode.OK, "解散不影响其他群")
    }

    @Test
    fun `member limit owner admin and range matrix`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val outsider = client.login("bob@example.com")
        val admin = client.login("elena@example.com")
        val chatId = seedGroup(listOf("u2", "u4"), name = "Member Limit Matrix")
        client.promoteToAdmin(owner, chatId, "u4")

        // 普通成员 / 非成员不得改上限
        val memberAttempt = client.putJson("/api/chats/$chatId/member-limit", member, """{"memberLimit":3}""")
        client.expect(memberAttempt, HttpStatusCode.Forbidden, "普通成员改上限")
        assertEquals("GROUP_PERMISSION_DENIED", bodyJson(memberAttempt.bodyAsText()).code())
        val outsiderAttempt = client.putJson("/api/chats/$chatId/member-limit", outsider, """{"memberLimit":3}""")
        client.expect(outsiderAttempt, HttpStatusCode.Forbidden, "非成员改上限")
        assertEquals("GROUP_ACTOR_NOT_MEMBER", bodyJson(outsiderAttempt.bodyAsText()).code())

        // 边界：0 / 负数 / 1 / 201（全局默认 200）/ 500 硬上限之上全部 400
        listOf(0, -1, 1, 201, 501).forEach { limit ->
            val rejected = client.putJson("/api/chats/$chatId/member-limit", owner, """{"memberLimit":$limit}""")
            client.expect(rejected, HttpStatusCode.BadRequest, "非法上限 $limit")
            assertEquals("GROUP_MEMBER_LIMIT_INVALID", bodyJson(rejected.bodyAsText()).code(), "非法上限 $limit code")
        }
        val maxInvalid = client.putJson("/api/chats/$chatId/member-limit", owner, """{"memberLimit":200}""")
        client.expect(maxInvalid, HttpStatusCode.OK, "上限取全局默认 200")

        // 管理员与群主都可改；响应带 memberLimit
        val adminUpdate = client.putJson("/api/chats/$chatId/member-limit", admin, """{"memberLimit":3}""")
        client.expect(adminUpdate, HttpStatusCode.OK, "管理员改上限")
        assertEquals("3", bodyJson(adminUpdate.bodyAsText()).string("memberLimit"))
        val ownerUpdate = client.putJson("/api/chats/$chatId/member-limit", owner, """{"memberLimit":4}""")
        client.expect(ownerUpdate, HttpStatusCode.OK, "群主改上限")
        assertEquals("4", bodyJson(ownerUpdate.bodyAsText()).string("memberLimit"))

        // 直聊没有群上限
        val direct = com.maodouchat.server.repository.ConversationCreationRepository().create(listOf("u1", "u2"))
        val directLimit = client.putJson("/api/chats/${direct.id}/member-limit", owner, """{"memberLimit":3}""")
        client.expect(directLimit, HttpStatusCode.NotFound, "直聊改上限")
        assertEquals("GROUP_NOT_FOUND", bodyJson(directLimit.bodyAsText()).code())

        // 封禁管理员：认证层 401
        suspendUser("u4")
        client.expect(
            client.putJson("/api/chats/$chatId/member-limit", admin, """{"memberLimit":5}"""),
            HttpStatusCode.Unauthorized,
            "封禁管理员改上限",
        )
        transaction {
            Users.update({ Users.id eq "u4" }) { it[suspendedUntil] = 0L }
        }

        // 上限封顶运行时生效：2 人群（u1+u2）设上限 2，加第三人 409；邀请 token 入群同样 409
        val capGroup = seedGroup(listOf("u2"), name = "Cap Matrix")
        client.expect(
            client.putJson("/api/chats/$capGroup/member-limit", owner, """{"memberLimit":2}"""),
            HttpStatusCode.OK,
            "群主设上限 2",
        )
        val addThird = client.postJson("/api/chats/$capGroup/members", owner, """{"participantIds":["u6"]}""")
        client.expect(addThird, HttpStatusCode.Conflict, "达到上限后加人")
        assertEquals("GROUP_MEMBER_LIMIT_EXCEEDED", bodyJson(addThird.bodyAsText()).code())
        val tokenIssue = client.postJson(
            "/api/chats/$capGroup/invite-token",
            owner,
            """{"expiresInSeconds":600,"maxUses":10}""",
        )
        client.expect(tokenIssue, HttpStatusCode.OK, "上限群签发邀请")
        val inviteToken = bodyJson(tokenIssue.bodyAsText()).string("token")!!
        val joinAtCap = client.postJson("/api/chats/join-by-invite", outsider, """{"token":"$inviteToken"}""")
        client.expect(joinAtCap, HttpStatusCode.Conflict, "达到上限后凭邀请入群")
        assertEquals("GROUP_MEMBER_LIMIT_EXCEEDED", bodyJson(joinAtCap.bodyAsText()).code())
    }

    @Test
    fun `committed attachment download and direct upload matrix`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val member = client.login("alice@example.com")
        val outsider = client.login("bob@example.com")
        val chatId = seedGroup(listOf("u2"), name = "Committed Attachment Matrix")

        val ciphertext = "opaque-ciphertext-with-gcm-tag-for-authz-matrix"
        val cipherHash = MessageDigest.getInstance("SHA-256")
            .digest(ciphertext.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val messageId = "m_${UUID.randomUUID().toString().replace("-", "")}"

        // 非成员不能直传附件（即使 chatId 合法）
        val outsiderUpload = client.post("/api/attachments?chatId=$chatId&messageId=${UUID.randomUUID()}") {
            header(HttpHeaders.Authorization, bearer(outsider))
            header("X-Content-SHA256", cipherHash)
            contentType(ContentType.Application.OctetStream)
            setBody(ciphertext.toByteArray())
        }
        client.expect(outsiderUpload, HttpStatusCode.Forbidden, "非成员直传附件")
        // 匿名直传：认证层 401
        val anonymousUpload = client.post("/api/attachments?chatId=$chatId&messageId=${UUID.randomUUID()}") {
            header("X-Content-SHA256", cipherHash)
            contentType(ContentType.Application.OctetStream)
            setBody(ciphertext.toByteArray())
        }
        client.expect(anonymousUpload, HttpStatusCode.Unauthorized, "匿名直传附件")

        // 成员直传成功，随后提交为 v2 消息附件
        val upload = client.post("/api/attachments?chatId=$chatId&messageId=$messageId") {
            header(HttpHeaders.Authorization, bearer(member))
            header("X-Content-SHA256", cipherHash)
            contentType(ContentType.Application.OctetStream)
            setBody(ciphertext.toByteArray())
        }
        client.expect(upload, HttpStatusCode.Created, "成员直传附件")
        val attachmentId = bodyJson(upload.bodyAsText()).string("id")!!
        transaction {
            insertMessagingV2MessageFixture(
                messageId = messageId,
                conversationId = chatId,
                senderUserId = "u2",
                timestamp = System.currentTimeMillis(),
            )
            EncryptedAttachments.update({ EncryptedAttachments.id eq attachmentId }) {
                it[status] = "COMMITTED"
                it[expiresAt] = null
            }
        }

        // 已提交附件：群主/上传成员可下载，非成员 403；哈希头一致
        val ownerDownload = client.getAuth("/api/attachments/$attachmentId", owner)
        client.expect(ownerDownload, HttpStatusCode.OK, "群主下载已提交附件")
        assertEquals(cipherHash, ownerDownload.headers["X-Content-SHA256"])
        assertEquals(ciphertext, ownerDownload.bodyAsText())
        val memberDownload = client.getAuth("/api/attachments/$attachmentId", member)
        client.expect(memberDownload, HttpStatusCode.OK, "成员下载已提交附件")
        assertEquals(ciphertext, memberDownload.bodyAsText())
        client.expect(
            client.getAuth("/api/attachments/$attachmentId", outsider),
            HttpStatusCode.Forbidden,
            "非成员下载已提交附件",
        )
        client.expect(
            client.get("/api/attachments/$attachmentId"),
            HttpStatusCode.Unauthorized,
            "匿名下载已提交附件",
        )

        // 已提交附件不可走“待确认删除”：群主/非成员/上传者都 404（仅用于未提交会话）
        client.expect(
            client.deleteAuth("/api/attachments/$attachmentId", member),
            HttpStatusCode.NotFound,
            "上传者删除已提交附件",
        )
        client.expect(
            client.deleteAuth("/api/attachments/$attachmentId", outsider),
            HttpStatusCode.NotFound,
            "非成员删除已提交附件",
        )
        BlobStore.delete(attachmentId)
    }
}
