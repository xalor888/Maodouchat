package com.maodouchat.server

import com.maodouchat.server.service.AiMcpExecutor
import com.maodouchat.server.service.AiMcpJsonRpc
import com.maodouchat.server.service.AiMcpScopes
import com.maodouchat.server.service.AiMcpService
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

/** Protocol-layer unit tests that do not need an HTTP host. */
class AiMcpServiceTest {

    @Test
    fun `unexpected executor failure becomes json rpc internal error`() = runBlocking {
        val response = AiMcpService().handle(
            raw = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"get_me","arguments":{}}}""",
            userId = "u1",
            scopes = AiMcpScopes.DEFAULT_READ,
            executor = AiMcpExecutor { _, _, _ -> throw AssertionError("boom") }
        )
        val body = Json.parseToJsonElement(response.toString()).jsonObject
        assertEquals(
            AiMcpJsonRpc.INTERNAL_ERROR,
            body["error"]!!.jsonObject["code"]!!.jsonPrimitive.int
        )
    }
}
