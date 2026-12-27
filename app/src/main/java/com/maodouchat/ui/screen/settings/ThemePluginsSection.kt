package com.maodouchat.ui.screen.settings

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import com.maodouchat.R
import com.maodouchat.plugin.PluginDecodeResult
import com.maodouchat.plugin.PluginError
import com.maodouchat.plugin.PluginInstallResult
import com.maodouchat.plugin.PluginKind
import com.maodouchat.plugin.PluginManifest
import com.maodouchat.plugin.PluginManifestCodec
import com.maodouchat.plugin.PluginRegistry
import com.maodouchat.plugin.PluginSignatureVerifier
import com.maodouchat.plugin.SignatureVerdict
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface PluginFeedback {
    data class Installed(val name: String) : PluginFeedback
    data class RepinnedAndInstalled(val name: String, val fingerprint: String) : PluginFeedback
    data class Uninstalled(val name: String) : PluginFeedback
    data object ReadFailed : PluginFeedback
    data class DuplicateId(val id: String) : PluginFeedback
    data class SignatureRejected(
        val reason: String,
        val pluginId: String? = null,
        val incomingPublicKey: String? = null,
        val manifest: PluginManifest? = null,
    ) : PluginFeedback
    data class DecodeFailed(val error: PluginError) : PluginFeedback
}

/**
 * 仅当拒签原因为公钥不一致且具备插件 ID、待导入清单与可解析的新公钥时，才允许向用户展示「信任新公钥…」操作。
 */
internal fun canOfferRepin(feedback: PluginFeedback?): Boolean {
    val rejected = feedback as? PluginFeedback.SignatureRejected ?: return false
    val incomingKey = rejected.incomingPublicKey ?: return false
    return rejected.reason == PluginSignatureVerifier.ERROR_KEY_MISMATCH &&
        !rejected.pluginId.isNullOrBlank() &&
        rejected.manifest != null &&
        PluginSignatureVerifier.keyFingerprint(incomingKey) != null
}

/**
 * 主题编辑器中的「插件」分区（可独立挂载）：
 * - 展示已安装声明式插件（名称 / 版本 / 作者）并提供卸载按钮；
 * - 通过 SAF `OpenDocument` 导入 `maodou-plugin/1` JSON 清单并分类提示结果。
 */
