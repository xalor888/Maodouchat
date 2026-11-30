package com.maodouchat.domain.messaging

import com.maodouchat.core.model.MessageMeta

/**
 * 消息编辑后的 meta 失效策略。
 *
 * 编辑改的是**正文**，因此所有由正文派生的缓存都必须同时失效：
 *
 * - [MessageMeta.aiAssisted] / [MessageMeta.aiAssistantMode]：AI 改写标记
 *   （正文已被人工改写，不再是 AI 产物）；
 * - [MessageMeta.translations] / [MessageMeta.preferredTranslationLanguage]：**译文缓存**。
 *
 * 译文凭的是**旧正文**。留着它，气泡里显示的就是一条已经不存在的正文的译文：
 * 用户把「I go home today」改成「I stay home today」之后，气泡仍挂着旧正文的
 * 英文译文「I go home」——用户看到的是一条与自己内容无关的译文。
 *
 * 译文与 AI 标记同源（都由正文派生），失效必须同步：
 * 只清 AI 标记而留着译文，等于把一半的正文派生缓存漏在编辑之外。
 *
 * 附件派生字段（`aiImageAnalyses` / `aiFileAnalyses` / `aiFileLastQuestion`）不动：
 * 编辑正文不改变附件本身，分析结果依然成立。
 */
object MessageEditMetaPolicy {

    /** 编辑正文后，把正文派生的缓存一并作废。 */
    fun invalidateContentDerived(meta: MessageMeta): MessageMeta = meta.copy(
        aiAssisted = false,
        aiAssistantMode = null,
        translations = emptyMap(),
        preferredTranslationLanguage = null,
    )
}
