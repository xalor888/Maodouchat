package com.maodouchat.server

import com.maodouchat.server.service.AiMcpReadExecutor
import com.maodouchat.server.service.AiMcpRisk
import com.maodouchat.server.service.aiMcpExternalTools
import com.maodouchat.server.service.aiMcpTools
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 对外 MCP 工具面与执行器必须一一对应，避免「列了但调不到」或「藏了没列」。 */
class AiMcpExternalCatalogTest {

    @Test
    fun `external tools match the executor and the app catalog`() {
        val names = aiMcpExternalTools.map { it.name }
        assertEquals(names.size, names.distinct().size)
        assertEquals(AiMcpReadExecutor.SUPPORTED_TOOL_NAMES, names.toSet())
        aiMcpExternalTools.forEach { tool ->
            val source = aiMcpTools.firstOrNull { it.name == tool.name }
                ?: error("${tool.name} not in generated app catalog")
            assertEquals(AiMcpRisk.READ, source.risk, "${tool.name} must be read-only")
            assertTrue(tool.description.isNotBlank())
            assertTrue(tool.title.isNotBlank())
            val schema = tool.inputSchema
            assertEquals(
                "https://json-schema.org/draft/2020-12/schema",
                schema["\$schema"]!!.jsonPrimitive.content
            )
            assertEquals("object", schema["type"]!!.jsonPrimitive.content)
            assertEquals("false", schema["additionalProperties"]!!.jsonPrimitive.content)
            assertTrue(schema["properties"]!!.jsonObject.keys.containsAll(
                (schema["required"] as kotlinx.serialization.json.JsonArray).map {
                    it.jsonPrimitive.content
                }
            ))
        }
    }
}
