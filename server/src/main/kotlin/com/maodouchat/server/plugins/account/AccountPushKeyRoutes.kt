package com.maodouchat.server.plugins

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import io.ktor.server.application.call
import io.ktor.server.auth.*
import io.ktor.server.response.respond
import io.ktor.server.routing.*
import kotlinx.serialization.json.*

private val pushVerifyMac = ThreadLocal.withInitial { Mac.getInstance("HmacSHA256") }

private fun derivePushVerifyKey(secret: String, recipientId: String): String = try {
    val mac = pushVerifyMac.get().apply { reset() }
    mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    mac.doFinal(recipientId.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
} catch (_: Exception) {
    ""
}

/** 推送 verify-key：派生密钥查询。 */
internal fun Route.configureAccountPushKeyRoutes() {
    authenticate("auth-jwt") {

        get("/api/push/verify-key") {
            val userId = call.requireUserId()
            val secret = com.maodouchat.server.config.ServerConfig.pushHmacSecret
            if (secret.isBlank() || secret.startsWith("dev-only-")) {
                call.respond(buildJsonObject { put("key", JsonNull) })
            } else {
                call.respond(buildJsonObject { put("key", derivePushVerifyKey(secret, userId)) })
            }
        }
    }
}
