package com.maodouchat.ui.screen.settings

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.work.WorkInfo
import com.maodouchat.R
import com.maodouchat.core.model.AppUpdatePolicy
import com.maodouchat.data.repository.PublicServerInfoRepository
import com.maodouchat.network.ApiConfig
import com.maodouchat.ui.component.mochi.MaodouButton
import com.maodouchat.ui.component.mochi.MaodouButtonStyle
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.component.mochi.MaodouListCard
import com.maodouchat.ui.component.mochi.MaodouListRow
import com.maodouchat.ui.theme.GlassScaffold
import com.maodouchat.ui.theme.GlassTopBar
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.update.AppUpdateDownloadScheduler
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.time.Year

/**
 * 关于 / 版本页 — 展示应用图标、名称、版本、版权与安全摘要。
 */
@Composable
@SuppressLint("LocalContextGetResourceValueCall")
fun AboutScreen(onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val versionName = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0.0" }.getOrDefault("1.0.0")
    }
    val versionCode = remember {
        runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else @Suppress("DEPRECATION") info.versionCode
        }.getOrDefault(0)
    }
    val scope = rememberCoroutineScope()
    var checkingUpdate by remember { mutableStateOf(false) }
    var downloadingUpdate by remember { mutableStateOf(false) }
    var updateMessage by remember { mutableStateOf<String?>(null) }
    var downloadUrl by remember { mutableStateOf<String?>(null) }
    var downloadSha256 by remember { mutableStateOf<String?>(null) }
    var downloadVersionCode by remember { mutableIntStateOf(0) }
    var showLicenses by remember { mutableStateOf(false) }
    val serverIdentity by com.maodouchat.network.ServerIdentity.current.collectAsStateWithLifecycle()

    LaunchedEffect(downloadingUpdate) {
        if (!downloadingUpdate) return@LaunchedEffect
        AppUpdateDownloadScheduler.observe(context).collectLatest { info ->
            val percent = AppUpdateDownloadScheduler.progressOf(info)
            if (percent > 0) {
                updateMessage = context.getString(R.string.about_update_downloading, percent)
            }
            when (info?.state) {
                WorkInfo.State.SUCCEEDED -> downloadingUpdate = false
                WorkInfo.State.FAILED, WorkInfo.State.CANCELLED -> {
                    downloadingUpdate = false
                    updateMessage = context.getString(R.string.about_update_install_failed)
                }
                else -> Unit
            }
        }
    }

    GlassScaffold(
        topBar = {
            GlassTopBar(
                title = stringResource(R.string.about_title),
                onBack = onBack,
                scrollState = scrollState,
                largeTitle = false,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(
                    top = innerPadding.calculateTopPadding() + MaodouDesign.Spacing.lg,
                    // 二级页没有悬浮底栏，但仍要让内容避开系统导航栏。
                    bottom = rememberSecondaryScreenBottomPadding(),
                    start = MaodouDesign.Spacing.screenHorizontal,
                    end = MaodouDesign.Spacing.screenHorizontal,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.lg),
        ) {
            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
            Image(
                painter = painterResource(R.drawable.logo),
                contentDescription = stringResource(R.string.app_name),
                modifier = Modifier
                    .size(88.dp)
                    .clip(RoundedCornerShape(22.dp)),
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs)) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.about_version_format, versionName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalChatPalette.current.textSecondary,
                )
            }

            MaodouListCard {
                MaodouListRow(title = stringResource(R.string.about_version), value = versionName, chevron = false)
                MaodouListRow(
                    title = stringResource(R.string.about_server),
                    value = if (ApiConfig.isUsingRuntimeServer) {
                        serverIdentity?.name?.takeIf(String::isNotBlank)
                            ?: stringResource(R.string.about_server_third_party)
                    } else {
                        stringResource(R.string.about_server_official)
                    },
                    chevron = false,
                )
                MaodouListRow(title = stringResource(R.string.about_privacy), value = stringResource(R.string.about_privacy_value), chevron = false)
                MaodouListRow(title = stringResource(R.string.about_security), value = stringResource(R.string.about_security_value), chevron = false)
                MaodouListRow(
                    title = stringResource(R.string.about_source),
                    leadingIcon = Icons.Outlined.Code,
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, context.getString(R.string.about_source_url).toUri())
                            )
                        }
                    },
                )
                MaodouListRow(
                    title = stringResource(R.string.about_licenses),
                    leadingIcon = Icons.Outlined.Description,
                    onClick = { showLicenses = true },
                )
            }

            Text(
                text = stringResource(R.string.about_tagline),
                style = MaterialTheme.typography.bodyMedium,
                color = LocalChatPalette.current.textSecondary,
            )

            MaodouListCard {
                MaodouListRow(
                    title = stringResource(R.string.about_check_update),
                    leadingIcon = Icons.Outlined.SystemUpdate,
                    loading = checkingUpdate,
                    enabled = !checkingUpdate && !downloadingUpdate,
                    onClick = {
                        if (checkingUpdate) return@MaodouListRow
                        checkingUpdate = true
                        updateMessage = null
                        downloadUrl = null
                        downloadSha256 = null
                        downloadVersionCode = 0
                        scope.launch {
                            val result = PublicServerInfoRepository().publicUpdates(ApiConfig.BASE_URL)
                            checkingUpdate = false
                            result.fold(
                                onSuccess = { remote ->
                                    if (AppUpdatePolicy.shouldOfferUpdate(versionCode, remote.versionCode, remote.apkUrl, remote.apkSha256, runtimeBaseUrl = ApiConfig.BASE_URL)) {
                                        updateMessage = context.getString(
                                            R.string.about_update_available,
                                            remote.versionName.ifBlank { remote.versionCode.toString() },
                                        )
                                        downloadUrl = remote.apkUrl
                                        downloadSha256 = remote.apkSha256
                                        downloadVersionCode = remote.versionCode
                                    } else {
                                        updateMessage = context.getString(R.string.about_update_latest)
                                    }
                                },
                                onFailure = {
                                    updateMessage = context.getString(R.string.about_update_failed)
                                },
                            )
                        }
                    },
                )
            }

            updateMessage?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalChatPalette.current.textSecondary,
                )
            }
            downloadUrl?.let { url ->
                MaodouButton(
                    onClick = {
                        if (downloadingUpdate) return@MaodouButton
                        downloadingUpdate = true
                        AppUpdateDownloadScheduler.enqueue(
                            context = context,
                            apkUrl = url,
                            expectedSha256 = downloadSha256.orEmpty(),
                            expectedVersionCode = downloadVersionCode,
                        )
                    },
                    enabled = !downloadingUpdate,
                    style = MaodouButtonStyle.Tonal,
                ) {
                    Text(stringResource(R.string.about_update_download))
                }
            }

            Spacer(modifier = Modifier.height(MaodouDesign.Spacing.md))
            Text(
                text = stringResource(R.string.about_copyright, Year.now().value.toString()),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
    }

    if (showLicenses) {
        MaodouDialog(
            onDismissRequest = { showLicenses = false },
            title = stringResource(R.string.about_licenses),
            confirmButton = {
                TextButton(onClick = { showLicenses = false }) {
                    Text(stringResource(R.string.common_close))
                }
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md)) {
                Text(
                    text = stringResource(R.string.about_license_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalChatPalette.current.textSecondary,
                )
                TextButton(
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, context.getString(R.string.about_license_url).toUri())
                            )
                        }
                    },
                ) {
                    Text(stringResource(R.string.about_license_open))
                }
            }
        }
    }
}
