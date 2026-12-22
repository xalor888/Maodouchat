package com.maodouchat.plugin

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.maodouchat.domain.messaging.ThemeFileColorPolicy
import com.maodouchat.util.CustomThemeStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/**
 * 匹配命中的消息装饰徽标（纯数据，由 [PluginRegistry.messageDecorationsFor] 产出）。
 */
data class Decoration(
    val pluginId: String,
    val ruleId: String,
    val badgeText: String,
    val badgeColor: Int? = null,
)

sealed interface PluginInstallResult {
    data class Installed(
        val manifest: PluginManifest,
        val appliedSlotCount: Int,
        val signatureVerdict: SignatureVerdict = SignatureVerdict.Unsigned,
    ) : PluginInstallResult

    data class DuplicateId(val id: String) : PluginInstallResult

    data class SignatureRejected(
        val id: String,
        val reason: String,
    ) : PluginInstallResult
}

/**
 * 声明式插件安装与卸载前的主题槽位快照。
 * `null` 表示安装前该槽位未被自定义覆盖，卸载时清除；非空表示恢复安装前的 ARGB 值。
 */
internal data class ThemeSlotSnapshot(
    val light: Map<String, Int?> = emptyMap(),
    val dark: Map<String, Int?> = emptyMap(),
) {
    val isEmpty: Boolean
        get() = light.isEmpty() && dark.isEmpty()
}

/**
 * 纯数据声明式插件注册表。
 *
 * - 安装 `THEME` 插件时，用插件主题覆盖对应浅/深变体槽位，并保存安装前快照；
 * - 卸载 `THEME` 插件时，恢复安装前快照（原未自定义的槽位会清除覆盖）；
 * - 安装 `DECLARATIVE_UI` 插件时，登记其声明式消息装饰规则；
 * - 持久化在 SharedPreferences（键名 `plugins.installed`），启动载入时逐条严格解码，
 *   损坏条目记录日志并跳过，不崩溃。
 */
