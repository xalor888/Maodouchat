package com.maodouchat.ui.screen.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.ThemeFamily
import com.maodouchat.domain.messaging.MaodouThemePackageCodec
import com.maodouchat.domain.messaging.ThemeFileColorPolicy
import com.maodouchat.domain.messaging.ThemePackageDecodeResult
import com.maodouchat.domain.messaging.ThemePackageError
import com.maodouchat.domain.messaging.ThemeSlotKind
import com.maodouchat.domain.messaging.themeSlotKind
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.GlassScaffold
import com.maodouchat.ui.theme.GlassTopBar
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.CustomThemeStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 主题编辑器（TG 式高自定义），逐槽位调色 + 单槽重置 + .attheme 导入/导出。
 * 快速配色预设簇已按簇搬到同包 `ThemeEditorPresets.kt`；
 * 取色器对话框簇已按簇搬到同包 `ThemeColorPickerDialog.kt`。
 */
@Composable
fun ThemeEditorScreen(onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val revision by CustomThemeStore.revision.collectAsStateWithLifecycle()
    val familyRaw by com.maodouchat.util.ThemePreferences.family.collectAsStateWithLifecycle()
    val family = remember(familyRaw) { ThemeFamily.normalize(familyRaw) }
    var variant by remember { mutableStateOf("light") }
    var editingSlot by remember { mutableStateOf<String?>(null) }
    var draftColorsByVariant by remember { mutableStateOf<Map<String, Map<String, Color>>>(emptyMap()) }
    var showResetConfirm by remember { mutableStateOf(false) }
    val savedColors = remember(revision, variant) { CustomThemeStore.getAllColors(context, variant) }
    val activeDraft = draftColorsByVariant[variant].orEmpty()
    val previewColors = remember(savedColors, activeDraft, variant, family) {
        resolveThemePreviewColors(
            savedColors = savedColors,
            draft = activeDraft,
            variant = variant,
            family = family,
        )
    }
    // launcher 回调只记录结果，字符串在组合期用 stringResource 解析：
    // 回调里用捕获的 LocalContext 查资源会被 compose lint（LocalContextGetResourceValueCall）判为 error 导致 CI 挂
    var importOutcome by remember { mutableStateOf<Int?>(null) } // null=无事件，0=导入空，n=导入 n 槽位
    var exportOutcome by remember { mutableStateOf<ThemeExportOutcome?>(null) }
    var packageFeedback by remember { mutableStateOf<ThemePackageFeedback?>(null) }
    var savedSlotCount by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val defaultPackageName = stringResource(R.string.theme_package_default_name)
    val shareChooserTitle = stringResource(R.string.theme_package_share_title)

    // .attheme 导入（SAF）
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
            }.getOrNull().orEmpty()
            val parsed = parseThemeFile(text)
            parsed.forEach { (slot, color) -> CustomThemeStore.setColor(context, variant, slot, color) }
            importOutcome = parsed.size
        }
    }
    // .attheme 导出（SAF）
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        if (uri != null) {
            exportOutcome = writeAtThemeExport(
                text = CustomThemeStore.exportAtTheme(context, variant),
                openOutputStream = { context.contentResolver.openOutputStream(uri) },
            )
        }
    }
    // 主题包导入（SAF：兼容 maodou-theme/1 JSON 与 .attheme）
    val packageImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val currentVariant = variant
            scope.launch {
                val readResult = withContext(Dispatchers.IO) {
                    readTextBounded { context.contentResolver.openInputStream(uri) }
                }
                when (readResult) {
                    ReadBoundedResult.TooLarge ->
                        packageFeedback = ThemePackageFeedback.DecodeFailed(ThemePackageError.TooLarge)
                    ReadBoundedResult.Failure ->
                        packageFeedback = ThemePackageFeedback.ReadFailed
                    is ReadBoundedResult.Ok -> {
                        when (val decoded = MaodouThemePackageCodec.decodeAuto(readResult.text, targetVariant = currentVariant)) {
                            is ThemePackageDecodeResult.Failure ->
                                packageFeedback = ThemePackageFeedback.DecodeFailed(decoded.error)
                            is ThemePackageDecodeResult.Success -> {
                                val pkg = decoded.themePackage
                                if (!pkg.hasAnySetting) {
                                    packageFeedback = ThemePackageFeedback.ImportedEmpty
                                } else {
                                    val count = applyThemePackage(context, pkg)
                                    packageFeedback = ThemePackageFeedback.Imported(count)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    // 主题包导出（SAF：maodou-theme/1 JSON，含浅/深槽位 + 强调色 + 气泡圆角）
    val packageExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) {
            val packName = defaultPackageName
            scope.launch {
                val outcome = withContext(Dispatchers.IO) {
                    val encoded = MaodouThemePackageCodec.encode(buildCurrentThemePackage(context, packName))
                    writeAtThemeExport(
                        text = encoded,
                        openOutputStream = { context.contentResolver.openOutputStream(uri) },
                    )
                }
                packageFeedback = if (outcome == ThemeExportOutcome.SUCCESS) {
                    ThemePackageFeedback.Exported
                } else {
                    ThemePackageFeedback.ExportFailed
                }
            }
        }
    }

    val outcome = importOutcome
    val pkgFeedback = packageFeedback
    val toastMsg: String? = when {
        pkgFeedback is ThemePackageFeedback.Imported && pkgFeedback.colorCount > 0 ->
            pluralStringResource(R.plurals.theme_import_ok, pkgFeedback.colorCount, pkgFeedback.colorCount)
        pkgFeedback is ThemePackageFeedback.Imported ->
            stringResource(R.string.theme_package_import_ok)
        pkgFeedback == ThemePackageFeedback.ImportedEmpty ->
            stringResource(R.string.theme_import_no_keys)
        pkgFeedback == ThemePackageFeedback.Exported ->
            stringResource(R.string.theme_package_export_ok)
        pkgFeedback == ThemePackageFeedback.ExportFailed ->
            stringResource(R.string.theme_package_export_failed)
        pkgFeedback == ThemePackageFeedback.ReadFailed ->
            stringResource(R.string.theme_package_import_failed_read)
        pkgFeedback == ThemePackageFeedback.ShareFailed ->
            stringResource(R.string.theme_package_share_failed)
        pkgFeedback is ThemePackageFeedback.DecodeFailed -> when (pkgFeedback.error) {
            ThemePackageError.TooLarge -> stringResource(R.string.theme_package_import_failed_too_large)
            is ThemePackageError.UnsupportedFormat -> stringResource(R.string.theme_package_import_failed_format)
            is ThemePackageError.InvalidColor -> stringResource(R.string.theme_package_import_failed_color)
            ThemePackageError.NoValidColors, ThemePackageError.Empty -> stringResource(R.string.theme_import_no_keys)
            else -> stringResource(R.string.theme_package_import_failed_invalid)
        }
        outcome == 0 -> stringResource(R.string.theme_import_no_keys)
        outcome != null && outcome > 0 -> pluralStringResource(R.plurals.theme_import_ok, outcome, outcome)
        exportOutcome == ThemeExportOutcome.SUCCESS -> stringResource(R.string.theme_export_ok)
        exportOutcome == ThemeExportOutcome.FAILURE -> stringResource(R.string.theme_export_failed)
        savedSlotCount != null && savedSlotCount!! > 0 -> pluralStringResource(R.plurals.theme_import_ok, savedSlotCount!!, savedSlotCount!!)
        else -> null
    }
    LaunchedEffect(toastMsg) {
        val msg = toastMsg
        if (msg != null) {
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
            importOutcome = null
            exportOutcome = null
            packageFeedback = null
            savedSlotCount = null
        }
    }

    val scrollState = rememberScrollState()
    GlassScaffold(
        topBar = {
            GlassTopBar(
                title = stringResource(R.string.theme_editor_title),
                onBack = onBack,
                scrollState = scrollState,
                largeTitle = false,
                actions = {
                    TextButton(onClick = { runCatching { importLauncher.launch(arrayOf("*/*")) } }) {
                        Text(stringResource(R.string.theme_import), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = { runCatching { exportLauncher.launch("maodouchat-$variant.attheme") } }) {
                        Text(stringResource(R.string.theme_export), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    TextButton(onClick = { showResetConfirm = true }) {
                        Text(stringResource(R.string.theme_reset_all), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding()),
        ) {

            // 浅 / 深变体切换（两套独立存储）
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm)) {
                listOf("light" to R.string.theme_variant_light, "dark" to R.string.theme_variant_dark).forEach { (id, label) ->
                    val selected = variant == id
                    Text(
                        stringResource(label),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(end = MaodouDesign.Spacing.sm)
                            .clip(RoundedCornerShape(MaodouDesign.Radius.card))
                            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                            .clickable { variant = id }
                            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.tight)
                    )
                }
            }

            // 实时聊天预览卡片（固定在调色列表上方，切变体或拖动取色器即时更新）
            ThemeEditorChatPreviewCard(
                colors = previewColors,
                variant = variant,
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.xs),
            )

            // 提示、主题包操作、快速预设与颜色槽位列表（revision 驱动重绘）。
            // contentPadding 撑出底部留白，滚到底不压系统导航栏。
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(top = MaodouDesign.Spacing.xs),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    bottom = rememberSecondaryScreenBottomPadding(),
                ),
            ) {
                item(key = "editor_hint") {
                    Text(
                        stringResource(R.string.theme_editor_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.xs)
                    )
                }

                // 主题包导出 / 导入 / 分享（maodou-theme/1 JSON + .attheme 兼容）
                item(key = "package_actions") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MaodouDesign.Spacing.md)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = {
                                runCatching { packageImportLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
                            }
                        ) {
                            Text(stringResource(R.string.theme_package_import), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(
                            onClick = {
                                runCatching { packageExportLauncher.launch("maodouchat-theme.json") }
                            }
                        ) {
                            Text(stringResource(R.string.theme_package_export), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(
                            onClick = {
                                val json = MaodouThemePackageCodec.encode(buildCurrentThemePackage(context, defaultPackageName))
                                val ok = shareThemePackageText(
                                    context = context,
                                    jsonText = json,
                                    subject = defaultPackageName,
                                    chooserTitle = shareChooserTitle,
                                )
                                if (!ok) {
                                    packageFeedback = ThemePackageFeedback.ShareFailed
                                }
                            }
                        ) {
                            Text(stringResource(R.string.theme_package_share), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                // 快速配色预设（TG 社区热门配色一键应用，浅/深变体各一套）
                item(key = "quick_presets") {
                    val presets = if (variant == "dark") DARK_QUICK_PRESETS else LIGHT_QUICK_PRESETS
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.tight)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact)
                    ) {
                        presets.forEach { preset ->
                            Column(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(MaodouDesign.Radius.control))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                    .border(MaodouDesign.Stroke.hairline, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(MaodouDesign.Radius.control))
                                    .clickable {
                                        preset.slots.forEach { (slot, color) ->
                                            CustomThemeStore.setColor(context, variant, slot, color)
                                        }
                                        savedSlotCount = preset.slots.size
                                    }
                                    .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.dense)) {
                                    preset.swatches.forEach { c ->
                                        Box(
                                            modifier = Modifier
                                                .size(MaodouDesign.Size.iconSmall)
                                                .clip(CircleShape)
                                                .background(c)
                                                .border(MaodouDesign.Stroke.hairline, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), CircleShape)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.iconGap))
                                Text(
                                    stringResource(preset.nameRes),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                items(ThemeFileColorPolicy.SLOTS, key = { it }) { slot ->
                    val current = remember(revision, variant, slot) { CustomThemeStore.getColor(context, variant, slot) }
                    ThemeColorRow(
                        name = slotDisplayName(slot),
                        slotKey = slot,
                        current = current,
                        previewDefault = defaultSlotColor(slot, variant),
                        onClick = { editingSlot = slot },
                        onReset = { CustomThemeStore.clearColor(context, variant, slot) }
                    )
                    HorizontalDivider(thickness = MaodouDesign.Stroke.hairline, color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(start = MaodouDesign.Spacing.lg))
                }

                item(key = "plugins_section") {
                    Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
                    ThemePluginsSection()
                }
            }
        }
    }

    // 取色器弹窗
    editingSlot?.let { slot ->
        val initial = CustomThemeStore.getColor(context, variant, slot) ?: defaultSlotColor(slot, variant)
        val recent = remember(revision, variant) {
            ThemeFileColorPolicy.SLOTS.mapNotNull { CustomThemeStore.getColor(context, variant, it) }
                .distinct()
                .take(8)
        }
        ColorPickerDialog(
            title = slotDisplayName(slot),
            initial = initial,
            recent = recent,
            onColorChange = { color ->
                val updated = draftColorsByVariant[variant].orEmpty() + (slot to color)
                draftColorsByVariant = draftColorsByVariant + (variant to updated)
            },
            onDismiss = {
                val remaining = draftColorsByVariant[variant].orEmpty() - slot
                draftColorsByVariant = if (remaining.isEmpty()) {
                    draftColorsByVariant - variant
                } else {
                    draftColorsByVariant + (variant to remaining)
                }
                editingSlot = null
            },
            onPick = { color ->
                CustomThemeStore.setColor(context, variant, slot, color)
                val remaining = draftColorsByVariant[variant].orEmpty() - slot
                draftColorsByVariant = if (remaining.isEmpty()) {
                    draftColorsByVariant - variant
                } else {
                    draftColorsByVariant + (variant to remaining)
                }
                editingSlot = null
                savedSlotCount = 1
            }
        )
    }

    // 重置全部颜色：不可撤销，必须二次确认，按钮文案写明「重置」而不是「确定」。
    if (showResetConfirm) {
        MaodouDialog(
            onDismissRequest = { showResetConfirm = false },
            title = stringResource(R.string.settings_theme_reset_confirm_title),
            message = stringResource(R.string.settings_theme_reset_confirm_message),
            confirmButton = {
                TextButton(onClick = {
                    showResetConfirm = false
                    draftColorsByVariant = draftColorsByVariant - variant
                    CustomThemeStore.clearAll(context, variant)
                }) { Text(stringResource(R.string.settings_theme_reset_confirm_action), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}

@Composable
private fun slotDisplayName(slot: String): String = stringResource(
    when (themeSlotKind(slot)) {
        ThemeSlotKind.ACCENT -> R.string.theme_slot_accent
        ThemeSlotKind.CHAT_BACKGROUND -> R.string.theme_slot_chat_background
        ThemeSlotKind.CHAT_IN_BUBBLE -> R.string.theme_slot_in_bubble
        ThemeSlotKind.CHAT_IN_TEXT -> R.string.theme_slot_in_text
        ThemeSlotKind.CHAT_OUT_BUBBLE -> R.string.theme_slot_out_bubble
        ThemeSlotKind.CHAT_OUT_TEXT -> R.string.theme_slot_out_text
        ThemeSlotKind.TEXT_PRIMARY -> R.string.theme_slot_text_primary
        ThemeSlotKind.INPUT_BACKGROUND -> R.string.theme_slot_input_background
        ThemeSlotKind.UNREAD_BADGE -> R.string.theme_slot_unread_badge
        ThemeSlotKind.SYSTEM_MESSAGE -> R.string.theme_slot_system_message
        ThemeSlotKind.WINDOW_BACKGROUND -> R.string.theme_slot_window_background
    }
)

/** 槽位的主题家族默认色预览（未覆盖时展示的参考值）。 */
private fun defaultSlotColor(slot: String, variant: String): Color {
    val dark = variant == "dark"
    val paint = com.maodouchat.ui.theme.resolveThemePaint(
        ThemeFamily.normalize(com.maodouchat.util.ThemePreferences.family.value),
        dark
    )
    return slotDefaultColor(paint, slot)
}

@Composable
private fun ThemeColorRow(
    name: String,
    slotKey: String,
    current: Color?,
    previewDefault: Color,
    onClick: () -> Unit,
    onReset: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(MaodouDesign.Size.avatarSmall)
                .clip(CircleShape)
                .background(current ?: previewDefault)
                .border(MaodouDesign.Stroke.thin, MaterialTheme.colorScheme.outlineVariant, CircleShape)
        )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.rowGutter))
        Column(modifier = Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(
                if (current != null) CustomThemeStore.formatArgb(current) else stringResource(R.string.theme_slot_default),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (current != null) {
            IconButton(onClick = onReset, modifier = Modifier.size(MaodouDesign.Size.iconLarge)) {
                Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.theme_slot_reset), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(MaodouDesign.Size.iconDense))
            }
        }
    }
}

