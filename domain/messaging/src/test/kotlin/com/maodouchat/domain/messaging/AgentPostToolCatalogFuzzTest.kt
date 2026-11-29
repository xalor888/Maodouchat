// Fuzz / random-oracle tests for the post tool specs (checklist line 931,
// 237th block). Test-only, zero production changes. Oracle is hand-written:
// the four specs' names, descriptions, parameters, required lists and risk.
package com.maodouchat.domain.messaging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AgentPostToolCatalogFuzzTest {

    private val allSpecs = listOf(
        createTextPostToolSpec,
        likePostToolSpec,
        commentOnPostToolSpec,
        deletePostToolSpec
    )

    @Test
    fun pinnedSpecs() {
        assertEquals(
            ToolSpec(
                name = "create_text_post",
                description = "Create a text Explore post (no images). Requires approval.",
                parameters = mapOf(
                    "text" to Parameter("string", "Post body"),
                    "visibility" to Parameter(
                        "string",
                        "PUBLIC, CONTACTS, or PRIVATE",
                        enumValues = listOf("PUBLIC", "CONTACTS", "PRIVATE")
                    )
                ),
                required = listOf("text"),
                risk = Risk.WRITE
            ),
            createTextPostToolSpec
        )
        assertEquals(
            ToolSpec(
                name = "like_post",
                description = "Like or unlike an Explore post. Requires approval.",
                parameters = mapOf(
                    "postId" to Parameter("string", "Post id"),
                    "liked" to Parameter("boolean", "true=like, false=unlike")
                ),
                required = listOf("postId", "liked"),
                risk = Risk.WRITE
            ),
            likePostToolSpec
        )
        assertEquals(
            ToolSpec(
                name = "comment_on_post",
                description = "Comment on an Explore post. Requires approval.",
                parameters = mapOf(
                    "postId" to Parameter("string", "Post id"),
                    "text" to Parameter("string", "Comment body")
                ),
                required = listOf("postId", "text"),
                risk = Risk.WRITE
            ),
            commentOnPostToolSpec
        )
        assertEquals(
            ToolSpec(
                name = "delete_post",
                description = "Delete an Explore post you own. Requires approval.",
                parameters = mapOf("postId" to Parameter("string", "Post id")),
                required = listOf("postId"),
                risk = Risk.WRITE
            ),
            deletePostToolSpec
        )
    }

    @Test
    fun namesAreUnique() {
        val names = allSpecs.map { it.name }
        assertEquals(allSpecs.size, names.toSet().size)
        assertTrue(names.all { it.isNotBlank() })
    }

    @Test
    fun allSpecsRequireApprovalRisk() {
        assertTrue(allSpecs.all { it.risk == Risk.WRITE })
    }

    @Test
    fun requiredIsSubsetOfParameters() {
        for (spec in allSpecs) {
            assertTrue(spec.required.all { it in spec.parameters })
            assertTrue(spec.parameters.values.all { it.type.isNotBlank() && it.description.isNotBlank() })
        }
        assertEquals(
            listOf("PUBLIC", "CONTACTS", "PRIVATE"),
            createTextPostToolSpec.parameters.getValue("visibility").enumValues
        )
    }
}
