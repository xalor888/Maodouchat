package com.maodouchat.ui.screen.chatdetail

import androidx.lifecycle.viewModelScope
import com.maodouchat.core.model.ChatListPreviewPolicy
import com.maodouchat.core.model.DecryptPlaceholderPolicy
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessagePluginBadge
import com.maodouchat.core.model.MessageType
import com.maodouchat.plugin.Decoration
import com.maodouchat.plugin.PluginKind
import com.maodouchat.plugin.PluginManifest
import com.maodouchat.plugin.PluginRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 提取可供插件 `match.textContains` 使用的消息明文。
 *
 * 降级语义：
 * - 仅对 `TEXT` / `MARKDOWN` 消息解包 `<meta>` 并还原 HTML 实体；
 * - 内容为空、仍为 Signal wire 密文信封或历史解密失败占位文本时，视为明文不可得并返回 `null`；
 * - 其他消息类型（IMAGE / VIDEO / VOICE / FILE / LOCATION / STICKER / GIF / NUDGE / SYSTEM / REVOKED）
 *   当前不提取转写、文件名或 OCR 文本，统一返回 `null`。
 *
 * 返回 `null` 时，调用方仅保留无 `textContains` 约束的规则（按 `match.type` 命中），
 * 带 `textContains` 约束的规则静默不命中。
 */
internal fun pluginBadgePlainText(message: Message): String? {
    if (message.type != MessageType.TEXT && message.type != MessageType.MARKDOWN) {
        return null
    }
    val body = message.parsedContent()
    if (body.isEmpty()) return null
    if (ChatListPreviewPolicy.isSignalWireEnvelope(body)) return null
    if (DecryptPlaceholderPolicy.isPlaceholder(body)) return null
    return body
}

/**
 * 声明式插件徽标的增量缓存（仅在 ViewModel 后台协程单线程内使用，不进入 Compose 组合期）。
 *
 * - 当已安装插件清单未变化时，按 `(message.id, message.type, message.content)` 命中缓存，避免重复匹配；
 * - 当插件清单变化（安装/卸载）时清空缓存并全量重算；
 * - 每次计算后裁剪已离开时间线的 messageId，避免内存累积；
 * - 无任何带 `badge` 的 `DECLARATIVE_UI` 规则时直接返回 `emptyMap()`（零开销快路径）。
 */
internal class MessagePluginBadgeCache {

    private data class CacheEntry(
        val type: MessageType,
        val content: String,
        val badges: List<MessagePluginBadge>,
    )

    private var lastPlugins: List<PluginManifest>? = null
    private var hasDeclarativeBadgeRules: Boolean = false
    private var textMatchRuleKeys: Set<String> = emptySet()
    private val entries = HashMap<String, CacheEntry>()

    fun compute(
        messages: List<Message>,
        plugins: List<PluginManifest>,
        matchDecorations: (messageType: String, text: String) -> List<Decoration>,
    ): Map<String, List<MessagePluginBadge>> {
        if (plugins != lastPlugins) {
            lastPlugins = plugins.toList()
            val ruleKeys = HashSet<String>()
            var anyBadgeRule = false
            for (plugin in plugins) {
                if (plugin.kind != PluginKind.DECLARATIVE_UI) continue
                for (rule in plugin.ui?.messageDecorations.orEmpty()) {
                    if (rule.badge == null) continue
                    anyBadgeRule = true
                    if (rule.match.textContains != null) {
                        ruleKeys.add(badgeId(plugin.id, rule.id))
                    }
                }
            }
            hasDeclarativeBadgeRules = anyBadgeRule
            textMatchRuleKeys = ruleKeys
            entries.clear()
        }

        if (!hasDeclarativeBadgeRules || messages.isEmpty()) {
            if (messages.isEmpty()) entries.clear()
            return emptyMap()
        }

        val activeIds = HashSet<String>(messages.size)
        val result = LinkedHashMap<String, List<MessagePluginBadge>>()

        for (message in messages) {
            activeIds.add(message.id)
            val cached = entries[message.id]
            val badges = if (cached != null && cached.type == message.type && cached.content == message.content) {
                cached.badges
            } else {
                val plainText = pluginBadgePlainText(message)
                val raw = matchDecorations(message.type.name, plainText.orEmpty())
                val resolved = (if (plainText == null) {
                    raw.filter { badgeId(it.pluginId, it.ruleId) !in textMatchRuleKeys }
                } else {
                    raw
                }).map { decoration ->
                    MessagePluginBadge(
                        id = badgeId(decoration.pluginId, decoration.ruleId),
                        text = decoration.badgeText,
                        color = decoration.badgeColor,
                    )
                }
                entries[message.id] = CacheEntry(
                    type = message.type,
                    content = message.content,
                    badges = resolved,
                )
                resolved
            }
            if (badges.isNotEmpty()) {
                result[message.id] = badges
            }
        }

        entries.keys.retainAll(activeIds)
        return result
    }

    internal val cachedSize: Int
        get() = entries.size

    private fun badgeId(pluginId: String, ruleId: String): String = "$pluginId:$ruleId"
}

/**
 * 订阅消息列表与已安装插件清单，在后台线程按 messageId 增量计算装饰徽标并写入 `uiState.pluginBadges`。
 *
 * 组合期仅读快照字段，避免在 `ChatMessageRow` 中加锁调用 [PluginRegistry.messageDecorationsFor]。
 */
internal fun ChatDetailViewModel.observePluginBadges() {
    val cache = MessagePluginBadgeCache()
    viewModelScope.launch {
        combine(
            uiState.map { it.messages }.distinctUntilChanged(),
            PluginRegistry.pluginsFlow,
        ) { messages, plugins ->
            cache.compute(
                messages = messages,
                plugins = plugins,
                matchDecorations = PluginRegistry::messageDecorationsFor,
            )
        }
            .flowOn(Dispatchers.Default)
            .distinctUntilChanged()
            .collect { badges ->
                _uiState.update { state ->
                    if (state.pluginBadges == badges) state else state.copy(pluginBadges = badges)
                }
            }
    }
}
