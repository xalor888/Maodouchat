package com.maodouchat.plugin

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.Base64
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec

class PluginManifestTest {

    @Test
    fun `decodes valid THEME manifest with light and dark variants`() {
        val raw = """
            {
              "format": "maodou-plugin/1",
              "id": "com.example.ocean-theme",
              "name": "Ocean Blue",
              "version": "1.2.0",
              "author": "Maodou Team",
              "description": "Cool ocean palette for light and dark mode.",
              "kind": "THEME",
              "theme": {
                "light": {
                  "accent": "#007AFF",
                  "chat_inBubble": "#80FFFFFF"
                },
                "dark": {
                  "accent": "#0A84FF",
                  "window_background": "#101622"
                }
              }
            }
        """.trimIndent()

        val result = PluginManifestCodec.decode(raw)
        assertTrue(result is PluginDecodeResult.Ok)
        val manifest = (result as PluginDecodeResult.Ok).manifest
        assertEquals(PluginManifestCodec.FORMAT_V1, manifest.format)
        assertEquals("com.example.ocean-theme", manifest.id)
        assertEquals("Ocean Blue", manifest.name)
        assertEquals("1.2.0", manifest.version)
        assertEquals("Maodou Team", manifest.author)
        assertEquals(PluginKind.THEME, manifest.kind)
        assertEquals(0xFF007AFF.toInt(), manifest.theme?.light?.get("accent"))
        assertEquals(0x80FFFFFF.toInt(), manifest.theme?.light?.get("chat_inBubble"))
        assertEquals(0xFF0A84FF.toInt(), manifest.theme?.dark?.get("accent"))
        assertEquals(0xFF101622.toInt(), manifest.theme?.dark?.get("window_background"))
        assertNull(manifest.ui)
    }

    @Test
    fun `decodes valid THEME manifest with flat slot shorthand`() {
        val raw = """
            {
              "format": "maodou-plugin/1",
              "id": "flat.theme",
              "name": "Flat Accent",
              "version": "1.0.0",
              "kind": "THEME",
              "theme": {
                "accent": "#34C759"
              }
            }
        """.trimIndent()

        val result = PluginManifestCodec.decode(raw)
        assertTrue(result is PluginDecodeResult.Ok)
        val manifest = (result as PluginDecodeResult.Ok).manifest
        assertEquals(0xFF34C759.toInt(), manifest.theme?.light?.get("accent"))
        assertEquals(0xFF34C759.toInt(), manifest.theme?.dark?.get("accent"))
    }

