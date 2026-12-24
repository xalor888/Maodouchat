package com.maodouchat.server.plugins

import com.maodouchat.server.model.ErrorResponse
import com.maodouchat.server.repository.UserRepository
import com.maodouchat.server.repository.closePoll
import com.maodouchat.server.repository.createPoll
import com.maodouchat.server.repository.getPoll
import com.maodouchat.server.repository.isMember
import com.maodouchat.server.repository.isMuted
import com.maodouchat.server.repository.vote
import com.maodouchat.server.service.RuntimeConfigService
import com.maodouchat.server.service.isPollsEnabled
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.auth.authenticate
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post

/** 投票 legacy 写入簇：创建 / 投票 / 关闭。 */
internal fun Route.configurePollLegacyManageRoutes(userRepo: UserRepository) {
    authenticate("auth-jwt") {
        post("/api/chats/{chatId}/polls") {
            if (!RuntimeConfigService.isPollsEnabled()) {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("polls_disabled"))
                return@post
            }
            val userId = call.requireUserId()
            // 封禁用户不得参与群玩法写入（与 PollRouting 各写端点的 8.33 口径一致：
            // 此前本文件的 polls 三写端点只查成员/禁言，封禁账号仍可创建投票广播到全群）
            if (call.rejectIfSuspended(userRepo, userId)) return@post
            val chatId = call.requirePathParamOr400("chatId", "missing chatId") ?: return@post
            val body = call.receiveBoundedTextOrEmpty(32_768)
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            // 与投票选项一致，非法元素整体拒绝，不静默截成子集
            val fields = parsePollLegacyCreateOrNull(obj)
                ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("投票选项无效"))
            // 8.32 一致性：非成员 403（与群管理端点一致），其余失败保持 400
            if (!com.maodouchat.server.repository.PollRepository.isMember(chatId, userId)) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("无权访问该群"))
            }
            if (com.maodouchat.server.repository.PollRepository.isMuted(chatId, userId)) {
                return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("你已被禁言，暂时无法参与群玩法"))
            }
            // 限流放在**成员/禁言校验之后**：非成员不该消耗自己对该群的配额
            //（同文件同类端点 `PollCheckinRoutes` 的既有口径）。创建投票是本模块最贵的动作
            // ——一条投票会生成消息并扇出广播给全群成员，而此前它是三个写端点里**唯一没有限流的**
            //（chain_create 10 / pk_create 10 / checkin 20 都有）。
            if (!pollRateLimiter.acquire("$userId:$chatId:poll_create", maxPerMinute = 10)) {
                return@post call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("创建投票过于频繁，请稍后再试"))
            }
            val poll = com.maodouchat.server.repository.PollRepository.createPoll(
                chatId, userId, fields.question, fields.options, fields.multi, fields.anonymous, fields.closesAt
            ) ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("无法创建投票"))
            call.respond(poll)
        }

        post("/api/polls/{pollId}/vote") {
            if (!RuntimeConfigService.isPollsEnabled()) {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("polls_disabled"))
                return@post
            }
            val userId = call.requireUserId()
            // 封禁用户不得参与投票（同 polls 创建口径）
            if (call.rejectIfSuspended(userRepo, userId)) return@post
            val pollId = call.requirePathParamOr400("pollId", "missing pollId") ?: return@post
            val body = call.receiveBoundedTextOrEmpty(8_192)
            val obj = call.requireJsonObjectOr400(body) ?: return@post
            // 严格解析，此前 mapNotNull 静默丢弃非法元素（如 [0,"abc",1] 被投成 [0,1]，
            // 用户发送垃圾数据却按子集成功投票）。任一元素非非负整数即整体拒绝。
            val indexes = parsePollLegacyVoteOrNull(obj)
                ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("投票选项无效"))
            // 与 pk_vote / chain_join 同量级（30/min）
            if (!pollRateLimiter.acquire("$userId:$pollId:poll_vote", maxPerMinute = 30)) {
                return@post call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("投票过于频繁，请稍后再试"))
            }
            com.maodouchat.server.repository.PollRepository.getPoll(pollId, userId)?.let { existing ->
                if (com.maodouchat.server.repository.PollRepository.isMuted(existing.chatId, userId)) {
                    return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("你已被禁言，暂时无法参与群玩法"))
                }
            }
            val poll = com.maodouchat.server.repository.PollRepository.vote(pollId, userId, indexes)
                ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("投票失败"))
            call.respond(poll)
        }

        post("/api/polls/{pollId}/close") {
            if (!RuntimeConfigService.isPollsEnabled()) {
                call.respond(HttpStatusCode.Forbidden, ErrorResponse("polls_disabled"))
                return@post
            }
            val userId = call.requireUserId()
            // 封禁用户不得关闭投票（同 polls 创建口径）
            if (call.rejectIfSuspended(userRepo, userId)) return@post
            val pollId = call.requirePathParamOr400("pollId", "missing pollId") ?: return@post
            // 关闭也是一次全员扇出（结果广播），与创建同量级
            if (!pollRateLimiter.acquire("$userId:$pollId:poll_close", maxPerMinute = 10)) {
                return@post call.respond(HttpStatusCode.TooManyRequests, ErrorResponse("关闭投票过于频繁，请稍后再试"))
            }
            val poll = com.maodouchat.server.repository.PollRepository.closePoll(pollId, userId)
                ?: return@post call.respond(HttpStatusCode.Forbidden, ErrorResponse("无法关闭投票"))
            call.respond(poll)
        }

    }
}
