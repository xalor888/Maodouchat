package com.maodouchat.server.architecture

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * 守卫 `/api/chats` 路由族的分层边界：路由文件只做「参数校验 + 调 service + 组装响应」，
 * 不得直接引用 `repository/` 里的任何仓储或扩展函数。
 *
 * 背景：`docs/full-project-refactor-checklist.md` 把「route→service→repository」写成中心契约，
 * 但 `ConversationQueryRoutes` / `ConversationCreateRoutes` / `ConversationJoinRoutes` 此前直接
 * 持有 `ConversationQueryRepository`，路由层既做鉴权又做读模型装配。这里把这组路由收敛到
 * 唯一入口 [com.maodouchat.server.service.ConversationQueryService]。
 *
 * 判定口径是**文本扫描**（剥注释后按 `com.maodouchat.server.repository` 包引用处计数），
 * 与 `ServerArchitectureTest` 同款——宁可多报，不可漏报。`UserRepository` 不在此列：
 * 它只被跨切面的 `rejectIfSuspended` 封禁门卫使用，不是会话读模型。
 */
class ConversationRouteServiceBoundaryTest {

    @Test
    fun `chats route family does not reference repository directly`() {
        val files = listOf(
            "ConversationQueryRoutes.kt",
            "ConversationCreateRoutes.kt",
            "ConversationJoinRoutes.kt",
        )
        val offenders = mutableListOf<String>()
        files.forEach { name ->
            val code = stripComments(locate("src/main/kotlin/com/maodouchat/server/plugins/$name").readText())
            val hits = REPOSITORY_PACKAGE_REFERENCE.findAll(code).count()
            if (hits > 0) offenders += "$name ($hits)"
        }
        assertEquals(
            emptyList(),
            offenders,
            "chats 路由族不得直接引用 repository/；把读模型/装配下沉到 ConversationQueryService。",
        )
    }

    @Test
    fun `query service owns the participant-gated read model`() {
        val code = stripComments(
            locate("src/main/kotlin/com/maodouchat/server/service/ConversationQueryService.kt").readText()
        )
        listOf("listForUser", "getById", "getForParticipant").forEach { name ->
            assertTrue(
                Regex("fun $name\\(").containsMatchIn(code),
                "ConversationQueryService 必须提供 $name 入口。",
            )
        }
    }

    private fun locate(relative: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, relative).takeIf { it.isFile }?.let { return it }
            File(dir, "server/$relative").takeIf { it.isFile }?.let { return it }
            dir = dir.parentFile
        }
        fail("找不到源码文件 $relative（从 user.dir=${System.getProperty("user.dir")} 向上查找均失败）")
    }

    /** 与 ServerArchitectureTest 同口径：剥掉注释，避免注释里的引用误判。 */
    private fun stripComments(text: String): String {
        val out = StringBuilder(text.length)
        var state = 0
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val n = if (i + 1 < text.length) text[i + 1] else ' '
            when (state) {
                0 -> when {
                    c == '/' && n == '/' -> { state = 1; i++ }
                    c == '/' && n == '*' -> { state = 2; i++ }
                    c == '"' -> { state = 3; out.append(c) }
                    c == '\'' -> { state = 4; out.append(c) }
                    else -> out.append(c)
                }
                1 -> if (c == '\n') { state = 0; out.append(c) }
                2 -> if (c == '*' && n == '/') { state = 0; i++ }
                3 -> {
                    out.append(c)
                    if (c == '\\') { out.append(n); i++ } else if (c == '"') state = 0
                }
                4 -> {
                    out.append(c)
                    if (c == '\\') { out.append(n); i++ } else if (c == '\'') state = 0
                }
            }
            i++
        }
        return out.toString()
    }

    private companion object {
        /** `repository/` 包引用（import 或全限定名），排除跨切面的 `UserRepository` 封禁门卫。 */
        val REPOSITORY_PACKAGE_REFERENCE = Regex(
            """com\.maodouchat\.server\.repository\.(?!UserRepository\b)"""
        )
    }
}
