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
 * 只有服务端真的持有数据的工具才在这里落地；草稿、本地待办、通知中心、星标、
 * 消息正文（E2E 密文，服务端解不开）都在客户端本地，这里返回明确的
 * `Error: tool ... is local-only`，绝不编造结果。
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
            "get_contacts", "list_friends" -> listFriends(userId, arguments)
            "search_users" -> searchUsers(arguments, userId)
            "list_friend_requests" -> listFriendRequests(userId, arguments)
            "list_blocked_users" -> listBlockedUsers(userId)
            "list_posts" -> listPosts(userId, arguments)
            "get_post" -> getPost(userId, arguments)
            "list_post_comments" -> listPostComments(userId, arguments)
            else -> "Error: tool $name is local-only and cannot be served over /v1/mcp"
        }

    private suspend fun getMe(userId: String): String {
        val user = userRepo.getById(userId) ?: return AiMcpHostPolicy.noResult()
        return buildJsonObject {
            put("id", user.id)
            put("name", user.name)
            put("status", user.status)
        }.toString()
    }

    private suspend fun listChats(userId: String, arguments: JsonObject): String {
        val query = arguments.string("query")?.trim().orEmpty().lowercase()
        val rows = conversationRepo.listForUser(userId)
            .asSequence()
            .filter { query.isEmpty() || it.lastMessage.lowercase().contains(query) }
            .take(MAX_CHAT_ROWS)
            .map { chat ->
                buildJsonObject {
                    put("id", chat.id)
                    put("isGroup", chat.isGroup)
                    put("groupName", chat.groupName.orEmpty())
                    put("lastMessage", chat.lastMessage.take(MAX_PREVIEW_CHARS))
                    put("unreadCount", chat.unreadCount)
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
            put("groupName", chat.groupName.orEmpty())
            put("memberRevision", chat.memberRevision)
            put("participants", JsonArray(chat.participants.map { JsonPrimitive(it.id) }))
        }.toString()
    }

    private suspend fun listFriends(userId: String, arguments: JsonObject): String {
        val query = arguments.string("query")?.trim().orEmpty().lowercase()
        val rows = friendRepo.listFriends(userId)
            .asSequence()
            .filter { query.isEmpty() || it.name.lowercase().contains(query) }
            .take(MAX_CONTACT_ROWS)
            .map { user ->
                buildJsonObject {
                    put("id", user.id)
                    put("name", user.name)
                }
            }
            .toList()
        return JsonArray(rows).toString()
    }

    private suspend fun searchUsers(arguments: JsonObject, userId: String): String {
        val query = arguments.string("query") ?: return AiMcpHostPolicy.missingArgument("query")
        val limit = arguments.int("limit") ?: DEFAULT_SEARCH_LIMIT
        val rows = userRepo.searchUsers(query, excludeUserId = userId, limit = limit, viewerId = userId)
            .map { user ->
                buildJsonObject {
                    put("id", user.id)
                    put("name", user.name)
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
        val rows = requests.map { request ->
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
            userRepo.getBlockedUsers(userId).forEach { add(JsonPrimitive(it)) }
        }.toString()

    private suspend fun listPosts(userId: String, arguments: JsonObject): String {
        val limit = (arguments.int("limit") ?: DEFAULT_FEED_LIMIT).coerceIn(1, MAX_FEED_LIMIT)
        val rows = postRepo.getFeed(userId, limit = limit).map { post ->
            buildJsonObject {
                put("id", post.id)
                put("content", post.content.take(MAX_PREVIEW_CHARS))
                put("likeCount", post.likeCount)
                put("commentCount", post.commentCount)
            }
        }
        return JsonArray(rows).toString()
    }

    private suspend fun getPost(userId: String, arguments: JsonObject): String {
        val postId = arguments.string("postId") ?: return AiMcpHostPolicy.missingArgument("postId")
        val post = postRepo.getPostById(postId, userId) ?: return AiMcpHostPolicy.noResult()
        return buildJsonObject {
            put("id", post.id)
            put("content", post.content.take(MAX_PREVIEW_CHARS))
            put("likeCount", post.likeCount)
            put("commentCount", post.commentCount)
        }.toString()
    }

    private suspend fun listPostComments(userId: String, arguments: JsonObject): String {
        val postId = arguments.string("postId") ?: return AiMcpHostPolicy.missingArgument("postId")
        val limit = (arguments.int("limit") ?: DEFAULT_COMMENT_LIMIT).coerceIn(1, MAX_FEED_LIMIT)
        val comments = postRepo.getComments(postId, userId, limit = limit)
            ?: return AiMcpHostPolicy.noResult()
        val rows = comments.map { comment ->
            buildJsonObject {
                put("id", comment.id)
                put("authorId", comment.author.id)
                put("content", comment.content.take(MAX_PREVIEW_CHARS))
            }
        }
        return JsonArray(rows).toString()
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

    companion object {
        const val MAX_CHAT_ROWS: Int = 40
        const val MAX_CONTACT_ROWS: Int = 100
        const val MAX_FEED_LIMIT: Int = 40
        const val DEFAULT_SEARCH_LIMIT: Int = 20
        const val DEFAULT_FEED_LIMIT: Int = 20
        const val DEFAULT_COMMENT_LIMIT: Int = 50
        const val MAX_PREVIEW_CHARS: Int = 200
    }
}
