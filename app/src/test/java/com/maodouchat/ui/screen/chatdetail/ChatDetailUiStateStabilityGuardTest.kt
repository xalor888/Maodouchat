package com.maodouchat.ui.screen.chatdetail

import com.maodouchat.core.model.ChatDetailUiState
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Modifier

/**
 * 渲染性能护栏：`ChatDetailUiState` 为什么不能直接标 `@Immutable`。
 *
 * `ArchitectureTest.coreAndDomainMustNotDependOnAndroid` 禁止 core/domain 依赖任何
 * `androidx` 类（含 `androidx.compose.runtime.Immutable`），所以在 core/model 里给它加
 * `@Immutable` 会让架构门禁变红——这条测试把该约束钉住，避免以后有人「顺手加注解」
 * 又把门禁弄红，或者误以为行内仍收整块 state 也能跳过。
 *
 * 真正的修法是 app 层的窄输入快照：`ChatDetailTimelineRowInputs`
 * （见 `ChatDetailTimelineRowStabilityTest`）。这里补两条结构断言：快照必须字段只读、
 * 且不包含输入文本。
 */
class ChatDetailUiStateStabilityGuardTest {

    @Test
    fun coreModelStateMustNotCarryComposeAnnotations() {
        val annotations = ChatDetailUiState::class.java.annotations.map { it.annotationClass.qualifiedName }
        assertTrue(
            "ChatDetailUiState 不能带 androidx.compose 注解（会触发 core/domain 架构门禁）：$annotations",
            annotations.none { it?.startsWith("androidx.compose") == true },
        )
    }

    @Test
    fun rowInputsHasOnlyReadOnlyFields() {
        val mutableFields = ChatDetailTimelineRowInputs::class.java.declaredFields
            .filterNot { Modifier.isStatic(it.modifiers) }
            .filterNot { it.isSynthetic }
            .filterNot { Modifier.isFinal(it.modifiers) }
        assertTrue("行输入快照不允许可变字段：$mutableFields", mutableFields.isEmpty())
    }

    @Test
    fun rowInputsCarriesNoComposerText() {
        val names = ChatDetailTimelineRowInputs::class.java.declaredFields.map { it.name.lowercase() }
        assertTrue(
            "行输入快照不能带输入文本，否则敲键盘会波及所有气泡：$names",
            names.none { it.contains("inputtext") || it.contains("draft") },
        )
    }

    @Test
    fun callbacksBundleHasOnlyReadOnlyFields() {
        val mutableFields = ChatDetailTimelineCallbacks::class.java.declaredFields
            .filterNot { Modifier.isStatic(it.modifiers) }
            .filterNot { it.isSynthetic }
            .filterNot { Modifier.isFinal(it.modifiers) }
        assertTrue("回调集合不允许可变字段：$mutableFields", mutableFields.isEmpty())
    }

    @Test
    fun timelineItemTakesNoWholeStateAndNoViewModel() {
        val entry = Class.forName("com.maodouchat.ui.screen.chatdetail.ChatDetailTimelineItemsKt")
            .declaredMethods
            .first { it.name == "ChatDetailTimelineItem" }
        val parameterTypes = entry.parameterTypes.map { it.name }

        assertTrue(
            "行不能收整块 ChatDetailUiState（unstable，输入每个字符都会让所有气泡重组）：$parameterTypes",
            parameterTypes.none { it == ChatDetailUiState::class.java.name },
        )
        assertTrue(
            "行不能收 ChatDetailViewModel（unstable，会让行无法跳过重组）：$parameterTypes",
            parameterTypes.none { it.endsWith("ChatDetailViewModel") },
        )
        assertTrue(
            "行必须收窄输入快照：$parameterTypes",
            parameterTypes.any { it == ChatDetailTimelineRowInputs::class.java.name },
        )
    }
}
