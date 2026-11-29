package com.maodouchat.domain.groups

import com.maodouchat.core.model.BotCommandItem
import com.maodouchat.core.model.Chat
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.User
import com.maodouchat.core.model.UserDto
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

// 机器人群操作命令刷新（清单 931 行 231 块）：refreshBotCommands 的 JSON 解析
//（parseBotCommands）此前零 FuzzTest 覆盖（手写 ChatBotGroupActionControllerTest
//只有 1 例解析用例；这里补随机载荷 + 宽容/畸形边界）。oracle 按生产代码手写：
//JSONObject 解析（org.json 20240303 的宽容语义：未加引号的键值、单引号、
//尾逗号、重复键抛错、尾部垃圾忽略）+ 字段规则（command/username/botId 先 trim
//再判 blank 跳过；name 空白时回落 username；description 原样保留）。
class ChatBotGroupActionControllerFuzzTest {

    private class FakeGateway231 : BotGroupActionGateway {
        var commands: (suspend (String, String) -> Result<String>)? = null
        val calls = mutableListOf<String>()

        private fun <T> unexpected(name: String): T = error("unexpected gateway call: $name")

        override suspend fun allSearchableUsers(token: String): Result<List<UserDto>> =
            unexpected("allSearchableUsers")

        override suspend fun renameGroup(token: String, chatId: String, name: String): Result<Unit> =
            unexpected("renameGroup")

        override suspend fun addMembers(token: String, chatId: String, userIds: List<String>): Result<Unit> =
            unexpected("addMembers")

        override suspend fun removeMember(token: String, chatId: String, userId: String): Result<Unit> =
            unexpected("removeMember")

        override suspend fun postBotInbox(token: String, chatId: String, plaintext: String): Result<String> =
            unexpected("postBotInbox")

        override suspend fun chatCommands(token: String, chatId: String): Result<String> {
            calls += "chatCommands"
            return commands?.invoke(token, chatId) ?: unexpected("chatCommands")
        }

        override suspend fun listBots(token: String): Result<String> = unexpected("listBots")

        override suspend fun inviteBotToChat(token: String, chatId: String, botId: String): Result<String> =
            unexpected("inviteBotToChat")
    }

    private class Harness231(
        scope: CoroutineScope,
        ioDispatcher: CoroutineDispatcher,
        val gateway: FakeGateway231 = FakeGateway231(),
        var token: String = "tok",
        var owner: String = "owner",
        var activeChatId: String = "c1",
        var sessionActive: Boolean = true,
    ) {
        var state = ChatDetailUiState(
            chat = Chat(
                id = "c1",
                isGroup = true,
                groupName = "G",
                participants = listOf(User("owner", "Owner")),
            ),
        )

        val controller = ChatBotGroupActionController(
            scope = scope,
            groupLifecycleCoordinator = GroupLifecycleCoordinator(
                ownerUserId = { owner },
                token = { token },
                sessionActive = { true },
                fetchChat = { _, _ -> Result.success(null) },
                invalidateEpoch = { _, _, _ -> },
            ),
            botGroupActionGateway = gateway,
            ownerUserId = { owner },
            token = { token },
            activeChatId = { activeChatId },
            sessionActive = { sessionActive },
            currentState = { state },
            updateState = { transform -> state = transform(state) },
            text = { message, _ -> "msg:${message.name}" },
            quantityText = { message, quantity, _ -> "qty:${message.name}:$quantity" },
            ioDispatcher = ioDispatcher,
            logWarning = { },
        )
    }

