package com.maodouchat.server.service

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 对外 MCP 工具面：只暴露服务端真正持有数据、且当前账号有权读取的只读工具。
 *
 * 与 [aiMcpTools]（:domain:messaging 的完整 53 工具目录）分开：
 * - 本地工具（草稿、通知、星标、消息正文等）服务端没有明文数据，不在对外清单里；
 * - 写/发工具需要 App 内一次性审批，HTTP 入口没有审批上下文，也不暴露。
 *
 * 名称保持与 App 内工具目录一致，方便同一个客户端在两处复用工具名。
 */
object AiMcpScopes {
    const val PROFILE_READ: String = "mcp:read:profile"
    const val CHATS_READ: String = "mcp:read:chats"
    const val CONTACTS_READ: String = "mcp:read:contacts"
    const val POSTS_READ: String = "mcp:read:posts"

    /** 授予全部只读工具（不含任何写能力）。 */
    const val READ_ALL: String = "mcp:read:*"

    /** 全局通配：当前放行全部只读工具；写工具仍不存在。 */
    const val ALL: String = "mcp:*"

    /** 没有 `scope` claim 的既有 access token 默认拥有全部只读权限，避免破坏现有客户端。 */
    val DEFAULT_READ: Set<String> = setOf(PROFILE_READ, CHATS_READ, CONTACTS_READ, POSTS_READ)
}

/**
 * 工具级 scope 闸门。
 *
 * `initialize` 只校验 Bearer token；`tools/list` 按这里过滤，`tools/call` 再验一次，
 * 因此即使客户端拿旧列表调用，也不会绕过 scope。
 */
object AiMcpReadScopeGate {
    fun effectiveScopes(claim: Set<String>?): Set<String> = claim ?: AiMcpScopes.DEFAULT_READ

    fun allows(granted: Set<String>, required: String): Boolean =
        required in granted || AiMcpScopes.READ_ALL in granted || AiMcpScopes.ALL in granted

    fun visibleTools(tools: List<AiMcpExternalTool>, granted: Set<String>): List<AiMcpExternalTool> =
        tools.filter { allows(granted, it.requiredScope) }
}

data class AiMcpExternalTool(
    val name: String,
    val title: String,
    val description: String,
    val requiredScope: String,
    val inputSchema: JsonObject
)

private const val JSON_SCHEMA_DIALECT: String = "https://json-schema.org/draft/2020-12/schema"