@Composable
fun ThemePluginsSection(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val plugins by PluginRegistry.pluginsFlow.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf<PluginFeedback?>(null) }
    var pendingRepin by remember { mutableStateOf<PluginFeedback.SignatureRejected?>(null) }

    LaunchedEffect(Unit) {
        PluginRegistry.load(context)
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val readResult = withContext(Dispatchers.IO) {
                    readTextBounded(maxBytes = PluginManifestCodec.MAX_SIZE_BYTES) {
                        context.contentResolver.openInputStream(uri)
                    }
                }
                when (readResult) {
                    ReadBoundedResult.TooLarge ->
                        feedback = PluginFeedback.DecodeFailed(PluginError.TooLarge)
                    ReadBoundedResult.Failure ->
                        feedback = PluginFeedback.ReadFailed
                    is ReadBoundedResult.Ok -> {
                        when (val decoded = PluginManifestCodec.decode(readResult.text)) {
                            is PluginDecodeResult.Failure ->
                                feedback = PluginFeedback.DecodeFailed(decoded.error)
                            is PluginDecodeResult.Ok -> {
                                val manifest = decoded.manifest
                                when (val result = PluginRegistry.install(context, manifest)) {
                                    is PluginInstallResult.Installed ->
                                        feedback = PluginFeedback.Installed(manifest.name)
                                    is PluginInstallResult.DuplicateId ->
                                        feedback = PluginFeedback.DuplicateId(result.id)
                                    is PluginInstallResult.SignatureRejected ->
                                        feedback = PluginFeedback.SignatureRejected(
                                            reason = result.reason,
                                            pluginId = result.id,
                                            incomingPublicKey = manifest.signature?.publicKey,
                                            manifest = manifest,
                                        )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val currentFeedback = feedback
    val repinActionable = canOfferRepin(currentFeedback)
    val toastMsg: String? = if (repinActionable) {
        null
    } else {
        when (currentFeedback) {
            null -> null
            is PluginFeedback.Installed -> stringResource(R.string.plugin_import_ok, currentFeedback.name)
            is PluginFeedback.RepinnedAndInstalled -> stringResource(R.string.plugin_repin_ok, currentFeedback.fingerprint)
            is PluginFeedback.Uninstalled -> stringResource(R.string.plugin_uninstall_ok, currentFeedback.name)
            PluginFeedback.ReadFailed -> stringResource(R.string.plugin_import_failed_read)
            is PluginFeedback.DuplicateId -> stringResource(R.string.plugin_import_failed_duplicate, currentFeedback.id)
            is PluginFeedback.SignatureRejected -> when (currentFeedback.reason) {
                PluginSignatureVerifier.ERROR_KEY_MISMATCH ->
                    stringResource(R.string.plugin_import_failed_signature_key_mismatch)
                PluginSignatureVerifier.ERROR_SIGNATURE_REQUIRED ->
                    stringResource(R.string.plugin_import_failed_signature_required)
                else ->
                    stringResource(R.string.plugin_import_failed_signature)
            }
            is PluginFeedback.DecodeFailed -> when (currentFeedback.error) {
                PluginError.TooLarge -> stringResource(R.string.plugin_import_failed_too_large)
                is PluginError.ForbiddenKey -> stringResource(R.string.plugin_import_failed_forbidden_key)
                is PluginError.UnsupportedFormat -> stringResource(R.string.plugin_import_failed_format)
                is PluginError.InvalidId -> stringResource(R.string.plugin_import_failed_id)
                is PluginError.InvalidColor -> stringResource(R.string.plugin_import_failed_color)
                is PluginError.InvalidSignature -> stringResource(R.string.plugin_import_failed_signature)
                PluginError.Empty,
                PluginError.InvalidJson,
                is PluginError.InvalidField,
                -> stringResource(R.string.plugin_import_failed_invalid)
            }
        }
    }
    val toastDuration = if (currentFeedback is PluginFeedback.RepinnedAndInstalled) {
        Toast.LENGTH_LONG
    } else {
        Toast.LENGTH_SHORT
    }
    LaunchedEffect(currentFeedback, toastMsg) {
        if (toastMsg != null) {
            Toast.makeText(context, toastMsg, toastDuration).show()
            feedback = null
        }
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.plugin_section_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(
                onClick = {
                    runCatching { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
                },
            ) {
                Text(
                    text = stringResource(R.string.plugin_import_button),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (currentFeedback is PluginFeedback.SignatureRejected && repinActionable) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.xs),
                shape = MaodouDesign.DesignShapes.card,
                color = MaterialTheme.colorScheme.errorContainer,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MaodouDesign.Spacing.md, vertical = MaodouDesign.Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                ) {
                    Text(
                        text = stringResource(R.string.plugin_import_failed_signature_key_mismatch),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { pendingRepin = currentFeedback }) {
                        Text(
                            text = stringResource(R.string.plugin_repin_action),
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (plugins.isEmpty()) {
            Text(
                text = stringResource(R.string.plugin_empty_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.xs),
            )
        } else {
            plugins.forEach { plugin ->
                InstalledPluginRow(
                    manifest = plugin,
                    onUninstall = {
                        if (PluginRegistry.uninstall(context, plugin.id)) {
                            feedback = PluginFeedback.Uninstalled(plugin.name)
                        }
                    },
                )
                HorizontalDivider(
                    thickness = MaodouDesign.Stroke.hairline,
                    color = MaterialTheme.colorScheme.outlineVariant,
                    modifier = Modifier.padding(start = MaodouDesign.Spacing.lg),
                )
            }
        }
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
    }

    val repinTarget = pendingRepin
    if (repinTarget != null) {
        val pluginId = repinTarget.pluginId
        val incomingKey = repinTarget.incomingPublicKey
        val manifest = repinTarget.manifest
        if (pluginId != null && incomingKey != null && manifest != null) {
            val unknownLabel = stringResource(R.string.plugin_signature_fingerprint_unknown)
            val oldPinnedKey = remember(repinTarget) { PluginRegistry.pinnedKey(context, pluginId) }
            val oldFingerprint = remember(oldPinnedKey, unknownLabel) {
                oldPinnedKey?.let(PluginSignatureVerifier::keyFingerprint) ?: unknownLabel
            }
            val newFingerprint = remember(incomingKey, unknownLabel) {
                PluginSignatureVerifier.keyFingerprint(incomingKey) ?: unknownLabel
            }
            MaodouDialog(
                onDismissRequest = { pendingRepin = null },
                title = stringResource(R.string.plugin_repin_dialog_title),
                message = stringResource(R.string.plugin_repin_dialog_message, oldFingerprint, newFingerprint),
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingRepin = null
                            PluginRegistry.repin(context, pluginId, incomingKey)
                            when (val retryResult = PluginRegistry.install(context, manifest)) {
                                is PluginInstallResult.Installed -> {
                                    feedback = PluginFeedback.RepinnedAndInstalled(
                                        name = manifest.name,
                                        fingerprint = newFingerprint,
                                    )
                                }
                                is PluginInstallResult.DuplicateId -> {
                                    feedback = PluginFeedback.DuplicateId(retryResult.id)
                                }
                                is PluginInstallResult.SignatureRejected -> {
                                    feedback = PluginFeedback.SignatureRejected(
                                        reason = retryResult.reason,
                                        pluginId = retryResult.id,
                                        incomingPublicKey = manifest.signature?.publicKey,
                                        manifest = manifest,
                                    )
                                }
                            }
                        },
                    ) {
                        Text(
                            text = stringResource(R.string.plugin_repin_confirm),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingRepin = null }) {
                        Text(text = stringResource(R.string.common_cancel))
                    }
                },
            )
        } else {
            pendingRepin = null
        }
    }
}

@Composable
private fun InstalledPluginRow(
    manifest: PluginManifest,
    onUninstall: () -> Unit,
) {
    val kindLabel = stringResource(
        when (manifest.kind) {
            PluginKind.THEME -> R.string.plugin_kind_theme
            PluginKind.DECLARATIVE_UI -> R.string.plugin_kind_ui
        },
    )
    val isSigned = remember(manifest) {
        manifest.signature != null && PluginSignatureVerifier.verify(manifest) is SignatureVerdict.Verified
    }
    val fingerprint = remember(manifest, isSigned) {
        if (isSigned) {
            manifest.signature?.publicKey?.let(PluginSignatureVerifier::keyFingerprint)
        } else {
            null
        }
    }
    val signatureLabel = when {
        isSigned && fingerprint != null ->
            "${stringResource(R.string.plugin_signature_verified)} · ${stringResource(R.string.plugin_signature_fingerprint, fingerprint)}"
        isSigned -> stringResource(R.string.plugin_signature_verified)
        else -> stringResource(R.string.plugin_signature_unsigned)
    }
    val metaText = if (manifest.author.isNotBlank()) {
        "${stringResource(R.string.plugin_item_meta_with_author, manifest.version, manifest.author, kindLabel)} · $signatureLabel"
    } else {
        "${stringResource(R.string.plugin_item_meta, manifest.version, kindLabel)} · $signatureLabel"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = manifest.name,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = metaText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(
            onClick = onUninstall,
            modifier = Modifier.size(MaodouDesign.Size.iconLarge),
        ) {
            Icon(
                imageVector = Icons.Outlined.Delete,
                contentDescription = stringResource(R.string.plugin_uninstall_action),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(MaodouDesign.Size.iconDense),
            )
        }
    }
}