class PluginRegistryStore(
    private val prefsName: String = PREFS_NAME,
    private val logger: (String) -> Unit = { msg -> runCatching { Log.w(TAG, msg) } },
    private val trustStore: PluginSignatureTrustStore = PluginSignatureTrustStore(
        prefsName = trustPrefsNameFor(prefsName),
    ),
) {
    private val lock = Any()
    private val pluginsById = LinkedHashMap<String, PluginManifest>()
    private val snapshotsById = LinkedHashMap<String, ThemeSlotSnapshot>()
    private val _pluginsFlow = MutableStateFlow<List<PluginManifest>>(emptyList())
    val pluginsFlow: StateFlow<List<PluginManifest>> = _pluginsFlow

    private fun prefs(ctx: Context) =
        (ctx.applicationContext ?: ctx).getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    fun installedPlugins(): List<PluginManifest> = synchronized(lock) {
        pluginsById.values.sortedBy { it.id }
    }

    fun install(ctx: Context, manifest: PluginManifest): PluginInstallResult = synchronized(lock) {
        val pinnedKey = trustStore.pinnedKey(ctx, manifest.id)
        val effectiveVerdict = when (val verdict = PluginSignatureVerifier.verifyWithPin(manifest, pinnedKey)) {
            SignatureVerdict.Unsigned -> {
                if (pinnedKey != null) {
                    return PluginInstallResult.SignatureRejected(
                        id = manifest.id,
                        reason = PluginSignatureVerifier.ERROR_SIGNATURE_REQUIRED,
                    )
                }
                SignatureVerdict.Unsigned
            }
            is SignatureVerdict.Invalid -> {
                return PluginInstallResult.SignatureRejected(
                    id = manifest.id,
                    reason = verdict.reason,
                )
            }
            is SignatureVerdict.UnknownKey -> {
                return PluginInstallResult.SignatureRejected(
                    id = manifest.id,
                    reason = PluginSignatureVerifier.ERROR_KEY_MISMATCH,
                )
            }
            SignatureVerdict.Verified -> SignatureVerdict.Verified
        }

        if (pluginsById.containsKey(manifest.id)) {
            return PluginInstallResult.DuplicateId(manifest.id)
        }

        if (effectiveVerdict == SignatureVerdict.Verified) {
            val incomingKey = manifest.signature?.publicKey
                ?: return PluginInstallResult.SignatureRejected(
                    id = manifest.id,
                    reason = PluginSignatureVerifier.ERROR_INVALID_KEY,
                )
            if (!trustStore.pin(ctx, manifest.id, incomingKey)) {
                return PluginInstallResult.SignatureRejected(
                    id = manifest.id,
                    reason = PluginSignatureVerifier.ERROR_KEY_MISMATCH,
                )
            }
        }

        var appliedCount = 0
        if (manifest.kind == PluginKind.THEME) {
            val theme = manifest.theme
            if (theme != null && !theme.isEmpty) {
                val prevLight = CustomThemeStore.getAllColors(ctx, "light")
                val prevDark = CustomThemeStore.getAllColors(ctx, "dark")
                val lightSnap = LinkedHashMap<String, Int?>()
                val darkSnap = LinkedHashMap<String, Int?>()

                theme.light.keys.forEach { slot -> lightSnap[slot] = prevLight[slot] }
                theme.dark.keys.forEach { slot -> darkSnap[slot] = prevDark[slot] }

                if (theme.light.isNotEmpty()) {
                    CustomThemeStore.setColors(ctx, "light", theme.light)
                    appliedCount += theme.light.size
                }
                if (theme.dark.isNotEmpty()) {
                    CustomThemeStore.setColors(ctx, "dark", theme.dark)
                    appliedCount += theme.dark.size
                }

                val snapshot = ThemeSlotSnapshot(light = lightSnap, dark = darkSnap)
                if (!snapshot.isEmpty) {
                    snapshotsById[manifest.id] = snapshot
                }
            }
        }

        pluginsById[manifest.id] = manifest
        persistLocked(ctx)
        _pluginsFlow.value = pluginsById.values.sortedBy { it.id }
        PluginInstallResult.Installed(
            manifest = manifest,
            appliedSlotCount = appliedCount,
            signatureVerdict = effectiveVerdict,
        )
    }

    fun pinnedKey(ctx: Context, id: String): String? = trustStore.pinnedKey(ctx, id)

    /**
     * 显式重固定指定插件 ID 的签名公钥（API 预留；当前无 UI 入口）。
     */
    fun repin(ctx: Context, id: String, publicKeyBase64: String) =
        trustStore.repin(ctx, id, publicKeyBase64)

    fun uninstall(ctx: Context, id: String): Boolean = synchronized(lock) {
        val removed = pluginsById.remove(id) ?: return false
        val snapshot = snapshotsById.remove(id)
        if (removed.kind == PluginKind.THEME && snapshot != null) {
            restoreVariant(ctx, "light", snapshot.light)
            restoreVariant(ctx, "dark", snapshot.dark)
        }
        persistLocked(ctx)
        _pluginsFlow.value = pluginsById.values.sortedBy { it.id }
        true
    }

    /**
     * 按已安装插件的 `DECLARATIVE_UI` 规则匹配消息装饰徽标。
     * 返回顺序确定：先按 `pluginId` 字典序升序，再按插件清单内规则声明顺序。
     */
    fun messageDecorationsFor(messageType: String, text: String): List<Decoration> = synchronized(lock) {
        val out = ArrayList<Decoration>()
        val sorted = pluginsById.values
            .filter { it.kind == PluginKind.DECLARATIVE_UI }
            .sortedBy { it.id }
        for (plugin in sorted) {
            val rules = plugin.ui?.messageDecorations.orEmpty()
            for (rule in rules) {
                val badge = rule.badge ?: continue
                val typeOk = rule.match.type == null || rule.match.type.equals(messageType, ignoreCase = true)
                val textOk = rule.match.textContains == null || text.contains(rule.match.textContains, ignoreCase = true)
                if (typeOk && textOk) {
                    out.add(
                        Decoration(
                            pluginId = plugin.id,
                            ruleId = rule.id,
                            badgeText = badge.text,
                            badgeColor = badge.color,
                        ),
                    )
                }
            }
        }
        out
    }

    /**
     * 从 SharedPreferences 载入已安装插件与主题快照。
     * 外层 JSON 或单条 manifest 损坏时记录日志并忽略，不得崩溃。
     * 不会在启动时重新覆盖 `CustomThemeStore`（安装时已写入，避免覆盖用户后续手动调整）。
     */
    fun load(ctx: Context): Int = synchronized(lock) {
        pluginsById.clear()
        snapshotsById.clear()

        val sp = prefs(ctx)
        val rawInstalled = sp.getString(KEY_INSTALLED, null)
        if (!rawInstalled.isNullOrBlank()) {
            val parsedArray = runCatching {
                json.parseToJsonElement(rawInstalled) as? JsonArray
            }.getOrElse { err ->
                logger("Failed to parse $KEY_INSTALLED: ${err.javaClass.simpleName}")
                null
            }
            if (parsedArray == null) {
                logger("Ignoring malformed $KEY_INSTALLED payload")
            } else {
                for ((index, element) in parsedArray.withIndex()) {
                    val itemText = when (element) {
                        is JsonObject -> element.toString()
                        is JsonPrimitive -> if (element.isString) element.content else null
                        else -> null
                    }
                    if (itemText == null) {
                        logger("Skipping non-object plugin entry at index $index")
                        continue
                    }
                    when (val decoded = PluginManifestCodec.decode(itemText)) {
                        is PluginDecodeResult.Ok -> {
                            val manifest = decoded.manifest
                            if (pluginsById.containsKey(manifest.id)) {
                                logger("Skipping duplicate persisted plugin id=${manifest.id}")
                            } else {
                                pluginsById[manifest.id] = manifest
                            }
                        }
                        is PluginDecodeResult.Failure -> {
                            logger("Skipping invalid persisted plugin at index $index reason=${decoded.reason}")
                        }
                    }
                }
            }
        }

        val rawSnapshots = sp.getString(KEY_THEME_SNAPSHOTS, null)
        if (!rawSnapshots.isNullOrBlank()) {
            val snapObj = runCatching {
                json.parseToJsonElement(rawSnapshots) as? JsonObject
            }.getOrElse { err ->
                logger("Failed to parse $KEY_THEME_SNAPSHOTS: ${err.javaClass.simpleName}")
                null
            }
            if (snapObj != null) {
                for ((pluginId, value) in snapObj) {
                    if (!pluginsById.containsKey(pluginId)) continue
                    val variantContainer = value as? JsonObject ?: continue
                    val light = decodeSnapshotVariant(variantContainer["light"] as? JsonObject)
                    val dark = decodeSnapshotVariant(variantContainer["dark"] as? JsonObject)
                    val snap = ThemeSlotSnapshot(light = light, dark = dark)
                    if (!snap.isEmpty) {
                        snapshotsById[pluginId] = snap
                    }
                }
            }
        }

        val sorted = pluginsById.values.sortedBy { it.id }
        _pluginsFlow.value = sorted
        sorted.size
    }

    /**
     * 清空内存与持久化记录（主要供测试使用）。
     */
    fun clear(ctx: Context? = null) = synchronized(lock) {
        pluginsById.clear()
        snapshotsById.clear()
        _pluginsFlow.value = emptyList()
        if (ctx != null) {
            prefs(ctx).edit {
                remove(KEY_INSTALLED)
                remove(KEY_THEME_SNAPSHOTS)
            }
            trustStore.clear(ctx)
        }
    }

    private fun restoreVariant(ctx: Context, variant: String, snapshot: Map<String, Int?>) {
        if (snapshot.isEmpty()) return
        val toRestore = LinkedHashMap<String, Int>()
        for ((slot, prevArgb) in snapshot) {
            if (prevArgb == null) {
                CustomThemeStore.clearColor(ctx, variant, slot)
            } else {
                toRestore[slot] = prevArgb
            }
        }
        if (toRestore.isNotEmpty()) {
            CustomThemeStore.setColors(ctx, variant, toRestore)
        }
    }

    private fun persistLocked(ctx: Context) {
        val sorted = pluginsById.values.sortedBy { it.id }
        val installedArray = buildJsonArray {
            sorted.forEach { manifest ->
                val obj = json.parseToJsonElement(PluginManifestCodec.encode(manifest))
                add(obj)
            }
        }
        val snapshotsObj = buildJsonObject {
            snapshotsById.entries.sortedBy { it.key }.forEach { (pluginId, snap) ->
                put(
                    pluginId,
                    buildJsonObject {
                        put("light", encodeSnapshotVariant(snap.light))
                        put("dark", encodeSnapshotVariant(snap.dark))
                    },
                )
            }
        }
        prefs(ctx).edit {
            putString(KEY_INSTALLED, installedArray.toString())
            if (snapshotsById.isEmpty()) {
                remove(KEY_THEME_SNAPSHOTS)
            } else {
                putString(KEY_THEME_SNAPSHOTS, snapshotsObj.toString())
            }
        }
    }

    private fun encodeSnapshotVariant(map: Map<String, Int?>): JsonObject = buildJsonObject {
        ThemeFileColorPolicy.SLOTS.forEach { slot ->
            if (!map.containsKey(slot)) return@forEach
            val argb = map[slot]
            if (argb == null) {
                put(slot, JsonNull)
            } else {
                put(slot, argb)
            }
        }
    }

    private fun decodeSnapshotVariant(obj: JsonObject?): Map<String, Int?> {
        if (obj == null) return emptyMap()
        val known = ThemeFileColorPolicy.SLOTS.toSet()
        val out = LinkedHashMap<String, Int?>()
        for ((slot, elem) in obj) {
            if (slot !in known) continue
            when (elem) {
                is JsonNull -> out[slot] = null
                is JsonPrimitive -> {
                    val intVal = elem.intOrNull
                    if (intVal != null) out[slot] = intVal
                }
                else -> Unit
            }
        }
        return out
    }

    companion object {
        const val PREFS_NAME = "maodou_plugins_prefs"
        const val KEY_INSTALLED = "plugins.installed"
        internal const val KEY_THEME_SNAPSHOTS = "plugins.theme_snapshots"
        private const val TAG = "PluginRegistry"
        private val json = Json

        internal fun trustPrefsNameFor(registryPrefsName: String): String =
            if (registryPrefsName == PREFS_NAME) {
                PluginSignatureTrustStore.PREFS_NAME
            } else {
                "${registryPrefsName}_trust"
            }
    }
}

/**
 * 进程级默认 [PluginRegistryStore] 单例入口。
 */
object PluginRegistry {
    const val KEY_INSTALLED = PluginRegistryStore.KEY_INSTALLED
    const val PREFS_NAME = PluginRegistryStore.PREFS_NAME

    private val store = PluginRegistryStore()

    val pluginsFlow: StateFlow<List<PluginManifest>>
        get() = store.pluginsFlow

    fun installedPlugins(): List<PluginManifest> = store.installedPlugins()

    fun install(ctx: Context, manifest: PluginManifest): PluginInstallResult = store.install(ctx, manifest)

    fun pinnedKey(ctx: Context, id: String): String? = store.pinnedKey(ctx, id)

    fun repin(ctx: Context, id: String, publicKeyBase64: String) =
        store.repin(ctx, id, publicKeyBase64)

    fun uninstall(ctx: Context, id: String): Boolean = store.uninstall(ctx, id)

    fun messageDecorationsFor(messageType: String, text: String): List<Decoration> =
        store.messageDecorationsFor(messageType, text)

    fun load(ctx: Context): Int = store.load(ctx)

    fun clear(ctx: Context? = null) = store.clear(ctx)
}