val aiMcpExternalTools: List<AiMcpExternalTool> = buildList {
    add(
        AiMcpExternalTool(
            name = "get_me",
            title = "Get current account",
            description = "Return the authenticated Maodouchat account: id, display name, username and status. Email and credentials are never returned.",
            requiredScope = AiMcpScopes.PROFILE_READ,
            inputSchema = objectSchema()
        )
    )
    add(
        AiMcpExternalTool(
            name = "list_chats",
            title = "List conversations",
            description = "List conversations the authenticated account participates in, newest activity first. Returns server-side metadata only; message bodies are end-to-end encrypted and are not returned.",
            requiredScope = AiMcpScopes.CHATS_READ,
            inputSchema = objectSchema(
                properties = mapOf(
                    "query" to stringSchema(
                        description = "Optional case-insensitive substring filter on group name or chat id."
                    )
                )
            )
        )
    )
    add(
        AiMcpExternalTool(
            name = "get_chat",
            title = "Get conversation",
            description = "Return one conversation's metadata and participant ids. The authenticated account must be a participant.",
            requiredScope = AiMcpScopes.CHATS_READ,
            inputSchema = objectSchema(
                properties = mapOf(
                    "chatId" to stringSchema(
                        description = "Conversation id.",
                        minLength = 1
                    )
                ),
                required = listOf("chatId")
            )
        )
    )
    add(
        AiMcpExternalTool(
            name = "list_friends",
            title = "List friends",
            description = "List the authenticated account's friends from the server.",
            requiredScope = AiMcpScopes.CONTACTS_READ,
            inputSchema = objectSchema(
                properties = mapOf(
                    "query" to stringSchema(
                        description = "Optional case-insensitive substring filter on display name."
                    )
                )
            )
        )
    )
    add(
        AiMcpExternalTool(
            name = "search_users",
            title = "Search users",
            description = "Search the server user directory by display name or user id. Returns a bounded page, not a full directory dump.",
            requiredScope = AiMcpScopes.CONTACTS_READ,
            inputSchema = objectSchema(
                properties = mapOf(
                    "query" to stringSchema(
                        description = "Name or user-id substring.",
                        minLength = 1
                    ),
                    "limit" to integerSchema(
                        description = "Maximum rows to return.",
                        minimum = 1,
                        maximum = 50,
                        defaultValue = 20
                    )
                ),
                required = listOf("query")
            )
        )
    )
    add(
        AiMcpExternalTool(
            name = "list_friend_requests",
            title = "List friend requests",
            description = "List incoming or outgoing friend requests for the authenticated account.",
            requiredScope = AiMcpScopes.CONTACTS_READ,
            inputSchema = objectSchema(
                properties = mapOf(
                    "direction" to stringSchema(
                        description = "Request direction.",
                        enumValues = listOf("incoming", "outgoing"),
                        defaultValue = "incoming"
                    )
                )
            )
        )
    )
    add(
        AiMcpExternalTool(
            name = "list_blocked_users",
            title = "List blocked users",
            description = "List user ids blocked by the authenticated account.",
            requiredScope = AiMcpScopes.CONTACTS_READ,
            inputSchema = objectSchema()
        )
    )
    add(
        AiMcpExternalTool(
            name = "list_posts",
            title = "List Explore posts",
            description = "List Explore posts visible to the authenticated account, newest first.",
            requiredScope = AiMcpScopes.POSTS_READ,
            inputSchema = objectSchema(
                properties = mapOf(
                    "limit" to integerSchema(
                        description = "Maximum posts to return.",
                        minimum = 1,
                        maximum = 40,
                        defaultValue = 20
                    )
                )
            )
        )
    )
    add(
        AiMcpExternalTool(
            name = "get_post",
            title = "Get Explore post",
            description = "Return one Explore post if it is visible to the authenticated account.",
            requiredScope = AiMcpScopes.POSTS_READ,
            inputSchema = objectSchema(
                properties = mapOf(
                    "postId" to stringSchema(
                        description = "Post id.",
                        minLength = 1
                    )
                ),
                required = listOf("postId")
            )
        )
    )
    add(
        AiMcpExternalTool(
            name = "list_post_comments",
            title = "List post comments",
            description = "List comments on an Explore post if the post is visible to the authenticated account.",
            requiredScope = AiMcpScopes.POSTS_READ,
            inputSchema = objectSchema(
                properties = mapOf(
                    "postId" to stringSchema(
                        description = "Post id.",
                        minLength = 1
                    ),
                    "limit" to integerSchema(
                        description = "Maximum comments to return.",
                        minimum = 1,
                        maximum = 40,
                        defaultValue = 30
                    )
                ),
                required = listOf("postId")
            )
        )
    )
}.also(::validateExternalTools)

private fun validateExternalTools(tools: List<AiMcpExternalTool>) {
    val names = tools.map { it.name }
    require(names.size == names.distinct().size) { "duplicate MCP tool name: $names" }
    tools.forEach { tool ->
        val source = aiMcpTools.firstOrNull { it.name == tool.name }
            ?: error("MCP tool ${tool.name} is not in the generated app catalog")
        require(source.risk == AiMcpRisk.READ) {
            "MCP tool ${tool.name} is ${source.risk}; the external server only exposes READ tools"
        }
        require(tool.requiredScope in AiMcpScopes.DEFAULT_READ) {
            "MCP tool ${tool.name} uses unknown scope ${tool.requiredScope}"
        }
    }
}

private fun objectSchema(
    properties: Map<String, JsonObject> = emptyMap(),
    required: List<String> = emptyList()
): JsonObject = buildJsonObject {
    put("\$schema", JSON_SCHEMA_DIALECT)
    put("type", "object")
    put(
        "properties",
        buildJsonObject {
            properties.forEach { (name, schema) -> put(name, schema) }
        }
    )
    put(
        "required",
        buildJsonArray {
            required.forEach { add(JsonPrimitive(it)) }
        }
    )
    put("additionalProperties", false)
}

private fun stringSchema(
    description: String,
    minLength: Int? = null,
    maxLength: Int? = null,
    enumValues: List<String> = emptyList(),
    defaultValue: String? = null
): JsonObject = buildJsonObject {
    put("type", "string")
    put("description", description)
    minLength?.let { put("minLength", it) }
    maxLength?.let { put("maxLength", it) }
    if (enumValues.isNotEmpty()) {
        put(
            "enum",
            buildJsonArray {
                enumValues.forEach { add(JsonPrimitive(it)) }
            }
        )
    }
    defaultValue?.let { put("default", it) }
}

private fun integerSchema(
    description: String,
    minimum: Int? = null,
    maximum: Int? = null,
    defaultValue: Int? = null
): JsonObject = buildJsonObject {
    put("type", "integer")
    put("description", description)
    minimum?.let { put("minimum", it) }
    maximum?.let { put("maximum", it) }
    defaultValue?.let { put("default", it) }
}
