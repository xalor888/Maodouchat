package com.maodouchat.server.service

import com.maodouchat.server.model.ChatResponse
import com.maodouchat.server.repository.ConversationQueryRepository
import com.maodouchat.server.repository.getById
import com.maodouchat.server.repository.getForParticipant
import com.maodouchat.server.repository.listForUser

/**
 * 会话只读查询的领域门面：`/api/chats` 列表、会话详情、成员门控详情。
 *
 * 路由层只做「参数校验 + 调 service + 组装响应」，不再直接持有
 * [ConversationQueryRepository] 或调用其扩展函数；读模型与成员门控的 SQL 边界仍留在
 * repository。方法体是对 repository 的一行委托，保留这一层是为了把「路由能不能直接
 * 碰仓储」变成一条可测的边界，而不是继续让 35 处路由各自直连。
 */
class ConversationQueryService(
    private val queryRepository: ConversationQueryRepository = ConversationQueryRepository(),
) {
    /** 用户会话列表（`/api/chats`）。 */
    suspend fun listForUser(userId: String): List<ChatResponse> =
        queryRepository.listForUser(userId)

    /** 按 ID 读取会话读模型；`viewerId` 用于拉黑过滤。 */
    suspend fun getById(chatId: String, viewerId: String = ""): ChatResponse? =
        queryRepository.getById(chatId, viewerId)

    /** 成员门控读取：非成员返回 null，成员返回完整读模型。 */
    suspend fun getForParticipant(chatId: String, userId: String): ChatResponse? =
        queryRepository.getForParticipant(chatId, userId)
}
