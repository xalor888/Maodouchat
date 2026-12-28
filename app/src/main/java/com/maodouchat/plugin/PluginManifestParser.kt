package com.maodouchat.plugin

import com.maodouchat.domain.messaging.MaodouThemePackageCodec
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale

internal object PluginManifestParser {
    private sealed interface ParseOutcome<out T> {
        data class Ok<T>(val value: T) : ParseOutcome<T>
        data class Err(val error: PluginError) : ParseOutcome<Nothing>
    }

    private inline fun <T> ParseOutcome<T>.getOrReturn(onError: (PluginError) -> Nothing): T =
        when (this) {
            is ParseOutcome.Ok -> value
            is ParseOutcome.Err -> onError(error)
        }

    fun decode(text: String): PluginDecodeResult {
        if (PluginManifestGuard.exceedsMaxSize(text)) {
            return PluginDecodeResult.Failure(PluginError.TooLarge)
        }
        val normalized = PluginManifestGuard.normalize(text)
        if (normalized.isBlank()) {
            return PluginDecodeResult.Failure(PluginError.Empty)
        }
        if (PluginManifestGuard.exceedsJsonNestingDepth(normalized)) {
            return PluginDecodeResult.Failure(PluginError.InvalidJson)
        }
        val root = try {
            PluginManifestEncoder.json.parseToJsonElement(normalized) as? JsonObject
                ?: return PluginDecodeResult.Failure(PluginError.InvalidJson)
        } catch (_: Exception) {
            return PluginDecodeResult.Failure(PluginError.InvalidJson)
        }

        PluginManifestGuard.findForbiddenKey(root)?.let { key ->
            return PluginDecodeResult.Failure(PluginError.ForbiddenKey(key))
        }

        val format = stringOrNull(root["format"])
        if (format != PluginManifestCodec.FORMAT_V1) {
            return PluginDecodeResult.Failure(PluginError.UnsupportedFormat(format))
        }

        val id = stringOrNull(root["id"])?.trim()
        if (id == null || !PluginManifestCodec.ID_REGEX.matches(id)) {
            return PluginDecodeResult.Failure(PluginError.InvalidId(id))
        }

        val name = parseRequiredString(root["name"], "name", PluginManifestCodec.MAX_NAME_LENGTH)
            .getOrReturn { return PluginDecodeResult.Failure(it) }
        val version = parseRequiredString(root["version"], "version", PluginManifestCodec.MAX_VERSION_LENGTH)
            .getOrReturn { return PluginDecodeResult.Failure(it) }
        val author = parseOptionalString(root["author"], "author", PluginManifestCodec.MAX_AUTHOR_LENGTH)
            .getOrReturn { return PluginDecodeResult.Failure(it) }
        val description = parseOptionalString(
            root["description"],
            "description",
            PluginManifestCodec.MAX_DESCRIPTION_LENGTH,
        ).getOrReturn { return PluginDecodeResult.Failure(it) }
        val kind = parseKind(root["kind"])
            .getOrReturn { return PluginDecodeResult.Failure(it) }
        val theme = parseTheme(root["theme"])
            .getOrReturn { return PluginDecodeResult.Failure(it) }
        val ui = parseUiSpec(root["ui"])
            .getOrReturn { return PluginDecodeResult.Failure(it) }
        val signature = parseSignature(root["signature"])
            .getOrReturn { return PluginDecodeResult.Failure(it) }

        return PluginDecodeResult.Ok(
            PluginManifest(
                format = PluginManifestCodec.FORMAT_V1,
                id = id,
                name = name,
                version = version,
                author = author,
                description = description,
                kind = kind,
                theme = theme,
                ui = ui,
                signature = signature,
            ),
        )
    }

    private fun parseKind(elem: JsonElement?): ParseOutcome<PluginKind> {
        val kindRaw = stringOrNull(elem)?.trim()?.uppercase(Locale.ROOT)
        val kind = when (kindRaw) {
            PluginKind.THEME.name -> PluginKind.THEME
            PluginKind.DECLARATIVE_UI.name -> PluginKind.DECLARATIVE_UI
            else -> return ParseOutcome.Err(PluginError.InvalidField("kind"))
        }
        return ParseOutcome.Ok(kind)
    }