    @Test
    fun `decodes valid DECLARATIVE_UI manifest with message decorations`() {
        val raw = """
            {
              "format": "maodou-plugin/1",
              "id": "ui.badges.vip",
              "name": "Message Badges",
              "version": "0.1.0",
              "author": "Alice",
              "description": "Adds visual badges for code and urgent notes.",
              "kind": "DECLARATIVE_UI",
              "ui": {
                "messageDecorations": [
                  {
                    "id": "urgent-rule",
                    "match": {
                      "type": "TEXT",
                      "textContains": "URGENT"
                    },
                    "badge": {
                      "text": "Urgent",
                      "color": "#FF3B30"
                    }
                  },
                  {
                    "id": "image-rule",
                    "match": {
                      "type": "IMAGE"
                    },
                    "badge": {
                      "text": "Photo"
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val result = PluginManifestCodec.decode(raw)
        assertTrue(result is PluginDecodeResult.Ok)
        val manifest = (result as PluginDecodeResult.Ok).manifest
        assertEquals(PluginKind.DECLARATIVE_UI, manifest.kind)
        val rules = manifest.ui?.messageDecorations
        assertNotNull(rules)
        assertEquals(2, rules!!.size)
        assertEquals("urgent-rule", rules[0].id)
        assertEquals("TEXT", rules[0].match.type)
        assertEquals("URGENT", rules[0].match.textContains)
        assertEquals("Urgent", rules[0].badge?.text)
        assertEquals(0xFFFF3B30.toInt(), rules[0].badge?.color)
        assertEquals("Photo", rules[1].badge?.text)
        assertNull(rules[1].badge?.color)
    }

    @Test
    fun `rejects unsupported format`() {
        val raw = """
            {
              "format": "maodou-plugin/99",
              "id": "bad.format",
              "name": "Bad",
              "version": "1.0",
              "kind": "THEME"
            }
        """.trimIndent()

        val result = PluginManifestCodec.decode(raw) as PluginDecodeResult.Failure
        assertEquals("PLUGIN_UNSUPPORTED_FORMAT", result.reason)
        assertTrue(result.error is PluginError.UnsupportedFormat)
    }

    @Test
    fun `rejects invalid plugin ids`() {
        val invalidIds = listOf("ab", "InvalidUpper", "has space", "bad/slash", "a".repeat(65))
        for (badId in invalidIds) {
            val raw = """
                {
                  "format": "maodou-plugin/1",
                  "id": "$badId",
                  "name": "Test",
                  "version": "1.0",
                  "kind": "THEME"
                }
            """.trimIndent()
            val result = PluginManifestCodec.decode(raw) as PluginDecodeResult.Failure
            assertEquals("Failed for id='$badId'", "PLUGIN_INVALID_ID", result.reason)
        }
    }

    @Test
    fun `rejects invalid or overly long name`() {
        val tooLong = "x".repeat(PluginManifestCodec.MAX_NAME_LENGTH + 1)
        val rawTooLong = """
            {
              "format": "maodou-plugin/1",
              "id": "long.name",
              "name": "$tooLong",
              "version": "1.0",
              "kind": "THEME"
            }
        """.trimIndent()
        val resultTooLong = PluginManifestCodec.decode(rawTooLong) as PluginDecodeResult.Failure
        assertEquals("PLUGIN_INVALID_FIELD", resultTooLong.reason)

        val rawBlank = """
            {
              "format": "maodou-plugin/1",
              "id": "blank.name",
              "name": "   ",
              "version": "1.0",
              "kind": "THEME"
            }
        """.trimIndent()
        val resultBlank = PluginManifestCodec.decode(rawBlank) as PluginDecodeResult.Failure
        assertEquals("PLUGIN_INVALID_FIELD", resultBlank.reason)
    }

    @Test
    fun `rejects forbidden keys at top level and nested`() {
        val forbiddenKeys = listOf("script", "code", "eval", "wasm", "SCRIPT")
        for (key in forbiddenKeys) {
            val topLevel = """
                {
                  "format": "maodou-plugin/1",
                  "id": "evil.plugin",
                  "name": "Evil",
                  "version": "1.0",
                  "kind": "THEME",
                  "$key": "payload"
                }
            """.trimIndent()
            val topResult = PluginManifestCodec.decode(topLevel) as PluginDecodeResult.Failure
            assertEquals("Expected forbidden key rejection for '$key'", "PLUGIN_FORBIDDEN_KEY", topResult.reason)
            assertTrue(topResult.error is PluginError.ForbiddenKey)

            val nested = """
                {
                  "format": "maodou-plugin/1",
                  "id": "evil.nested",
                  "name": "Evil Nested",
                  "version": "1.0",
                  "kind": "DECLARATIVE_UI",
                  "ui": {
                    "messageDecorations": [
                      {
                        "id": "r1",
                        "match": { "type": "TEXT" },
                        "$key": "payload"
                      }
                    ]
                  }
                }
            """.trimIndent()
            val nestedResult = PluginManifestCodec.decode(nested) as PluginDecodeResult.Failure
            assertEquals("Expected nested forbidden key rejection for '$key'", "PLUGIN_FORBIDDEN_KEY", nestedResult.reason)
        }
    }

    @Test
    fun `allows forbidden words inside string values`() {
        val raw = """
            {
              "format": "maodou-plugin/1",
              "id": "coder.theme",
              "name": "Code Script Theme",
              "version": "1.0.0",
              "description": "Inspired by code editors and wasm docs, zero eval.",
              "kind": "THEME",
              "theme": {
                "light": { "accent": "#112233" }
              }
            }
        """.trimIndent()
        val result = PluginManifestCodec.decode(raw)
        assertTrue(result is PluginDecodeResult.Ok)
    }

    @Test
    fun `rejects invalid color values in theme and badge`() {
        val badColors = listOf("red", "#12345", "#GGGGGG", "123456", "#123456789")
        for (bad in badColors) {
            val themeRaw = """
                {
                  "format": "maodou-plugin/1",
                  "id": "bad.color.theme",
                  "name": "Bad Color",
                  "version": "1.0",
                  "kind": "THEME",
                  "theme": { "light": { "accent": "$bad" } }
                }
            """.trimIndent()
            val themeRes = PluginManifestCodec.decode(themeRaw) as PluginDecodeResult.Failure
            assertEquals("Expected PLUGIN_INVALID_COLOR for '$bad'", "PLUGIN_INVALID_COLOR", themeRes.reason)

            val badgeRaw = """
                {
                  "format": "maodou-plugin/1",
                  "id": "bad.color.badge",
                  "name": "Bad Badge Color",
                  "version": "1.0",
                  "kind": "DECLARATIVE_UI",
                  "ui": {
                    "messageDecorations": [
                      {
                        "id": "r1",
                        "match": { "type": "TEXT" },
                        "badge": { "text": "Hi", "color": "$bad" }
                      }
                    ]
                  }
                }
            """.trimIndent()
            val badgeRes = PluginManifestCodec.decode(badgeRaw) as PluginDecodeResult.Failure
            assertEquals("Expected PLUGIN_INVALID_COLOR for badge '$bad'", "PLUGIN_INVALID_COLOR", badgeRes.reason)
        }
    }

    @Test
    fun `rejects oversized payload and deep nesting`() {
        val padding = "a".repeat(PluginManifestCodec.MAX_SIZE_BYTES + 1)
        val tooBig = """{"format":"maodou-plugin/1","id":"big.one","name":"Big","version":"1","description":"$padding","kind":"THEME"}"""
        val bigResult = PluginManifestCodec.decode(tooBig) as PluginDecodeResult.Failure
        assertEquals("PLUGIN_TOO_LARGE", bigResult.reason)

        val deep = "{".repeat(PluginManifestCodec.MAX_NESTING_DEPTH + 10) + "}".repeat(PluginManifestCodec.MAX_NESTING_DEPTH + 10)
        val deepResult = PluginManifestCodec.decode(deep) as PluginDecodeResult.Failure
        assertEquals("PLUGIN_INVALID_JSON", deepResult.reason)
    }

    @Test
    fun `ignores unknown fields across sections`() {
        val raw = """
            {
              "format": "maodou-plugin/1",
              "id": "future.plugin",
              "name": "Future Plugin",
              "version": "2.0",
              "kind": "DECLARATIVE_UI",
              "futureTopField": 123,
              "theme": {
                "light": {
                  "accent": "#224466",
                  "unknown_slot": "#AABBCC"
                },
                "highContrast": { "accent": "#FFFFFF" }
              },
              "ui": {
                "futureExtension": [],
                "messageDecorations": [
                  {
                    "id": "d1",
                    "match": { "type": "TEXT", "futureMatcher": true },
                    "badge": { "text": "New", "color": "#00FF00", "icon": "star" },
                    "extra": "ok"
                  }
                ]
              }
            }
        """.trimIndent()

        val result = PluginManifestCodec.decode(raw)
        assertTrue(result is PluginDecodeResult.Ok)
        val manifest = (result as PluginDecodeResult.Ok).manifest
        assertEquals(mapOf("accent" to 0xFF224466.toInt()), manifest.theme?.light)
        assertEquals(1, manifest.ui?.messageDecorations?.size)
        assertEquals("New", manifest.ui?.messageDecorations?.first()?.badge?.text)
    }

    @Test
    fun `encode and decode round trip is deterministic`() {
        val rawA = """
            {
              "kind": "THEME",
              "theme": {
                "dark": { "window_background": "#111111", "accent": "#00ff00" },
                "light": { "unread_badge": "#ff0000", "accent": "#0000ff" }
              },
              "version": "1.0.0",
              "name": "Deterministic",
              "id": "det.theme",
              "format": "maodou-plugin/1"
            }
        """.trimIndent()
        val rawB = """
            {
              "format": "maodou-plugin/1",
              "id": "det.theme",
              "name": "Deterministic",
              "version": "1.0.0",
              "author": "",
              "description": "",
              "kind": "THEME",
              "theme": {
                "light": { "accent": "#FF0000FF", "unread_badge": "#FFFF0000" },
                "dark": { "accent": "#FF00FF00", "window_background": "#FF111111" }
              }
            }
        """.trimIndent()

        val mA = (PluginManifestCodec.decode(rawA) as PluginDecodeResult.Ok).manifest
        val mB = (PluginManifestCodec.decode(rawB) as PluginDecodeResult.Ok).manifest

        val encodedA = PluginManifestCodec.encode(mA)
        val encodedB = PluginManifestCodec.encode(mB)
        assertEquals(encodedA, encodedB)

        val roundTrip = (PluginManifestCodec.decode(encodedA) as PluginDecodeResult.Ok).manifest
        assertEquals(mA, roundTrip)
        assertEquals(encodedA, PluginManifestCodec.encode(roundTrip))
    }

    @Test
    fun `rejects empty match and duplicate rule ids`() {
        val emptyMatch = """
            {
              "format": "maodou-plugin/1",
              "id": "ui.empty.match",
              "name": "Empty Match",
              "version": "1.0",
              "kind": "DECLARATIVE_UI",
              "ui": {
                "messageDecorations": [
                  { "id": "r1", "match": {} }
                ]
              }
            }
        """.trimIndent()
        assertEquals("PLUGIN_INVALID_FIELD", (PluginManifestCodec.decode(emptyMatch) as PluginDecodeResult.Failure).reason)

        val dupRule = """
            {
              "format": "maodou-plugin/1",
              "id": "ui.dup.rule",
              "name": "Dup Rule",
              "version": "1.0",
              "kind": "DECLARATIVE_UI",
              "ui": {
                "messageDecorations": [
                  { "id": "dup", "match": { "type": "TEXT" } },
                  { "id": "dup", "match": { "type": "IMAGE" } }
                ]
              }
            }
        """.trimIndent()
        assertEquals("PLUGIN_INVALID_FIELD", (PluginManifestCodec.decode(dupRule) as PluginDecodeResult.Failure).reason)
    }

    @Test
    fun `accepts leading BOM and rejects blank or non-object JSON roots`() {
        val bomValid = "\uFEFF  \n" + """
            {
              "format": "maodou-plugin/1",
              "id": "bom.theme",
              "name": "BOM Theme",
              "version": "1.0.0",
              "kind": "THEME"
            }
        """.trimIndent()
        assertTrue(PluginManifestCodec.decode(bomValid) is PluginDecodeResult.Ok)

        for (blank in listOf("", "   \n\t", "\uFEFF   ")) {
            val failure = PluginManifestCodec.decode(blank) as PluginDecodeResult.Failure
            assertEquals(PluginError.Empty, failure.error)
            assertEquals("PLUGIN_EMPTY", failure.reason)
        }

        for (nonObject in listOf("[]", "\"text\"", "42", "true", "null")) {
            val failure = PluginManifestCodec.decode(nonObject) as PluginDecodeResult.Failure
            assertEquals(PluginError.InvalidJson, failure.error)
            assertEquals("PLUGIN_INVALID_JSON", failure.reason)
        }
    }

    @Test
    fun `rejects multi-byte oversized payload and preserves valid deep strings`() {
        val multiBytePadding = "中".repeat((PluginManifestCodec.MAX_SIZE_BYTES / 3) + 1)
        val rawTooBig = """{"format":"maodou-plugin/1","id":"big.utf8","name":"Big","version":"1","description":"$multiBytePadding","kind":"THEME"}"""
        val bigResult = PluginManifestCodec.decode(rawTooBig) as PluginDecodeResult.Failure
        assertEquals(PluginError.TooLarge, bigResult.error)

        val braceDescription = "{".repeat(60) + "}".repeat(60)
        val rawOk = """{"format":"maodou-plugin/1","id":"safe.braces","name":"Braces","version":"1","description":"$braceDescription","kind":"THEME"}"""
        assertTrue(PluginManifestCodec.decode(rawOk) is PluginDecodeResult.Ok)
    }

    @Test
    fun `rejects unicode-escaped forbidden keys and respects root locale for kind and forbidden keys`() {
        val escaped = """
            {
              "format": "maodou-plugin/1",
              "id": "evil.escape",
              "name": "Evil",
              "version": "1.0",
              "kind": "THEME",
              "\u0073cript": "alert(1)"
            }
        """.trimIndent()
        val escapedFailure = PluginManifestCodec.decode(escaped) as PluginDecodeResult.Failure
        assertEquals(PluginError.ForbiddenKey("script"), escapedFailure.error)

        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val lowerKind = """
                {
                  "format": "maodou-plugin/1",
                  "id": "tr.locale.ui",
                  "name": "Locale UI",
                  "version": "1.0",
                  "kind": "declarative_ui"
                }
            """.trimIndent()
            val decoded = PluginManifestCodec.decode(lowerKind) as PluginDecodeResult.Ok
            assertEquals(PluginKind.DECLARATIVE_UI, decoded.manifest.kind)

            val upperForbidden = """
                {
                  "format": "maodou-plugin/1",
                  "id": "tr.locale.evil",
                  "name": "Locale Evil",
                  "version": "1.0",
                  "kind": "THEME",
                  "signature": { "JAVASCRIPT": "x" }
                }
            """.trimIndent()
            val forbidden = PluginManifestCodec.decode(upperForbidden) as PluginDecodeResult.Failure
            assertEquals(PluginError.ForbiddenKey("JAVASCRIPT"), forbidden.error)
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun `validates non-string fields, empty sections, decoration limits, and color locations`() {
        val badFormat = """{"format":123,"id":"bad.fmt","name":"X","version":"1","kind":"THEME"}"""
        assertEquals(
            PluginError.UnsupportedFormat(null),
            (PluginManifestCodec.decode(badFormat) as PluginDecodeResult.Failure).error,
        )

        val badId = """{"format":"maodou-plugin/1","id":456,"name":"X","version":"1","kind":"THEME"}"""
        assertEquals(
            PluginError.InvalidId(null),
            (PluginManifestCodec.decode(badId) as PluginDecodeResult.Failure).error,
        )

        val badAuthor = """{"format":"maodou-plugin/1","id":"bad.author","name":"X","version":"1","author":123,"kind":"THEME"}"""
        assertEquals(
            PluginError.InvalidField("author"),
            (PluginManifestCodec.decode(badAuthor) as PluginDecodeResult.Failure).error,
        )

        val emptySections = """
            {
              "format": "maodou-plugin/1",
              "id": "empty.sections",
              "name": "Empty Sections",
              "version": "1.0",
              "author": null,
              "description": null,
              "kind": "THEME",
              "theme": { "light": {}, "dark": {} },
              "ui": { "messageDecorations": [] },
              "signature": null
            }
        """.trimIndent()
        val emptyOk = (PluginManifestCodec.decode(emptySections) as PluginDecodeResult.Ok).manifest
        assertEquals("", emptyOk.author)
        assertEquals("", emptyOk.description)
        assertNull(emptyOk.theme)
        assertNull(emptyOk.ui)
        assertNull(emptyOk.signature)

        val flatWithUnknown = """
            {
              "format": "maodou-plugin/1",
              "id": "flat.unknown",
              "name": "Flat Unknown",
              "version": "1.0",
              "kind": "THEME",
              "theme": { "accent": "#112233", "unknown_slot": 999 }
            }
        """.trimIndent()
        val flatOk = (PluginManifestCodec.decode(flatWithUnknown) as PluginDecodeResult.Ok).manifest
        assertEquals(mapOf("accent" to 0xFF112233.toInt()), flatOk.theme?.light)
        assertEquals(mapOf("accent" to 0xFF112233.toInt()), flatOk.theme?.dark)

        val nullSlotColor = """
            {
              "format": "maodou-plugin/1",
              "id": "null.color",
              "name": "Null Color",
              "version": "1.0",
              "kind": "THEME",
              "theme": { "light": { "accent": null } }
            }
        """.trimIndent()
        assertEquals(
            PluginError.InvalidColor("theme.light.accent", "null"),
            (PluginManifestCodec.decode(nullSlotColor) as PluginDecodeResult.Failure).error,
        )

        val numericBadgeColor = """
            {
              "format": "maodou-plugin/1",
              "id": "num.badge",
              "name": "Num Badge",
              "version": "1.0",
              "kind": "DECLARATIVE_UI",
              "ui": {
                "messageDecorations": [
                  { "id": "r1", "match": { "type": "TEXT" }, "badge": { "text": "Hi", "color": 42 } }
                ]
              }
            }
        """.trimIndent()
        assertEquals(
            PluginError.InvalidColor("ui.messageDecorations[0].badge.color", "42"),
            (PluginManifestCodec.decode(numericBadgeColor) as PluginDecodeResult.Failure).error,
        )

        val blankMatchType = """
            {
              "format": "maodou-plugin/1",
              "id": "blank.match",
              "name": "Blank Match",
              "version": "1.0",
              "kind": "DECLARATIVE_UI",
              "ui": {
                "messageDecorations": [
                  { "id": "r1", "match": { "type": "   " } }
                ]
              }
            }
        """.trimIndent()
        assertEquals(
            PluginError.InvalidField("ui.messageDecorations[0].match"),
            (PluginManifestCodec.decode(blankMatchType) as PluginDecodeResult.Failure).error,
        )

        val maxRules = (0 until PluginManifestCodec.MAX_DECORATIONS)
            .joinToString(",") { """{"id":"r$it","match":{"type":"TEXT"}}""" }
        val okLimit = """{"format":"maodou-plugin/1","id":"limit.ok","name":"OK","version":"1","kind":"DECLARATIVE_UI","ui":{"messageDecorations":[$maxRules]}}"""
        assertTrue(PluginManifestCodec.decode(okLimit) is PluginDecodeResult.Ok)

        val overRules = (0..PluginManifestCodec.MAX_DECORATIONS)
            .joinToString(",") { """{"id":"r$it","match":{"type":"TEXT"}}""" }
        val overLimit = """{"format":"maodou-plugin/1","id":"limit.over","name":"Over","version":"1","kind":"DECLARATIVE_UI","ui":{"messageDecorations":[$overRules]}}"""
        assertEquals(
            PluginError.InvalidField("ui.messageDecorations"),
            (PluginManifestCodec.decode(overLimit) as PluginDecodeResult.Failure).error,
        )
    }

    @Test
    fun `signature trims algo only and rejects padded key or sig`() {
        val keyGen = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }
        val keyPair = keyGen.generateKeyPair()
        val base = PluginManifest(
            id = "sig.trim.test",
            name = "Sig Trim",
            version = "1.0.0",
            kind = PluginKind.THEME,
            theme = PluginTheme(dark = mapOf("accent" to 0xFF123456.toInt())),
        )
        val payload = PluginManifestCodec.encode(base).toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance("SHA256withECDSA").apply {
            initSign(keyPair.private)
            update(payload)
        }
        val pubB64 = Base64.getEncoder().encodeToString(keyPair.public.encoded)
        val sigB64 = Base64.getEncoder().encodeToString(signer.sign())

        val paddedAlgo = """
            {
              "format": "maodou-plugin/1",
              "id": "sig.trim.test",
              "name": "Sig Trim",
              "version": "1.0.0",
              "kind": "THEME",
              "theme": { "dark": { "accent": "#123456" } },
              "signature": { "algo": "  ecdsa-p256-sha256  ", "publicKey": "$pubB64", "sig": "$sigB64" }
            }
        """.trimIndent()
        val ok = (PluginManifestCodec.decode(paddedAlgo) as PluginDecodeResult.Ok).manifest
        assertEquals(PluginSignatureVerifier.ALGO_ECDSA_P256_SHA256, ok.signature?.algo)
        assertEquals(SignatureVerdict.Verified, PluginSignatureVerifier.verify(ok))

        val paddedKey = paddedAlgo.replace(pubB64, " $pubB64 ")
        assertEquals(
            PluginError.InvalidSignature(PluginSignatureVerifier.ERROR_INVALID_KEY),
            (PluginManifestCodec.decode(paddedKey) as PluginDecodeResult.Failure).error,
        )

        val paddedSig = paddedAlgo.replace(sigB64, " $sigB64 ")
        assertEquals(
            PluginError.InvalidSignature(PluginSignatureVerifier.ERROR_INVALID_BYTES),
            (PluginManifestCodec.decode(paddedSig) as PluginDecodeResult.Failure).error,
        )
    }

    @Test
    fun `encode canonical layout and encodeToJsonObject stay exact`() {
        val manifest = PluginManifest(
            id = "canon.theme",
            name = "Canon",
            version = "1.0.0",
            kind = PluginKind.THEME,
            theme = PluginTheme(
                dark = mapOf(
                    "window_background" to 0xFF101622.toInt(),
                    "accent" to 0xFF0A84FF.toInt(),
                    "ignored_unknown" to 0xFF000000.toInt(),
                ),
            ),
        )
        val expected = """
            {
                "format": "maodou-plugin/1",
                "id": "canon.theme",
                "name": "Canon",
                "version": "1.0.0",
                "author": "",
                "description": "",
                "kind": "THEME",
                "theme": {
                    "light": {},
                    "dark": {
                        "accent": "#FF0A84FF",
                        "window_background": "#FF101622"
                    }
                }
            }
        """.trimIndent()

        val encoded = PluginManifestCodec.encode(manifest)
        assertEquals(expected, encoded)
        assertEquals(
            Json.parseToJsonElement(encoded),
            PluginManifestCodec.encodeToJsonObject(manifest),
        )
    }
}
