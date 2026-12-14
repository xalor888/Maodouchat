package com.maodouchat.server.service

import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.repository.FriendRepository
import com.maodouchat.server.repository.PostRepository
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.getBlockedUsers
import com.maodouchat.server.repository.getForParticipant
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.listForUser
import com.maodouchat.server.repository.listFriends
import com.maodouchat.server.repository.listIncoming
import com.maodouchat.server.repository.listOutgoing
import com.maodouchat.server.repository.searchUsers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 只读工具的服务端实现。
 *
 * 这里只落地服务端真的持有数据的工具；草稿、本地待办、通知中心、星标、消息正文
 * （E2E 密文，服务端解不开）都在客户端本地，不在对外 MCP 清单里，也不会被这个执行器
 * 返回伪造结果。
 */
class AiMcpReadExecutor(
    private val userRepo: UserRepository,
    private val postRepo: PostRepository,
    private val conversationRepo: ConversationQueryRepository = ConversationQueryRepository(),
    private val friendRepo: FriendRepository = FriendRepository(),
) : AiMcpExecutor {

    override suspend fun executeRead(name: String, arguments: JsonObject, userId: String): String =
        when (name) {
            "get_me" -> getMe(userId)
            "list_chats" -> listChats(userId, arguments)
            "get_chat" -> getChat(userId, arguments)
            "list_friends" -> listFriends(userId, arguments)
            "search_users" -> searchUsers(arguments, userId)
            "list_friend_requests" -> listFriendRequests(userId, arguments)
            "list_blocked_users" -> listBlockedUsers(userId)
            "list_posts" -> listPosts(userId, arguments)
            "get_post" -> getPost(userId, arguments)
            "list_post_comments" -> listPostComments(userId, arguments)
            else -> AiMcpHostPolicy.unknownTool(name)
        }

    private suspend fun getMe(userId: String): String {
        val user = userRepo.getById(userId) ?: return AiMcpHostPolicy.noResult()
        return buildJsonObject {
            put("id", user.id)
            put("name", user.name)
            put("username", user.username.orEmpty())
            put("status", user.status)
        }.toString()
    }

    private suspend fun listChats(userId: String, arguments: JsonObject): String {
        val query = arguments.string("query")?.trim().orEmpty().lowercase()
        val rows = conversationRepo.listForUser(userId)
            .asSequence()
            .filter { chat ->
                query.isEmpty() ||
                    chat.id.lowercase().contains(query) ||
                    chat.groupName.orEmpty().lowercase().contains(query)
            }
            .take(MAX_CHAT_ROWS)
            .map { chat ->
                buildJsonObject {
                    put("id", chat.id)
                    put("isGroup", chat.isGroup)
                    put("chatType", chat.chatType)
                    put("groupName", chat.groupName.orEmpty())
                    put("memberRevision", chat.memberRevision)
                    put("lastMessageTime", chat.lastMessageTime)
                    put("unreadCount", chat.unreadCount)
                    put("pinned", chat.pinnedAt > 0)
                    put("muted", chat.notificationsMuted)
                    put("archived", chat.archived)
                }
            }
            .toList()
        return JsonArray(rows).toString()
    }

    private suspend fun getChat(userId: String, arguments: JsonObject): String {
        val chatId = arguments.string("chatId") ?: return AiMcpHostPolicy.missingArgument("chatId")
        val chat = conversationRepo.getForParticipant(chatId, userId) ?: return AiMcpHostPolicy.noResult()
        return buildJsonObject {
            put("id", chat.id)
            put("isGroup", chat.isGroup)
            put("chatType", chat.chatType)
            put("groupName", chat.groupName.orEmpty())
            put("memberRevision", chat.memberRevision)
            put("disappearingMessageSeconds", chat.disappearingMessageSeconds)
            put("participants", JsonArray(chat.participants.map { JsonPrimitive(it.id) }))
        }.toString()
    }

    private suspend fun listFriends(userId: String, arguments: JsonObject): String {
        val query = arguments.string("query")?.trim().orEmpty().lowercase()
        val rows = friendRepo.listFriends(userId)
            .asSequence()
            .filter { user ->
                query.isEmpty() ||
                    user.id.lowercase().contains(query) ||
                    user.name.lowercase().contains(query)
            }
            .take(MAX_CONTACT_ROWS)
            .map { user ->
                buildJsonObject {
                    put("id", user.id)
                    put("name", user.name)
                    put("status", user.status)
                }
            }
            .toList()
        return JsonArray(rows).toString()
    }

    private suspend fun searchUsers(arguments: JsonObject, userId: String): String {
        val query = arguments.string("query") ?: return AiMcpHostPolicy.missingArgument("query")
        val limit = (arguments.int("limit") ?: DEFAULT_SEARCH_LIMIT).coerceIn(1, MAX_SEARCH_LIMIT)
        val rows = userRepo.searchUsers(query, excludeUserId = userId, limit = limit, viewerId = userId)
            .map { user ->
                buildJsonObject {
                    put("id", user.id)
                    put("name", user.name)
                    put("status", user.status)
                }
            }
        return JsonArray(rows).toString()
    }

    private suspend fun listFriendRequests(userId: String, arguments: JsonObject): String {
        val direction = arguments.string("direction") ?: "incoming"
        val requests = when (direction) {
            "outgoing" -> friendRepo.listOutgoing(userId)
            else -> friendRepo.listIncoming(userId)
        }
        val rows = requests.take(MAX_CONTACT_ROWS).map { request ->
            buildJsonObject {
                put("id", request.id)
                put("fromUserId", request.fromUser.id)
                put("toUserId", request.toUser.id)
                put("status", request.status)
            }
        }
        return JsonArray(rows).toString()
    }

    private suspend fun listBlockedUsers(userId: String): String =
        buildJsonArray {
            userRepo.getBlockedUsers(userId).take(MAX_CONTACT_ROWS).forEach { add(JsonPrimitive(it)) }
        }.toString()

    private suspend fun listPosts(userId: String, arguments: JsonObject): String {
        val limit = (arguments.int("limit") ?: DEFAULT_FEED_LIMIT).coerceIn(1, MAX_FEED_LIMIT)
        val rows = postRepo.getFeed(userId, limit = limit).map { post -> post.toJson() }
        return JsonArray(rows).toString()
    }

    private suspend fun getPost(userId: String, arguments: JsonObject): String {
        val postId = arguments.string("postId") ?: return AiMcpHostPolicy.missingArgument("postId")
        val post = postRepo.getPostById(postId, userId) ?: return AiMcpHostPolicy.noResult()
        return post.toJson().toString()
    }

    private suspend fun listPostComments(userId: String, arguments: JsonObject): String {
        val postId = arguments.string("postId") ?: return AiMcpHostPolicy.missingArgument("postId")
        val limit = (arguments.int("limit") ?: DEFAULT_COMMENT_LIMIT).coerceIn(1, MAX_FEED_LIMIT)
        val comments = postRepo.getComments(postId, userId, limit = limit)
            ?: return AiMcpHostPolicy.noResult()
        val rows = comments.map { comment ->
            buildJsonObject {
                put("id", comment.id)
                put("postId", comment.postId)
                put("authorId", comment.author.id)
                put("authorName", comment.author.name)
                put("content", comment.content.take(MAX_PREVIEW_CHARS))
                put("createdAt", comment.createdAt)
                put("parentId", comment.parentId.orEmpty())
            }
        }
        return JsonArray(rows).toString()
    }

    private fun com.maodouchat.server.model.PostResponse.toJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("authorId", author.id)
        put("authorName", author.name)
        put("content", content.take(MAX_PREVIEW_CHARS))
        put("visibility", visibility)
        put("createdAt", createdAt)
        put("likeCount", likeCount)
        put("commentCount", commentCount)
        put("isMine", isMine)
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull()

    companion object {
        val SUPPORTED_TOOL_NAMES: Set<String> = setOf(
            "get_me",
            "list_chats",
            "get_chat",
            "list_friends",
            "search_users",
            "list_friend_requests",
            "list_blocked_users",
            "list_posts",
            "get_post",
            "list_post_comments",
        )

        const val MAX_CHAT_ROWS: Int = 40
        const val MAX_CONTACT_ROWS: Int = 100
        const val MAX_FEED_LIMIT: Int = 40
        const val MAX_SEARCH_LIMIT: Int = 50
        const val DEFAULT_SEARCH_LIMIT: Int = 20
        const val DEFAULT_FEED_LIMIT: Int = 20
        const val DEFAULT_COMMENT_LIMIT: Int = 30
        const val MAX_PREVIEW_CHARS: Int = 200
    }
}
