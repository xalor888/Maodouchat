package com.maodouchat.server.bot

import com.maodouchat.server.plugins.BOT_CHAT_AVATAR_TABLE
import com.maodouchat.server.plugins.BotChatAvatarFields
import com.maodouchat.server.plugins.BotChatAvatarSpec
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BotChatAvatarTableTest {

    private data class ExpectedAvatarSpec(
        val path: String,
        val command: String,
        val missingRequiredError: String,
    )

    private val expectedEntries = listOf(
        ExpectedAvatarSpec(
            path = "/api/bot/setChatPhoto",
            command = "setChatPhoto",
            missingRequiredError = "chatId/photoBase64 required",
        ),
        ExpectedAvatarSpec(
            path = "/api/bot/deleteChatPhoto",
            command = "deleteChatPhoto",
            missingRequiredError = "chatId required",
        ),
    )

    @Test
    fun `table contains 2 unique chat avatar routes with distinct commands and errors`() {
        assertEquals(2, expectedEntries.size)
        assertEquals(2, BOT_CHAT_AVATAR_TABLE.size)

        val paths = BOT_CHAT_AVATAR_TABLE.map(BotChatAvatarSpec::path)
        assertEquals(paths.size, paths.toSet().size, "duplicate paths in BOT_CHAT_AVATAR_TABLE")
        assertEquals(expectedEntries.map(ExpectedAvatarSpec::path).toSet(), paths.toSet())

        val commands = BOT_CHAT_AVATAR_TABLE.map(BotChatAvatarSpec::command)
        assertEquals(commands.size, commands.toSet().size, "duplicate commands in BOT_CHAT_AVATAR_TABLE")

        val errors = BOT_CHAT_AVATAR_TABLE.map(BotChatAvatarSpec::missingRequiredError)
        assertEquals(errors.size, errors.toSet().size, "duplicate missingRequiredError in BOT_CHAT_AVATAR_TABLE")

        BOT_CHAT_AVATAR_TABLE.forEach { spec ->
            assertTrue(spec.path.startsWith("/api/bot/"), "expected /api/bot/ prefix for ${spec.path}")
            assertEquals("/api/bot/${spec.command}", spec.path, "path/command alignment mismatch for ${spec.path}")
        }
    }

    @Test
    fun `every spec matches exact contract for path command and missingRequiredError`() {
        assertEquals(expectedEntries.size, BOT_CHAT_AVATAR_TABLE.size)
        expectedEntries.zip(BOT_CHAT_AVATAR_TABLE).forEach { (expected, actual) ->
            assertEquals(expected.path, actual.path, "path mismatch")
            assertEquals(expected.command, actual.command, "command mismatch for ${expected.path}")
            assertEquals(
                expected.missingRequiredError,
                actual.missingRequiredError,
                "missingRequiredError mismatch for ${expected.path}",
            )
        }
    }

    @Test
    fun `setChatPhoto parse requires chatId and photo base64 with fallback keys`() {
        val setPhoto = assertNotNull(BOT_CHAT_AVATAR_TABLE.associateBy(BotChatAvatarSpec::path)["/api/bot/setChatPhoto"])

        assertNull(setPhoto.parse(buildJsonObject {}), "empty object must be rejected")
        assertNull(
            setPhoto.parse(buildJsonObject { put("chatId", "chat_1") }),
            "missing photo must be rejected",
        )
        assertNull(
            setPhoto.parse(buildJsonObject { put("photoBase64", "abc=") }),
            "missing chatId must be rejected",
        )
        assertNull(
            setPhoto.parse(buildJsonObject { put("chatId", "   "); put("photoBase64", "abc=") }),
            "blank chatId must be rejected",
        )
        assertNull(
            setPhoto.parse(buildJsonObject { put("chatId", "chat_1"); put("photoBase64", "   ") }),
            "blank photoBase64 must be rejected",
        )
        // 按「存在」回退：photoBase64 在场但为空时不再回退 base64Data / photo。
        assertNull(
            setPhoto.parse(
                buildJsonObject {
                    put("chatId", "chat_1")
                    put("photoBase64", "")
                    put("base64Data", "fallback_1")
                    put("photo", "fallback_2")
                },
            ),
            "present blank photoBase64 must not fall back",
        )

        assertEquals(
            BotChatAvatarFields(chatId = "chat_1", base64 = "abc="),
            setPhoto.parse(buildJsonObject { put("chatId", "chat_1"); put("photoBase64", "abc=") }),
        )
        assertEquals(
            BotChatAvatarFields(chatId = "chat_1", base64 = "data_b64"),
            setPhoto.parse(buildJsonObject { put("chatId", "chat_1"); put("base64Data", "data_b64") }),
        )
        assertEquals(
            BotChatAvatarFields(chatId = "chat_1", base64 = "photo_b64"),
            setPhoto.parse(buildJsonObject { put("chatId", "chat_1"); put("photo", "photo_b64") }),
        )
        // 与原 parse 一致：无 trim，显式 JsonNull 按字面量 "null" 透传。
        assertEquals(
            BotChatAvatarFields(chatId = " chat_1 ", base64 = " abc= "),
            setPhoto.parse(buildJsonObject { put("chatId", " chat_1 "); put("photoBase64", " abc= ") }),
        )
        assertEquals(
            BotChatAvatarFields(chatId = "null", base64 = "abc="),
            setPhoto.parse(buildJsonObject { put("chatId", JsonNull); put("photoBase64", "abc=") }),
        )
    }

    @Test
    fun `deleteChatPhoto parse requires only chatId and leaves base64 null`() {
        val deletePhoto = assertNotNull(
            BOT_CHAT_AVATAR_TABLE.associateBy(BotChatAvatarSpec::path)["/api/bot/deleteChatPhoto"],
        )

        assertNull(deletePhoto.parse(buildJsonObject {}), "empty object must be rejected")
        assertNull(deletePhoto.parse(buildJsonObject { put("chatId", "") }), "empty chatId must be rejected")
        assertNull(deletePhoto.parse(buildJsonObject { put("chatId", "   ") }), "blank chatId must be rejected")

        assertEquals(
            BotChatAvatarFields(chatId = "chat_1", base64 = null),
            deletePhoto.parse(buildJsonObject { put("chatId", "chat_1") }),
        )
        assertEquals(
            BotChatAvatarFields(chatId = "chat_1", base64 = null),
            deletePhoto.parse(buildJsonObject { put("chatId", "chat_1"); put("photoBase64", "ignored") }),
        )
        assertEquals(
            BotChatAvatarFields(chatId = " chat_1 ", base64 = null),
            deletePhoto.parse(buildJsonObject { put("chatId", " chat_1 ") }),
        )
        assertEquals(
            BotChatAvatarFields(chatId = "null", base64 = null),
            deletePhoto.parse(buildJsonObject { put("chatId", JsonNull) }),
        )
    }
}