    private fun parseTheme(elem: JsonElement?): ParseOutcome<PluginTheme?> {
        if (elem == null || elem is JsonNull) return ParseOutcome.Ok(null)
        if (elem !is JsonObject) {
            return ParseOutcome.Err(PluginError.InvalidField("theme"))
        }
        val hasLight = elem.containsKey("light")
        val hasDark = elem.containsKey("dark")
        val parsed = if (hasLight || hasDark) {
            val light = parseSlotMap("theme.light", elem["light"])
                .getOrReturn { return ParseOutcome.Err(it) }
            val dark = parseSlotMap("theme.dark", elem["dark"])
                .getOrReturn { return ParseOutcome.Err(it) }
            PluginTheme(light = light, dark = dark)
        } else {
            val flat = parseSlotMap("theme", elem)
                .getOrReturn { return ParseOutcome.Err(it) }
            PluginTheme(light = flat, dark = flat)
        }
        return ParseOutcome.Ok(parsed.takeIf { !it.isEmpty })
    }

    private fun parseSlotMap(location: String, elem: JsonElement?): ParseOutcome<Map<String, Int>> {
        if (elem == null || elem is JsonNull) return ParseOutcome.Ok(emptyMap())
        if (elem !is JsonObject) {
            return ParseOutcome.Err(PluginError.InvalidField(location))
        }
        val out = LinkedHashMap<String, Int>()
        for ((slotKey, rawValue) in elem) {
            if (slotKey !in PluginManifestCodec.KNOWN_SLOTS) continue
            val parsed = parseHexColor("$location.$slotKey", rawValue)
                .getOrReturn { return ParseOutcome.Err(it) }
            out[slotKey] = parsed
        }
        return ParseOutcome.Ok(out)
    }

    private fun parseUiSpec(elem: JsonElement?): ParseOutcome<PluginUiSpec?> {
        if (elem == null || elem is JsonNull) return ParseOutcome.Ok(null)
        if (elem !is JsonObject) {
            return ParseOutcome.Err(PluginError.InvalidField("ui"))
        }
        val decsElem = elem["messageDecorations"]
        if (decsElem == null || decsElem is JsonNull) {
            return ParseOutcome.Ok(null)
        }
        if (decsElem !is JsonArray || decsElem.size > PluginManifestCodec.MAX_DECORATIONS) {
            return ParseOutcome.Err(PluginError.InvalidField("ui.messageDecorations"))
        }
        val rules = ArrayList<MessageDecorationRule>(decsElem.size)
        val seenIds = HashSet<String>(decsElem.size)
        for (index in decsElem.indices) {
            val rule = parseDecorationRule(index, decsElem[index], seenIds)
                .getOrReturn { return ParseOutcome.Err(it) }
            rules.add(rule)
        }
        val spec = PluginUiSpec(messageDecorations = rules)
        return ParseOutcome.Ok(spec.takeIf { !it.isEmpty })
    }

    private fun parseDecorationRule(
        index: Int,
        elem: JsonElement,
        seenIds: MutableSet<String>,
    ): ParseOutcome<MessageDecorationRule> {
        val basePath = "ui.messageDecorations[$index]"
        val ruleObj = elem as? JsonObject
            ?: return ParseOutcome.Err(PluginError.InvalidField(basePath))
        val ruleId = stringOrNull(ruleObj["id"])?.trim()
        if (ruleId == null || !PluginManifestCodec.RULE_ID_REGEX.matches(ruleId) || !seenIds.add(ruleId)) {
            return ParseOutcome.Err(PluginError.InvalidField("$basePath.id"))
        }
        val match = parseDecorationMatch(basePath, ruleObj["match"])
            .getOrReturn { return ParseOutcome.Err(it) }
        val badge = parseDecorationBadge(basePath, ruleObj["badge"])
            .getOrReturn { return ParseOutcome.Err(it) }
        return ParseOutcome.Ok(MessageDecorationRule(id = ruleId, match = match, badge = badge))
    }

