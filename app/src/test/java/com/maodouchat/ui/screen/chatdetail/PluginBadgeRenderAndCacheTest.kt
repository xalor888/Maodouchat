package com.maodouchat.ui.screen.chatdetail

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.core.model.ChatDetailUiState
import com.maodouchat.core.model.Message
import com.maodouchat.core.model.MessagePluginBadge
import com.maodouchat.core.model.MessageStatus
import com.maodouchat.core.model.MessageType
import com.maodouchat.domain.messaging.ChatMessageRowState
import com.maodouchat.plugin.DecorationBadge
import com.maodouchat.plugin.DecorationMatch
import com.maodouchat.plugin.MessageDecorationRule
import com.maodouchat.plugin.PluginKind
import com.maodouchat.plugin.PluginManifest
import com.maodouchat.plugin.PluginRegistryStore
import com.maodouchat.plugin.PluginUiSpec
import com.maodouchat.ui.component.BubbleGroupPosition
import com.maodouchat.ui.theme.LightChatPalette
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MotionSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 声明式插件徽标生产链路回归：
 * - `pluginBadgePlainText` 对密文信封 / 解密占位符 / 非文本类型的降级语义；
 * - `MessagePluginBadgeCache` 匹配（type / textContains / 不命中 / 多插件确定顺序）、按 messageId 缓存与插件变更失效；
 * - `ChatDetailTimelineRowInputs.from(...)` 透传 `pluginBadges`；
 * - `ChatMessageRow` 渲染徽标文本与无障碍 `contentDescription`，空列表零渲染。
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class PluginBadgeRenderAndCacheTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private lateinit var registry: PluginRegistryStore

    @Before
    fun setUp() {
        registry = PluginRegistryStore(prefsName = "test_plugin_badge_prefs", logger = {})
        registry.clear(context)
    }

    private fun message(
        id: String = "m1",
        sender: String = "u2",
        type: MessageType = MessageType.TEXT,
        content: String = "Ready for release v2",
    ) = Message(
        id = id,
        chatId = "c1",
        senderId = sender,
        content = content,
        type = type,
        timestamp = 1L,
        status = MessageStatus.SENT,
    )

    private fun rowState(
        message: Message,
        isOwn: Boolean,
        pluginBadges: List<MessagePluginBadge>,
    ) = ChatMessageRowState(
        message = message,
        isOwn = isOwn,
        showAvatar = true,
        showSenderName = true,
        isGroupEdge = true,
        senderName = "Alice",
        replyToPreview = null,
        isSearchHit = false,
        animateEntry = false,
        isAnimatingRemoval = false,
        isSelected = false,
        selectionMode = false,
        currentUserId = "u1",
        isVoiceTranscribing = false,
        isTranslating = false,
        fileTransferProgress = null,
        fileTransferState = null,
        fileTransferError = null,
        mediaDownloadFailed = false,
        safetyWarning = null,
        isGroupChat = true,
        pluginBadges = pluginBadges,
    )

    private fun renderRow(message: Message, isOwn: Boolean, pluginBadges: List<MessagePluginBadge>) {
        compose.setContent {
            CompositionLocalProvider(LocalChatPalette provides LightChatPalette) {
                ChatMessageRow(
                    state = rowState(message, isOwn, pluginBadges),
                    groupPosition = BubbleGroupPosition.Solo,
                    onImageClick = {},
                    onVideoClick = {},
                    onReply = {},
                    onReplyPreviewClick = {},
                    onBoundsMeasured = { _, _ -> },
                    onFileClick = {},
                    onPauseFileTransfer = {},
                    onResumeFileTransfer = {},
                    onCancelFileTransfer = {},
                    onRequestMediaAttachment = {},
                    onDismissSafety = null,
                    onQuickReaction = {},
                    onToggleSelection = {},
                    onLongPress = {},
                )
            }
        }
    }

    @Test
    fun `cache matches type and textContains in deterministic plugin id order`() {
        val pluginZ = PluginManifest(
            id = "ui.z-last",
            name = "Z",
            version = "1.0",
            kind = PluginKind.DECLARATIVE_UI,
            ui = PluginUiSpec(
                messageDecorations = listOf(
                    MessageDecorationRule(
                        id = "text-rule",
                        match = DecorationMatch(textContains = "release"),
                        badge = DecorationBadge(text = "Release", color = 0xFF34C759.toInt()),
                    ),
                ),
            ),
        )
        val pluginA = PluginManifest(
            id = "ui.a-first",
            name = "A",
            version = "1.0",
            kind = PluginKind.DECLARATIVE_UI,
            ui = PluginUiSpec(
                messageDecorations = listOf(
                    MessageDecorationRule(
                        id = "type-and-text",
                        match = DecorationMatch(type = "TEXT", textContains = "RELEASE"),
                        badge = DecorationBadge(text = "Priority"),
                    ),
                    MessageDecorationRule(
                        id = "image-type",
                        match = DecorationMatch(type = "IMAGE"),
                        badge = DecorationBadge(text = "Media"),
                    ),
                ),
            ),
        )
        // 反序安装，验证输出仍按 pluginId 字典序 + 清单规则顺序排列。
        registry.install(context, pluginZ)
        registry.install(context, pluginA)

        val cache = MessagePluginBadgeCache()
        val textMsg = message(id = "m-text", type = MessageType.TEXT, content = "Ready for release v2<meta>{}</meta>")
        val imageMsg = message(id = "m-img", type = MessageType.IMAGE, content = "maodou-attachment://abc")
        val unmatchedMsg = message(id = "m-video", type = MessageType.VIDEO, content = "maodou-attachment://def")

        val result = cache.compute(
            messages = listOf(textMsg, imageMsg, unmatchedMsg),
            plugins = registry.installedPlugins(),
            matchDecorations = registry::messageDecorationsFor,
        )

        assertEquals(
            listOf(
                MessagePluginBadge(id = "ui.a-first:type-and-text", text = "Priority", color = null),
                MessagePluginBadge(id = "ui.z-last:text-rule", text = "Release", color = 0xFF34C759.toInt()),
            ),
            result["m-text"],
        )
        assertEquals(
            listOf(MessagePluginBadge(id = "ui.a-first:image-type", text = "Media", color = null)),
            result["m-img"],
        )
        assertNull(result["m-video"])
    }

    @Test
    fun `missing plaintext degrades to type-only matching and suppresses textContains`() {
        val plugin = PluginManifest(
            id = "ui.degrade",
            name = "Degrade",
            version = "1.0",
            kind = PluginKind.DECLARATIVE_UI,
            ui = PluginUiSpec(
                messageDecorations = listOf(
                    MessageDecorationRule(
                        id = "only-type",
                        match = DecorationMatch(type = "TEXT"),
                        badge = DecorationBadge(text = "Text"),
                    ),
                    MessageDecorationRule(
                        id = "with-text",
                        match = DecorationMatch(type = "TEXT", textContains = "ciphertext"),
                        badge = DecorationBadge(text = "CipherHit"),
                    ),
                    MessageDecorationRule(
                        id = "empty-text-rule",
                        match = DecorationMatch(type = "TEXT", textContains = ""),
                        badge = DecorationBadge(text = "EmptyTextHit"),
                    ),
                ),
            ),
        )
        registry.install(context, plugin)

        val wireEnvelope = """{"senderDeviceId":1,"payloadType":"TEXT","entries":[{"ciphertext":"abc"}]}"""
        val wireMsg = message(id = "m-wire", type = MessageType.TEXT, content = wireEnvelope)
        val placeholderMsg = message(id = "m-ph", type = MessageType.TEXT, content = "[无法解密的消息]")
        val voiceMsg = message(id = "m-voice", type = MessageType.VOICE, content = "file:///tmp/a.m4a")

        assertNull(pluginBadgePlainText(wireMsg))
        assertNull(pluginBadgePlainText(placeholderMsg))
        assertNull(pluginBadgePlainText(voiceMsg))
        assertEquals("hello", pluginBadgePlainText(message(content = "hello<meta>{\"silent\":true}</meta>")))

        val cache = MessagePluginBadgeCache()
        val result = cache.compute(
            messages = listOf(wireMsg, placeholderMsg, voiceMsg),
            plugins = registry.installedPlugins(),
            matchDecorations = registry::messageDecorationsFor,
        )

        assertEquals(listOf(MessagePluginBadge(id = "ui.degrade:only-type", text = "Text", color = null)), result["m-wire"])
        assertEquals(listOf(MessagePluginBadge(id = "ui.degrade:only-type", text = "Text", color = null)), result["m-ph"])
        assertNull(result["m-voice"])
    }

    @Test
    fun `cache reuses unchanged messages, invalidates on plugin change, and prunes removed ids`() {
        val plugin = PluginManifest(
            id = "ui.cache",
            name = "Cache",
            version = "1.0",
            kind = PluginKind.DECLARATIVE_UI,
            ui = PluginUiSpec(
                messageDecorations = listOf(
                    MessageDecorationRule(
                        id = "pin",
                        match = DecorationMatch(textContains = "pin"),
                        badge = DecorationBadge(text = "Pinned"),
                    ),
                ),
            ),
        )
        registry.install(context, plugin)
        val cache = MessagePluginBadgeCache()
        var matchCalls = 0
        val countingMatcher: (String, String) -> List<com.maodouchat.plugin.Decoration> = { type, text ->
            matchCalls++
            registry.messageDecorationsFor(type, text)
        }

        val m1 = message(id = "m1", content = "please pin this")
        val m2 = message(id = "m2", content = "ordinary message")

        // 首次计算：两条都匹配
        val first = cache.compute(listOf(m1, m2), registry.installedPlugins(), countingMatcher)
        assertEquals(2, matchCalls)
        assertEquals(2, cache.cachedSize)
        assertEquals(1, first.size)

        // 消息与插件未变：全部命中缓存
        cache.compute(listOf(m1, m2), registry.installedPlugins(), countingMatcher)
        assertEquals(2, matchCalls)

        // 仅 m2 内容变化：只重算 m2
        val m2Edited = m2.copy(content = "now pin m2")
        val afterEdit = cache.compute(listOf(m1, m2Edited), registry.installedPlugins(), countingMatcher)
        assertEquals(3, matchCalls)
        assertEquals(2, afterEdit.size)

        // 删除 m1：缓存裁剪到 1 条
        cache.compute(listOf(m2Edited), registry.installedPlugins(), countingMatcher)
        assertEquals(3, matchCalls)
        assertEquals(1, cache.cachedSize)

        // 卸载全部插件：走快路径返回空 map 且不再调用 matcher
        registry.uninstall(context, plugin.id)
        val afterUninstall = cache.compute(listOf(m2Edited), registry.installedPlugins(), countingMatcher)
        assertTrue(afterUninstall.isEmpty())
        assertEquals(3, matchCalls)
    }

    @Test
    fun `timeline row inputs forward pluginBadges without breaking typing stability`() {
        val badge = MessagePluginBadge(id = "ui.demo:tag", text = "Release", color = 0xFF34C759.toInt())
        val baseState = ChatDetailUiState(
            messages = listOf(message()),
            pluginBadges = mapOf("m1" to listOf(badge)),
            inputText = "a",
        )
        val a = ChatDetailTimelineRowInputs.from(
            state = baseState,
            messageSelectionMode = false,
            animatingMessageId = null,
            searchHitMessageId = null,
            navigationHighlightMessageId = null,
            localSafetyEnabled = false,
            dismissedSafetyMessageIds = emptySet(),
            messagesById = baseState.messages.associateBy { it.id },
            allItems = emptyList(),
            motion = MotionSettings(animationsEnabled = false, durationScale = 1f),
        )
        val b = ChatDetailTimelineRowInputs.from(
            state = baseState.copy(inputText = "abc"),
            messageSelectionMode = false,
            animatingMessageId = null,
            searchHitMessageId = null,
            navigationHighlightMessageId = null,
            localSafetyEnabled = false,
            dismissedSafetyMessageIds = emptySet(),
            messagesById = baseState.messages.associateBy { it.id },
            allItems = emptyList(),
            motion = MotionSettings(animationsEnabled = false, durationScale = 1f),
        )
        assertEquals(mapOf("m1" to listOf(badge)), a.pluginBadges)
        assertEquals(a, b)
    }

    @Test
    fun `empty pluginBadges renders no badge node`() {
        renderRow(message(), isOwn = false, pluginBadges = emptyList())
        compose.onAllNodesWithText("Release").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Release").assertCountEquals(0)
    }

    @Test
    fun `incoming message renders plugin badges with accessible descriptions`() {
        val badges = listOf(
            MessagePluginBadge(id = "ui.a:p", text = "Priority", color = null),
            MessagePluginBadge(id = "ui.z:r", text = "Release", color = 0xFF34C759.toInt()),
        )
        renderRow(message(sender = "u2"), isOwn = false, pluginBadges = badges)
        compose.onNodeWithText("Priority").assertExists()
        compose.onNodeWithContentDescription("Priority").assertExists()
        compose.onNodeWithText("Release").assertExists()
        compose.onNodeWithContentDescription("Release").assertExists()
    }

    @Test
    fun `own message renders plugin badges with accessible description`() {
        val badges = listOf(
            MessagePluginBadge(id = "ui.a:pin", text = "Pinned", color = 0xFFFFCC00.toInt()),
        )
        renderRow(message(sender = "u1"), isOwn = true, pluginBadges = badges)
        compose.onNodeWithText("Pinned").assertExists()
        compose.onNodeWithContentDescription("Pinned").assertExists()
    }
}
