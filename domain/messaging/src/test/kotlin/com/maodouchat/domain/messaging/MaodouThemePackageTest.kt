package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MaodouThemePackageTest {

    @Test
    fun encodeAndDecode_roundTripsAllFields() {
        val original = MaodouThemePackage(
            name = "Ocean Night",
            lightSlots = mapOf(
                "accent" to 0xFF3390EC.toInt(),
                "chat_inBubble" to 0xFFFFFFFF.toInt(),
                "chat_outBubble" to 0x80EFFDDE.toInt(),
            ),
            darkSlots = mapOf(
                "window_background" to 0xFF000000.toInt(),
                "text_primary" to 0xFFF5F8FA.toInt(),
            ),
            accent = "blue",
            bubbleRadius = "round",
        )

        val encoded = MaodouThemePackageCodec.encode(original)
        val result = MaodouThemePackageCodec.decode(encoded)

        val success = assertIs<ThemePackageDecodeResult.Success>(result)
        assertEquals(ThemePackageSource.MAODOU_JSON, success.source)
        assertEquals(MaodouThemePackageCodec.FORMAT_V1, success.themePackage.format)
        assertEquals("Ocean Night", success.themePackage.name)
        assertEquals(original.lightSlots, success.themePackage.lightSlots)
        assertEquals(original.darkSlots, success.themePackage.darkSlots)
        assertEquals("blue", success.themePackage.accent)
        assertEquals("round", success.themePackage.bubbleRadius)
    }

    @Test
    fun decode_acceptsSixDigitAndLowercaseHex() {
        val raw = """
            {
              "format": "maodou-theme/1",
              "slots": {
                "light": {
                  "accent": "#3390ec",
                  "chat_inBubble": "#aabbccdd"
                }
              }
            }
        """.trimIndent()

        val success = assertIs<ThemePackageDecodeResult.Success>(MaodouThemePackageCodec.decode(raw))
        assertEquals(0xFF3390EC.toInt(), success.themePackage.lightSlots["accent"])
        assertEquals(0xAABBCCDD.toInt(), success.themePackage.lightSlots["chat_inBubble"])
        assertTrue(success.themePackage.darkSlots.isEmpty())
        assertEquals("", success.themePackage.name)
    }

    @Test
    fun decode_ignoresUnknownKeysAtAllLevels() {
        val raw = """
            {
              "format": "maodou-theme/1",
              "name": "Forward Compat",
              "author": "alice",
              "futureMeta": { "nested": [1, 2, 3] },
              "slots": {
                "light": {
                  "accent": "#FF007AFF",
                  "unknown_slot": "not-even-a-color"
                },
                "dark": {
                  "another_unknown": 12345
                },
                "amoled": {
                  "window_background": "#000000"
                }
              },
              "accent": "rainbow",
              "bubbleRadius": "pill"
            }
        """.trimIndent()

        val success = assertIs<ThemePackageDecodeResult.Success>(MaodouThemePackageCodec.decode(raw))
        assertEquals(mapOf("accent" to 0xFF007AFF.toInt()), success.themePackage.lightSlots)
        assertTrue(success.themePackage.darkSlots.isEmpty())
        assertNull(success.themePackage.accent)
        assertNull(success.themePackage.bubbleRadius)
    }

    @Test
    fun encode_omitsUnknownSlotsAndInvalidMetaValues() {
        val pkg = MaodouThemePackage(
            name = "  " + "A".repeat(100) + "  ",
            lightSlots = mapOf(
                "unknown_slot" to 0xFF112233.toInt(),
                "accent" to 0xFF3390EC.toInt(),
            ),
            accent = "invalid",
            bubbleRadius = "giant",
        )

        val encoded = MaodouThemePackageCodec.encode(pkg)
        assertTrue(!encoded.contains("unknown_slot"))
        assertTrue(!encoded.contains("invalid"))
        assertTrue(!encoded.contains("giant"))

        val decoded = assertIs<ThemePackageDecodeResult.Success>(MaodouThemePackageCodec.decode(encoded))
        assertEquals(MaodouThemePackageCodec.MAX_NAME_LENGTH, decoded.themePackage.name.length)
        assertEquals(mapOf("accent" to 0xFF3390EC.toInt()), decoded.themePackage.lightSlots)
        assertNull(decoded.themePackage.accent)
        assertNull(decoded.themePackage.bubbleRadius)
    }

    @Test
    fun decode_rejectsInvalidColorsStrictly() {
        val badValues = listOf(
            """"#123"""",
            """"#12345"""",
            """"#1234567"""",
            """"#123456789"""",
            """"#12x34x56"""",
            """"123456"""",
            """"red"""",
            """""""",
            "123456",
            "true",
            "null",
            "[]",
            "{}",
        )
        for (bad in badValues) {
            val raw = """{"format":"maodou-theme/1","slots":{"light":{"accent":$bad}}}"""
            val result = MaodouThemePackageCodec.decode(raw)
            val failure = assertIs<ThemePackageDecodeResult.Failure>(result, "Expected failure for $bad")
            assertIs<ThemePackageError.InvalidColor>(failure.error, "Expected InvalidColor for $bad")
        }
    }

    @Test
    fun decode_rejectsOversizedPayloadAsciiAndUtf8() {
        val oversizedAscii = """{"format":"maodou-theme/1","name":"${"a".repeat(MaodouThemePackageCodec.MAX_SIZE_BYTES)}"}"""
        val asciiResult = MaodouThemePackageCodec.decode(oversizedAscii)
        assertEquals(
            ThemePackageError.TooLarge,
            assertIs<ThemePackageDecodeResult.Failure>(asciiResult).error,
        )

        // 中文每字 3 字节：字符数 < 64KB，但 UTF-8 字节数 > 64KB
        val multiByteCount = (MaodouThemePackageCodec.MAX_SIZE_BYTES / 3) + 100
        val oversizedUtf8 = """{"format":"maodou-theme/1","name":"${"豆".repeat(multiByteCount)}"}"""
        assertTrue(oversizedUtf8.length < MaodouThemePackageCodec.MAX_SIZE_BYTES)
        assertTrue(oversizedUtf8.toByteArray(Charsets.UTF_8).size > MaodouThemePackageCodec.MAX_SIZE_BYTES)
        val utf8Result = MaodouThemePackageCodec.decode(oversizedUtf8)
        assertEquals(
            ThemePackageError.TooLarge,
            assertIs<ThemePackageDecodeResult.Failure>(utf8Result).error,
        )
    }

    @Test
    fun decode_rejectsMissingOrWrongFormat() {
        val missing = """{"slots":{"light":{"accent":"#FF3390EC"}}}"""
        assertIs<ThemePackageError.UnsupportedFormat>(
            assertIs<ThemePackageDecodeResult.Failure>(MaodouThemePackageCodec.decode(missing)).error
        )

        val wrong = """{"format":"maodou-theme/99","slots":{}}"""
        val err = assertIs<ThemePackageError.UnsupportedFormat>(
            assertIs<ThemePackageDecodeResult.Failure>(MaodouThemePackageCodec.decode(wrong)).error
        )
        assertEquals("maodou-theme/99", err.found)
    }

    @Test
    fun decode_rejectsEmptyInvalidJsonAndBadFieldTypes() {
        assertEquals(
            ThemePackageError.Empty,
            assertIs<ThemePackageDecodeResult.Failure>(MaodouThemePackageCodec.decode("   \n\t ")).error,
        )
        assertEquals(
            ThemePackageError.InvalidJson,
            assertIs<ThemePackageDecodeResult.Failure>(MaodouThemePackageCodec.decode("[1,2,3]")).error,
        )
        assertEquals(
            ThemePackageError.InvalidJson,
            assertIs<ThemePackageDecodeResult.Failure>(MaodouThemePackageCodec.decode("{broken")).error,
        )
        assertIs<ThemePackageError.InvalidField>(
            assertIs<ThemePackageDecodeResult.Failure>(
                MaodouThemePackageCodec.decode("""{"format":"maodou-theme/1","name":123}""")
            ).error
        )
        assertIs<ThemePackageError.InvalidField>(
            assertIs<ThemePackageDecodeResult.Failure>(
                MaodouThemePackageCodec.decode("""{"format":"maodou-theme/1","slots":"nope"}""")
            ).error
        )
        assertIs<ThemePackageError.InvalidField>(
            assertIs<ThemePackageDecodeResult.Failure>(
                MaodouThemePackageCodec.decode("""{"format":"maodou-theme/1","slots":{"light":[]}}""")
            ).error
        )
        assertIs<ThemePackageError.InvalidField>(
            assertIs<ThemePackageDecodeResult.Failure>(
                MaodouThemePackageCodec.decode("""{"format":"maodou-theme/1","accent":false}""")
            ).error
        )
        assertIs<ThemePackageError.InvalidField>(
            assertIs<ThemePackageDecodeResult.Failure>(
                MaodouThemePackageCodec.decode("""{"format":"maodou-theme/1","bubbleRadius":15}""")
            ).error
        )
    }

    @Test
    fun decodeAuto_supportsJsonAndLegacyAtTheme() {
        val jsonText = MaodouThemePackageCodec.encode(
            MaodouThemePackage(
                name = "JSON",
                lightSlots = mapOf("accent" to 0xFF007AFF.toInt()),
                darkSlots = mapOf("accent" to 0xFF0A84FF.toInt()),
            )
        )
        val jsonResult = assertIs<ThemePackageDecodeResult.Success>(
            MaodouThemePackageCodec.decodeAuto(jsonText, targetVariant = "dark")
        )
        assertEquals(ThemePackageSource.MAODOU_JSON, jsonResult.source)
        assertEquals(0xFF007AFF.toInt(), jsonResult.themePackage.lightSlots["accent"])
        assertEquals(0xFF0A84FF.toInt(), jsonResult.themePackage.darkSlots["accent"])

        val atTheme = """
            // legacy TG theme
            actionBarDefaultAction=-14509328
            chat_inBubble=#FFFFFFFF
            unknownKey=#112233
        """.trimIndent()
        val atResult = assertIs<ThemePackageDecodeResult.Success>(
            MaodouThemePackageCodec.decodeAuto(atTheme, targetVariant = "dark")
        )
        assertEquals(ThemePackageSource.ATTHEME, atResult.source)
        assertTrue(atResult.themePackage.lightSlots.isEmpty())
        assertEquals(0xFF229AF0.toInt(), atResult.themePackage.darkSlots["accent"])
        assertEquals(0xFFFFFFFF.toInt(), atResult.themePackage.darkSlots["chat_inBubble"])

        val emptyAtTheme = assertIs<ThemePackageDecodeResult.Failure>(
            MaodouThemePackageCodec.decodeAuto("unknownKey=#123456", targetVariant = "light")
        )
        assertEquals(ThemePackageError.NoValidColors, emptyAtTheme.error)
    }

    @Test
    fun decodeAndDecodeAuto_stripUtf8Bom() {
        val jsonText = MaodouThemePackageCodec.encode(
            MaodouThemePackage(
                name = "BOM JSON",
                lightSlots = mapOf("accent" to 0x80000000.toInt()),
            )
        )

        val autoResult = assertIs<ThemePackageDecodeResult.Success>(
            MaodouThemePackageCodec.decodeAuto("\uFEFF  \n\t$jsonText", targetVariant = "light")
        )
        assertEquals(ThemePackageSource.MAODOU_JSON, autoResult.source)
        assertEquals("BOM JSON", autoResult.themePackage.name)
        assertEquals(0x80000000.toInt(), autoResult.themePackage.lightSlots["accent"])

        val directResult = assertIs<ThemePackageDecodeResult.Success>(
            MaodouThemePackageCodec.decode("\uFEFF$jsonText")
        )
        assertEquals(ThemePackageSource.MAODOU_JSON, directResult.source)
        assertEquals(0x80000000.toInt(), directResult.themePackage.lightSlots["accent"])

        val bomAtTheme = assertIs<ThemePackageDecodeResult.Success>(
            MaodouThemePackageCodec.decodeAuto("\uFEFFchat_inBubble=#80000000", targetVariant = "dark")
        )
        assertEquals(ThemePackageSource.ATTHEME, bomAtTheme.source)
        assertEquals(0x80000000.toInt(), bomAtTheme.themePackage.darkSlots["chat_inBubble"])

        val bomOnly = assertIs<ThemePackageDecodeResult.Failure>(
            MaodouThemePackageCodec.decodeAuto("\uFEFF \r\n\t")
        )
        assertEquals(ThemePackageError.Empty, bomOnly.error)
    }

    @Test
    fun decode_rejectsDeeplyNestedJsonWithoutStackOverflow() {
        val deep = buildString {
            append("{\"format\":\"maodou-theme/1\",\"name\":\"x\",\"slots\":")
            repeat(200) { append('[') }
            repeat(200) { append(']') }
            append('}')
        }
        val result = assertIs<ThemePackageDecodeResult.Failure>(MaodouThemePackageCodec.decode(deep))
        assertEquals(ThemePackageError.InvalidJson, result.error)

        // 字符串字面量里的括号不计入结构深度。
        val bracketsInName = MaodouThemePackageCodec.encode(
            MaodouThemePackage(name = "[[[[{{{{", lightSlots = mapOf("accent" to 0xFF3390EC.toInt()))
        )
        assertIs<ThemePackageDecodeResult.Success>(MaodouThemePackageCodec.decode(bracketsInName))
    }
}
