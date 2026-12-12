package com.maodouchat.server

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals

/** `/api/chats/{id}` 的成员门控/404/匿名语义（切挂起事务前先钉住）。 */
class ConversationQueryRouteBehaviorTest : GroupAdminRouteTestSupport() {

    @Test
    fun `member can read chat detail`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")
        val chatId = seedGroup(listOf("u1", "u2"))

        val response = client.get("/api/chats/$chatId") {
            header(HttpHeaders.Authorization, bearer(owner))
        }
        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        assertEquals(chatId, bodyJson(response.bodyAsText()).string("id"))
    }

    @Test
    fun `non member gets 404 for existing chat`() = testApplication {
        application { moduleUnderTest() }
        val outsider = client.login("bob@example.com")
        val chatId = seedGroup(listOf("u1", "u2"))

        val response = client.get("/api/chats/$chatId") {
            header(HttpHeaders.Authorization, bearer(outsider))
        }
        assertEquals(HttpStatusCode.NotFound, response.status, response.bodyAsText())
    }

    @Test
    fun `missing chat and anonymous caller keep 404 and 401`() = testApplication {
        application { moduleUnderTest() }
        val owner = client.login("alex@example.com")

        val missing = client.get("/api/chats/c_missing") {
            header(HttpHeaders.Authorization, bearer(owner))
        }
        assertEquals(HttpStatusCode.NotFound, missing.status, missing.bodyAsText())

        val anonymous = client.get("/api/chats/c_missing")
        assertEquals(HttpStatusCode.Unauthorized, anonymous.status, anonymous.bodyAsText())
    }
}