    // 与生产逐行对应的期望模型：解析走真 org.json，字段规则手写。
    private fun parseBotCommandsOracle231(raw: String): List<BotCommandItem> {
        val array = runCatching { JSONObject(raw) }.getOrNull()?.optJSONArray("commands") ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val command = item.optString("command").trim()
                val username = item.optString("username").trim()
                val botId = item.optString("botId").trim()
                if (command.isBlank() || username.isBlank() || botId.isBlank()) continue
                add(
                    BotCommandItem(
                        botId = botId,
                        username = username,
                        name = item.optString("name").ifBlank { username },
                        command = command,
                        description = item.optString("description"),
                    ),
                )
            }
        }
    }

    private val FIELD_STRINGS231 = listOf(
        "", " ", "   ", "/start", "  /start  ", "/help", "x", "mybot", "helper", "bot_1", "bot_3",
        "Help", "  Help  ", "d", "desc text", "  desc  ", "中文", "  中文  ", "a/b", "a:b",
        "\u00A0/start", " ", "\u2007", "\u202F", "a".repeat(60),
    )

    private fun randomFieldValue231(random: Random): Any? = when (random.nextInt(12)) {
        0 -> null
        1 -> JSONObject.NULL
        2 -> random.nextInt(-100, 10_000)
        3 -> random.nextBoolean()
        4 -> random.nextDouble(-100.0, 100.0)
        5 -> FIELD_STRINGS231[random.nextInt(FIELD_STRINGS231.size)]
        6 -> "  " + FIELD_STRINGS231[random.nextInt(FIELD_STRINGS231.size)] + "  "
        else -> FIELD_STRINGS231[random.nextInt(FIELD_STRINGS231.size)]
    }

    private fun putField231(obj: JSONObject, key: String, value: Any?, random: Random) {
        if (value == null && random.nextBoolean()) return
        when (value) {
            null -> obj.put(key, JSONObject.NULL)
            is String -> obj.put(key, value)
            is Int -> obj.put(key, value)
            is Boolean -> obj.put(key, value)
            is Double -> obj.put(key, value)
            else -> obj.put(key, value.toString())
        }
    }

    private fun randomItem231(random: Random): JSONObject {
        val item = JSONObject()
        listOf("command", "username", "botId", "name", "description").forEach { key ->
            putField231(item, key, randomFieldValue231(random), random)
        }
        if (random.nextInt(10) == 0) item.put("extra", "ignored")
        return item
    }

    private fun randomRawPayload231(random: Random): String = when (random.nextInt(10)) {
        0 -> ""
        1 -> "not json"
        2 -> "{\"commands\":null}"
        3 -> "{\"commands\":\"x\"}"
        4 -> "{\"commands\":[]}"
        5 -> "{\"commands\":[\"str\",123,true,null]}"
        6 -> "{\"commands\":[{\"command\":\"/a\"}]}"
        7 -> "{\"commands\":[{\"command\":\"/a\",\"username\":\"u\",\"botId\":\"b\"}]} trailing"
        8 -> "{'commands':[{'command':'/a','username':'u','botId':'b'}]}"
        else -> {
            val array = JSONArray()
            repeat(random.nextInt(0, 5)) {
                when (random.nextInt(8)) {
                    0 -> array.put("str")
                    1 -> array.put(random.nextInt(1000))
                    2 -> array.put(JSONObject.NULL)
                    else -> array.put(randomItem231(random))
                }
            }
            JSONObject().put("commands", array).toString()
        }
    }

    @Test
    fun `random refresh payloads match the parse oracle`() = runTest {
        val random = Random(0x231E)
        val ioDispatcher: TestDispatcher = StandardTestDispatcher(testScheduler)
        repeat(300) { case ->
            val h = Harness231(this, ioDispatcher)
            val rounds = 1 + random.nextInt(3)
            repeat(rounds) { round ->
                val chatId = listOf("c1", "", "  ")[random.nextInt(3)]
                h.token = listOf("tok", "", "   ")[random.nextInt(3)]
                h.sessionActive = random.nextInt(10) != 0
                val raw = randomRawPayload231(random)
                val gatewayFails = random.nextInt(8) == 0
                h.gateway.commands = { _, _ ->
                    if (gatewayFails) Result.failure(IllegalStateException("boom")) else Result.success(raw)
                }
                val before = h.state.botCommands
                val beforeCalls = h.gateway.calls.size
                h.controller.refreshBotCommands(chatId)
                advanceUntilIdle()
                val gatewayCalled = chatId.isNotBlank() && h.token.isNotBlank()
                assertEquals(
                    beforeCalls + if (gatewayCalled) 1 else 0,
                    h.gateway.calls.size,
                    "随机载荷 #$case 第 $round 轮网关调用次数",
                )
                val want = if (gatewayCalled && !gatewayFails && h.sessionActive) {
                    parseBotCommandsOracle231(raw)
                } else {
                    before
                }
                assertEquals(want, h.state.botCommands, "随机载荷 #$case 第 $round 轮 raw=$raw")
            }
        }
    }

    @Test
    fun `boundary refresh guards and field rules`() = runTest {
        val ioDispatcher: TestDispatcher = StandardTestDispatcher(testScheduler)
        // chatId 空白：连协程都不起，网关零调用、状态不动。
        val h0 = Harness231(this, ioDispatcher)
        h0.gateway.commands = { _, _ -> Result.success("{\"commands\":[]}") }
        h0.controller.refreshBotCommands("   ")
        advanceUntilIdle()
        assertEquals(emptyList(), h0.gateway.calls)
        assertEquals(emptyList(), h0.state.botCommands)
        // token 空白：协程起了但网关前返回。
        val h1 = Harness231(this, ioDispatcher, token = "   ")
        h1.gateway.commands = { _, _ -> Result.success("{\"commands\":[]}") }
        h1.controller.refreshBotCommands("c1")
        advanceUntilIdle()
        assertEquals(emptyList(), h1.gateway.calls)
        // 会话失效：网关调了，但不写状态。
        val h2 = Harness231(this, ioDispatcher, sessionActive = false)
        h2.gateway.commands = { _, _ ->
            Result.success("{\"commands\":[{\"command\":\"/a\",\"username\":\"u\",\"botId\":\"b\"}]}")
        }
        h2.controller.refreshBotCommands("c1")
        advanceUntilIdle()
        assertEquals(listOf("chatCommands"), h2.gateway.calls)
        assertEquals(emptyList(), h2.state.botCommands)
        // 网关失败：保留上一次成功的结果。
        val h3 = Harness231(this, ioDispatcher)
        h3.gateway.commands = { _, _ ->
            Result.success("{\"commands\":[{\"command\":\"/a\",\"username\":\"u\",\"botId\":\"b\"}]}")
        }
        h3.controller.refreshBotCommands("c1")
        advanceUntilIdle()
        val first = h3.state.botCommands
        assertEquals(1, first.size)
        h3.gateway.commands = { _, _ -> Result.failure(IllegalStateException("boom")) }
        h3.controller.refreshBotCommands("c1")
        advanceUntilIdle()
        assertEquals(first, h3.state.botCommands)
        // name 空白回落 username；description 空白原样保留；name 两端空白不 trim。
        val h4 = Harness231(this, ioDispatcher)
        h4.gateway.commands = { _, _ ->
            Result.success(
                "{\"commands\":[" +
                    "{\"command\":\"/a\",\"username\":\"u\",\"botId\":\"b\",\"name\":\"   \",\"description\":\"   \"}," +
                    "{\"command\":\"/b\",\"username\":\"v\",\"botId\":\"c\",\"name\":\"  Nm  \",\"description\":\"d\"}]}",
            )
        }
        h4.controller.refreshBotCommands("c1")
        advanceUntilIdle()
        assertEquals(
            listOf(
                BotCommandItem(botId = "b", username = "u", name = "u", command = "/a", description = "   "),
                BotCommandItem(botId = "c", username = "v", name = "  Nm  ", command = "/b", description = "d"),
            ),
            h4.state.botCommands,
        )
        // Kotlin 的 trim() 会剥掉 NBSP（Char.isWhitespace 对 U+00A0 为 true，
        // 与 Java 的 Character.isWhitespace 不同）：含 NBSP 的命令解析后只剩 "/a"；
        // 纯 NBSP 命令 trim 后为空串、按 blank 跳过。
        val h5 = Harness231(this, ioDispatcher)
        h5.gateway.commands = { _, _ ->
            Result.success("{\"commands\":[{\"command\":\"\u00A0/a\",\"username\":\"u\",\"botId\":\"b\"}]}")
        }
        h5.controller.refreshBotCommands("c1")
        advanceUntilIdle()
        assertEquals(1, h5.state.botCommands.size)
        assertEquals("/a", h5.state.botCommands[0].command)
        val h5b = Harness231(this, ioDispatcher)
        h5b.gateway.commands = { _, _ ->
            Result.success("{\"commands\":[{\"command\":\"\u00A0\",\"username\":\"u\",\"botId\":\"b\"}]}")
        }
        h5b.controller.refreshBotCommands("c1")
        advanceUntilIdle()
        assertEquals(emptyList(), h5b.state.botCommands)
        // 重复键抛错、bom 抛错都回空列表；尾部垃圾忽略。
        listOf(
            "{\"commands\":[],\"commands\":[]}" to emptyList(),
            "﻿{\"commands\":[]}" to emptyList(),
            "{\"commands\":[{\"command\":\"/a\",\"username\":\"u\",\"botId\":\"b\"}]} trailing" to
                listOf(BotCommandItem(botId = "b", username = "u", name = "u", command = "/a", description = "")),
        ).forEach { (raw, want) ->
            val h = Harness231(this, ioDispatcher)
            h.gateway.commands = { _, _ -> Result.success(raw) }
            h.controller.refreshBotCommands("c1")
            advanceUntilIdle()
            assertEquals(want, h.state.botCommands, "边界 raw=$raw")
        }
    }

    @Test
    fun `pinned field value conversions`() = runTest {
        val ioDispatcher: TestDispatcher = StandardTestDispatcher(testScheduler)
        val h = Harness231(this, ioDispatcher)
        // 数字/布尔字段经 optString 转字符串（org.json 20240303 实测：123→"123"、
        // true→"true"、1.5→"1.5"、1e10→"1E+10"；对象/数组值转紧凑 JSON 文本）。
        h.gateway.commands = { _, _ ->
            Result.success(
                "{\"commands\":[" +
                    "{\"command\":123,\"username\":true,\"botId\":1.5,\"name\":\"n\",\"description\":\"d\"}," +
                    "{\"command\":1e10,\"username\":\"u\",\"botId\":\"b\"}," +
                    "{\"command\":{\"a\":1},\"username\":\"u\",\"botId\":\"b\"}," +
                    "{\"command\":[1,2],\"username\":\"u\",\"botId\":\"b\"}]}",
            )
        }
        h.controller.refreshBotCommands("c1")
        advanceUntilIdle()
        assertEquals(
            listOf(
                BotCommandItem(botId = "1.5", username = "true", name = "n", command = "123", description = "d"),
                BotCommandItem(botId = "b", username = "u", name = "u", command = "1E+10", description = ""),
                BotCommandItem(botId = "b", username = "u", name = "u", command = "{\"a\":1}", description = ""),
                BotCommandItem(botId = "b", username = "u", name = "u", command = "[1,2]", description = ""),
            ),
            h.state.botCommands,
        )
        // 手写用例同款载荷：空 name 回落、空白字段整项跳过。
        val h2 = Harness231(this, ioDispatcher)
        h2.gateway.commands = { _, _ ->
            Result.success(
                "{\"commands\":[" +
                    "{\"command\":\"/start\",\"username\":\"mybot\",\"botId\":\"bot_1\",\"name\":\"\",\"description\":\"d\"}," +
                    "{\"command\":\"\",\"username\":\"u\",\"botId\":\"bot_2\"}," +
                    "{\"command\":\"/help\",\"username\":\"helper\",\"botId\":\"bot_3\",\"name\":\"Help\"}]}",
            )
        }
        h2.controller.refreshBotCommands("c1")
        advanceUntilIdle()
        assertEquals(
            listOf(
                BotCommandItem(botId = "bot_1", username = "mybot", name = "mybot", command = "/start", description = "d"),
                BotCommandItem(botId = "bot_3", username = "helper", name = "Help", command = "/help", description = ""),
            ),
            h2.state.botCommands,
        )
    }

    @Test
    fun `sequential refresh keeps last success on failure`() = runTest {
        val ioDispatcher: TestDispatcher = StandardTestDispatcher(testScheduler)
        val h = Harness231(this, ioDispatcher)
        val first = "{\"commands\":[{\"command\":\"/a\",\"username\":\"u\",\"botId\":\"b\"}]}"
        val second = "{\"commands\":[{\"command\":\"/z\",\"username\":\"w\",\"botId\":\"c\"}]}"
        h.gateway.commands = { _, _ -> Result.success(first) }
        h.controller.refreshBotCommands("c1")
        advanceUntilIdle()
        assertEquals(1, h.state.botCommands.size)
        h.gateway.commands = { _, _ -> Result.failure(IllegalStateException("boom")) }
        h.controller.refreshBotCommands("c1")
        advanceUntilIdle()
        assertEquals(
            listOf(BotCommandItem(botId = "b", username = "u", name = "u", command = "/a", description = "")),
            h.state.botCommands,
        )
        h.gateway.commands = { _, _ -> Result.success(second) }
        h.controller.refreshBotCommands("c1")
        advanceUntilIdle()
        assertEquals(
            listOf(BotCommandItem(botId = "c", username = "w", name = "w", command = "/z", description = "")),
            h.state.botCommands,
        )
    }
}