    private fun parseDecorationMatch(basePath: String, elem: JsonElement?): ParseOutcome<DecorationMatch> {
        val matchPath = "$basePath.match"
        val matchObj = elem as? JsonObject
            ?: return ParseOutcome.Err(PluginError.InvalidField(matchPath))
        val matchType = parseOptionalString(
            matchObj["type"],
            "$matchPath.type",
            PluginManifestCodec.MAX_MATCH_TYPE_LENGTH,
        ).getOrReturn { return ParseOutcome.Err(it) }
            .takeIf { it.isNotEmpty() }
        val matchTextContains = parseOptionalString(
            matchObj["textContains"],
            "$matchPath.textContains",
            PluginManifestCodec.MAX_MATCH_TEXT_LENGTH,
        ).getOrReturn { return ParseOutcome.Err(it) }
            .takeIf { it.isNotEmpty() }
        if (matchType == null && matchTextContains == null) {
            return ParseOutcome.Err(PluginError.InvalidField(matchPath))
        }
        return ParseOutcome.Ok(DecorationMatch(type = matchType, textContains = matchTextContains))
    }

    private fun parseDecorationBadge(basePath: String, elem: JsonElement?): ParseOutcome<DecorationBadge?> {
        if (elem == null || elem is JsonNull) return ParseOutcome.Ok(null)
        val badgePath = "$basePath.badge"
        val badgeObj = elem as? JsonObject
            ?: return ParseOutcome.Err(PluginError.InvalidField(badgePath))
        val badgeText = parseRequiredString(
            badgeObj["text"],
            "$badgePath.text",
            PluginManifestCodec.MAX_BADGE_TEXT_LENGTH,
        ).getOrReturn { return ParseOutcome.Err(it) }
        val colorElem = badgeObj["color"]
        val badgeColor = if (colorElem == null || colorElem is JsonNull) {
            null
        } else {
            parseHexColor("$badgePath.color", colorElem)
                .getOrReturn { return ParseOutcome.Err(it) }
        }
        return ParseOutcome.Ok(DecorationBadge(text = badgeText, color = badgeColor))
    }

    private fun parseSignature(elem: JsonElement?): ParseOutcome<PluginSignature?> {
        if (elem == null || elem is JsonNull) return ParseOutcome.Ok(null)
        if (elem !is JsonObject) {
            return ParseOutcome.Err(PluginError.InvalidSignature("signature must be an object"))
        }
        val algo = stringOrNull(elem["algo"])?.trim()
            ?: return ParseOutcome.Err(PluginError.InvalidSignature("missing algo"))
        val publicKey = stringOrNull(elem["publicKey"])
            ?: return ParseOutcome.Err(PluginError.InvalidSignature("missing publicKey"))
        val sig = stringOrNull(elem["sig"])
            ?: return ParseOutcome.Err(PluginError.InvalidSignature("missing sig"))
        val candidate = PluginSignature(algo = algo, publicKey = publicKey, sig = sig)
        val invalidReason = PluginSignatureVerifier.validateSignature(candidate)
        if (invalidReason != null) {
            return ParseOutcome.Err(PluginError.InvalidSignature(invalidReason))
        }
        return ParseOutcome.Ok(candidate)
    }

    private fun parseRequiredString(elem: JsonElement?, field: String, maxLen: Int): ParseOutcome<String> =
        parseTrimmedString(elem = elem, field = field, maxLen = maxLen, required = true)

    private fun parseOptionalString(elem: JsonElement?, field: String, maxLen: Int): ParseOutcome<String> =
        if (elem == null || elem is JsonNull) {
            ParseOutcome.Ok("")
        } else {
            parseTrimmedString(elem = elem, field = field, maxLen = maxLen, required = false)
        }

    private fun parseTrimmedString(
        elem: JsonElement?,
        field: String,
        maxLen: Int,
        required: Boolean,
    ): ParseOutcome<String> {
        val content = stringOrNull(elem)
            ?: return ParseOutcome.Err(PluginError.InvalidField(field))
        val value = content.trim()
        if ((required && value.isEmpty()) || value.length > maxLen) {
            return ParseOutcome.Err(PluginError.InvalidField(field))
        }
        return ParseOutcome.Ok(value)
    }

    private fun parseHexColor(location: String, elem: JsonElement): ParseOutcome<Int> {
        val content = stringOrNull(elem)
            ?: return ParseOutcome.Err(PluginError.InvalidColor(location, elem.toString()))
        val parsed = MaodouThemePackageCodec.parseStrictHexColor(content)
            ?: return ParseOutcome.Err(PluginError.InvalidColor(location, content))
        return ParseOutcome.Ok(parsed)
    }

    private fun stringOrNull(elem: JsonElement?): String? =
        (elem as? JsonPrimitive)?.takeIf { it.isString }?.content
}
