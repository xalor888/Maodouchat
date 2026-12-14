package com.maodouchat.server.service

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Minimal JSON Schema validation for MCP `tools/call` arguments.
 *
 * The external tool catalog only uses object/string/integer/boolean/enum/min/max/additionalProperties,
 * so this deliberately avoids pulling a JSON Schema dependency into the server build. Type errors are
 * reported as JSON-RPC -32602 by [AiMcpService].
 */
internal object AiMcpSchemaValidator {

    fun validate(arguments: JsonObject, schema: JsonObject): String? {
        val properties = schema["properties"] as? JsonObject ?: JsonObject(emptyMap())
        val required = (schema["required"] as? JsonArray)
            ?.mapNotNull { element ->
                (element as? JsonPrimitive)
                    ?.takeIf { it.isString }
                    ?.content
            }
            .orEmpty()

        if ((schema["additionalProperties"] as? JsonPrimitive)?.content == "false") {
            val unknown = arguments.keys.filterNot { it in properties.keys }
            if (unknown.isNotEmpty()) return "unexpected argument '${unknown.sorted().first()}'"
        }

        required.forEach { key ->
            val value = arguments[key]
            if (value == null || value is kotlinx.serialization.json.JsonNull) {
                return "missing required argument '$key'"
            }
        }

        properties.forEach { (key, rawSchema) ->
            val propertySchema = rawSchema as? JsonObject ?: return@forEach
            val value = arguments[key] ?: return@forEach
            validateValue(key, value, propertySchema)?.let { return it }
        }
        return null
    }

    private fun validateValue(key: String, value: JsonElement, schema: JsonObject): String? {
        when (schema["type"]?.let { (it as? JsonPrimitive)?.content }) {
            "string" -> {
                if (value !is JsonPrimitive || !value.isString) return "argument '$key' must be a string"
                val text = value.content
                val minimum = schema.intValue("minLength")
                if (minimum != null && text.length < minimum) {
                    return "argument '$key' must be at least $minimum characters"
                }
                val maximum = schema.intValue("maxLength")
                if (maximum != null && text.length > maximum) {
                    return "argument '$key' must be at most $maximum characters"
                }
                val enumValues = (schema["enum"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { primitive -> primitive.isString }?.content }
                    .orEmpty()
                if (enumValues.isNotEmpty() && text !in enumValues) {
                    return "argument '$key' must be one of: ${enumValues.joinToString()}"
                }
            }

            "integer" -> {
                if (value !is JsonPrimitive || value.isString) return "argument '$key' must be an integer"
                val number = value.content.toLongOrNull() ?: return "argument '$key' must be an integer"
                schema.intValue("minimum")?.let { minimum ->
                    if (number < minimum) return "argument '$key' must be >= $minimum"
                }
                schema.intValue("maximum")?.let { maximum ->
                    if (number > maximum) return "argument '$key' must be <= $maximum"
                }
            }

            "number" -> {
                if (value !is JsonPrimitive || value.isString) return "argument '$key' must be a number"
                val number = value.content.toDoubleOrNull() ?: return "argument '$key' must be a number"
                schema.doubleValue("minimum")?.let { minimum ->
                    if (number < minimum) return "argument '$key' must be >= $minimum"
                }
                schema.doubleValue("maximum")?.let { maximum ->
                    if (number > maximum) return "argument '$key' must be <= $maximum"
                }
            }

            "boolean" -> {
                if (value !is JsonPrimitive || value.isString) return "argument '$key' must be a boolean"
                if (value.content != "true" && value.content != "false") {
                    return "argument '$key' must be a boolean"
                }
            }

            "object" -> if (value !is JsonObject) return "argument '$key' must be an object"
            "array" -> if (value !is JsonArray) return "argument '$key' must be an array"
        }
        return null
    }

    private fun JsonObject.intValue(key: String): Int? =
        (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

    private fun JsonObject.doubleValue(key: String): Double? =
        (this[key] as? JsonPrimitive)?.content?.toDoubleOrNull()
}
