package com.maodouchat.plugin

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.maodouchat.util.CustomThemeStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class PluginRegistryTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    private val warnings = mutableListOf<String>()
    private lateinit var registry: PluginRegistryStore

    @Before
    fun setUp() {
        warnings.clear()
        CustomThemeStore.clearAll(context, "light")
        CustomThemeStore.clearAll(context, "dark")
        registry = PluginRegistryStore(prefsName = "test_plugins_prefs", logger = { warnings.add(it) })
        registry.clear(context)
    }

    @After
    fun tearDown() {
        registry.clear(context)
        CustomThemeStore.clearAll(context, "light")
        CustomThemeStore.clearAll(context, "dark")
    }

    @Test
    fun `install theme plugin applies colors and uninstall restores snapshot`() {
        // Pre-existing custom override including Int.MIN_VALUE color.
        CustomThemeStore.setColor(context, "light", "accent", Color(0x80000000))
        CustomThemeStore.setColor(context, "dark", "chat_inBubble", Color(0xFF223344))

        val manifest = PluginManifest(
            id = "theme.solar",
            name = "Solar",
            version = "1.0.0",
            kind = PluginKind.THEME,
            theme = PluginTheme(
                light = mapOf(
                    "accent" to 0xFFFF9500.toInt(),
                    "window_background" to 0xFFFFF8E1.toInt(),
                ),
                dark = mapOf(
                    "chat_inBubble" to 0xFF332211.toInt(),
                ),
            ),
        )

        val installRes = registry.install(context, manifest)
        assertTrue(installRes is PluginInstallResult.Installed)
        assertEquals(3, (installRes as PluginInstallResult.Installed).appliedSlotCount)
        assertEquals(Color(0xFFFF9500), CustomThemeStore.getColor(context, "light", "accent"))
        assertEquals(Color(0xFFFFF8E1), CustomThemeStore.getColor(context, "light", "window_background"))
        assertEquals(Color(0xFF332211), CustomThemeStore.getColor(context, "dark", "chat_inBubble"))

        // Duplicate id rejected.
        val dupRes = registry.install(context, manifest)
        assertEquals(PluginInstallResult.DuplicateId("theme.solar"), dupRes)

        // Uninstall restores previous values and clears previously unset slots.
        assertTrue(registry.uninstall(context, "theme.solar"))
        assertEquals(Color(0x80000000), CustomThemeStore.getColor(context, "light", "accent"))
        assertNull(CustomThemeStore.getColor(context, "light", "window_background"))
        assertEquals(Color(0xFF223344), CustomThemeStore.getColor(context, "dark", "chat_inBubble"))
        assertFalse(registry.uninstall(context, "theme.solar"))
    }

    @Test
    fun `lifo uninstall of two theme plugins restores step by step`() {
        CustomThemeStore.setColor(context, "light", "accent", Color(0xFF111111))

        val a = PluginManifest(
            id = "theme.a",
            name = "A",
            version = "1.0",
            kind = PluginKind.THEME,
            theme = PluginTheme(light = mapOf("accent" to 0xFF222222.toInt())),
        )
        val b = PluginManifest(
            id = "theme.b",
            name = "B",
            version = "1.0",
            kind = PluginKind.THEME,
            theme = PluginTheme(light = mapOf("accent" to 0xFF333333.toInt())),
        )

        registry.install(context, a)
        registry.install(context, b)
        assertEquals(Color(0xFF333333), CustomThemeStore.getColor(context, "light", "accent"))

        registry.uninstall(context, "theme.b")
        assertEquals(Color(0xFF222222), CustomThemeStore.getColor(context, "light", "accent"))

        registry.uninstall(context, "theme.a")
        assertEquals(Color(0xFF111111), CustomThemeStore.getColor(context, "light", "accent"))
    }

    @Test
    fun `messageDecorationsFor matches type and text in deterministic plugin id order`() {
        val pluginZ = PluginManifest(
            id = "ui.z-last",
            name = "Z Plugin",
            version = "1.0",
            kind = PluginKind.DECLARATIVE_UI,
            ui = PluginUiSpec(
                messageDecorations = listOf(
                    MessageDecorationRule(
                        id = "z-text",
                        match = DecorationMatch(textContains = "release"),
                        badge = DecorationBadge(text = "Release", color = 0xFF34C759.toInt()),
                    ),
                    MessageDecorationRule(
                        id = "z-no-badge",
                        match = DecorationMatch(type = "TEXT"),
                        badge = null,
                    ),
                ),
            ),
        )
        val pluginA = PluginManifest(
            id = "ui.a-first",
            name = "A Plugin",
            version = "1.0",
            kind = PluginKind.DECLARATIVE_UI,
            ui = PluginUiSpec(
                messageDecorations = listOf(
                    MessageDecorationRule(
                        id = "a-both",
                        match = DecorationMatch(type = "text", textContains = "RELEASE"),
                        badge = DecorationBadge(text = "Priority"),
                    ),
                    MessageDecorationRule(
                        id = "a-image",
                        match = DecorationMatch(type = "IMAGE"),
                        badge = DecorationBadge(text = "Media"),
                    ),
                ),
            ),
        )

        // Install Z before A to verify order comes from sorted plugin id, not install order.
        registry.install(context, pluginZ)
        registry.install(context, pluginA)

        val matched = registry.messageDecorationsFor("TEXT", "Ready for release v2")
        assertEquals(
            listOf(
                Decoration(pluginId = "ui.a-first", ruleId = "a-both", badgeText = "Priority", badgeColor = null),
                Decoration(pluginId = "ui.z-last", ruleId = "z-text", badgeText = "Release", badgeColor = 0xFF34C759.toInt()),
            ),
            matched,
        )

        val imageMatched = registry.messageDecorationsFor("image", "check this")
        assertEquals(
            listOf(Decoration(pluginId = "ui.a-first", ruleId = "a-image", badgeText = "Media", badgeColor = null)),
            imageMatched,
        )

        assertTrue(registry.messageDecorationsFor("VIDEO", "nothing special").isEmpty())
    }

    @Test
    fun `persists installed plugins and snapshots across reload`() {
        CustomThemeStore.setColor(context, "light", "accent", Color(0xFFABCDEF))

        val themePlugin = PluginManifest(
            id = "theme.persist",
            name = "Persist Theme",
            version = "1.0",
            author = "Tester",
            kind = PluginKind.THEME,
            theme = PluginTheme(light = mapOf("accent" to 0xFF0055FF.toInt())),
        )
        val uiPlugin = PluginManifest(
            id = "ui.persist",
            name = "Persist UI",
            version = "1.0",
            kind = PluginKind.DECLARATIVE_UI,
            ui = PluginUiSpec(
                messageDecorations = listOf(
                    MessageDecorationRule(
                        id = "tag",
                        match = DecorationMatch(textContains = "pin"),
                        badge = DecorationBadge(text = "Pinned", color = 0xFFFFCC00.toInt()),
                    ),
                ),
            ),
        )

        registry.install(context, themePlugin)
        registry.install(context, uiPlugin)

        // Verify stored under exact SharedPreferences key `plugins.installed`.
        val sp = context.getSharedPreferences("test_plugins_prefs", Context.MODE_PRIVATE)
        val raw = sp.getString(PluginRegistry.KEY_INSTALLED, null)
        assertTrue(!raw.isNullOrBlank() && raw.contains("theme.persist") && raw.contains("ui.persist"))

        // Reload in a brand-new registry instance.
        val reloaded = PluginRegistryStore(prefsName = "test_plugins_prefs", logger = { warnings.add(it) })
        assertEquals(2, reloaded.load(context))
        assertEquals(listOf("theme.persist", "ui.persist"), reloaded.installedPlugins().map { it.id })
        assertEquals(1, reloaded.messageDecorationsFor("TEXT", "please pin").size)

        // Uninstalling after reload still restores the original snapshot.
        assertTrue(reloaded.uninstall(context, "theme.persist"))
        assertEquals(Color(0xFFABCDEF), CustomThemeStore.getColor(context, "light", "accent"))
    }

    @Test
    fun `load skips corrupt entries and malformed payload without crashing`() {
        val sp = context.getSharedPreferences("test_plugins_prefs", Context.MODE_PRIVATE)
        val validJson = PluginManifestCodec.encode(
            PluginManifest(
                id = "good.plugin",
                name = "Good",
                version = "1.0",
                kind = PluginKind.DECLARATIVE_UI,
            ),
        )
        val forbiddenJson = """{"format":"maodou-plugin/1","id":"bad.script","name":"Bad","version":"1","kind":"THEME","script":"x"}"""
        sp.edit().putString(
            PluginRegistry.KEY_INSTALLED,
            """[ $forbiddenJson, "not-valid-json", $validJson, $validJson ]""",
        ).commit()

        val loaded = registry.load(context)
        assertEquals(1, loaded)
        assertEquals(listOf("good.plugin"), registry.installedPlugins().map { it.id })
        assertTrue("Expected warnings for skipped entries", warnings.size >= 3)

        // Malformed outer JSON should also not crash.
        warnings.clear()
        sp.edit().putString(PluginRegistry.KEY_INSTALLED, "{broken").commit()
        assertEquals(0, registry.load(context))
        assertTrue(registry.installedPlugins().isEmpty())
        assertTrue(warnings.isNotEmpty())
    }
}
