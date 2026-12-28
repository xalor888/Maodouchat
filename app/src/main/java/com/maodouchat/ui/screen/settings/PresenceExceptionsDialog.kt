package com.maodouchat.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.core.model.PresenceExceptionsDto
import com.maodouchat.core.model.UserDto
import com.maodouchat.data.repository.AccountSecurityNetworkRepository
import com.maodouchat.data.repository.ContactNetworkRepository
import com.maodouchat.ui.component.mochi.MaodouDialog
import com.maodouchat.ui.theme.LocalChatPalette
import com.maodouchat.ui.theme.MaodouDesign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private suspend fun defaultLoadPresenceExceptions(): Result<PresenceExceptionsLoadData> =
    coroutineScope {
        val friendsDeferred = async { ContactNetworkRepository().friends() }
        val exceptionsDeferred = async { AccountSecurityNetworkRepository().presenceExceptions() }
        val friends = friendsDeferred.await().getOrElse {
            exceptionsDeferred.cancel()
            return@coroutineScope Result.failure(it)
        }
        val exceptions = exceptionsDeferred.await().getOrElse {
            return@coroutineScope Result.failure(it)
        }
        Result.success(PresenceExceptionsLoadData(friends = friends, exceptions = exceptions))
    }

private suspend fun defaultSavePresenceExceptions(
    payload: PresenceExceptionsPayload,
): Result<PresenceExceptionsDto> = AccountSecurityNetworkRepository().replacePresenceExceptions(
    allow = payload.allow,
    deny = payload.deny,
)

@Composable
internal fun PresenceExceptionsDialog(
    onDismiss: () -> Unit,
    loadData: suspend () -> Result<PresenceExceptionsLoadData> = ::defaultLoadPresenceExceptions,
    saveData: suspend (PresenceExceptionsPayload) -> Result<PresenceExceptionsDto> = ::defaultSavePresenceExceptions,
) {
    val scope = rememberCoroutineScope()
    val knownServerErrors = rememberSettingsServerErrorStrings()
    val loadFailedFallback = stringResource(R.string.privacy_presence_exceptions_load_failed)
    val saveFailedFallback = stringResource(R.string.privacy_presence_exceptions_save_failed)
    val modeOptions = listOf(
        PresenceExceptionMode.DEFAULT to stringResource(R.string.privacy_presence_exceptions_mode_default),
        PresenceExceptionMode.ALLOW to stringResource(R.string.privacy_presence_exceptions_mode_allow),
        PresenceExceptionMode.DENY to stringResource(R.string.privacy_presence_exceptions_mode_deny),
    )

    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var friends by remember { mutableStateOf<List<UserDto>>(emptyList()) }
    var modes by remember { mutableStateOf<Map<String, PresenceExceptionMode>>(emptyMap()) }
    var loadJob by remember { mutableStateOf<Job?>(null) }

    fun startLoad() {
        loadJob?.cancel()
        loadError = null
        saveError = null
        isLoading = true
        loadJob = scope.launch {
            loadData().fold(
                onSuccess = { data ->
                    friends = data.friends
                    modes = buildPresenceExceptionModes(
                        allow = data.exceptions.allow,
                        deny = data.exceptions.deny,
                    )
                    isLoading = false
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    loadError = SettingsServerErrorText.localize(error, loadFailedFallback, knownServerErrors)
                    isLoading = false
                },
            )
        }
    }

    fun save() {
        if (isSaving || isLoading || loadError != null) return
        saveError = null
        isSaving = true
        val payload = buildPresenceExceptionsPayload(modes)
        scope.launch {
            saveData(payload).fold(
                onSuccess = {
                    isSaving = false
                    onDismiss()
                },
                onFailure = { error ->
                    if (error is CancellationException) throw error
                    saveError = SettingsServerErrorText.localize(error, saveFailedFallback, knownServerErrors)
                    isSaving = false
                },
            )
        }
    }

    LaunchedEffect(Unit) {
        startLoad()
    }

    MaodouDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        title = stringResource(R.string.privacy_presence_exceptions_title),
        confirmButton = {
            PrivacyDialogSaveButton(
                isSaving = isSaving,
                enabled = !isSaving && !isLoading && loadError == null && friends.isNotEmpty(),
                onClick = ::save,
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSaving) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = MaodouDesign.Size.auditListMaxHeight)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.md),
        ) {
            saveError?.takeIf { it.isNotBlank() }?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            when {
                isLoading -> {
                    PrivacyDialogLoadingRow(message = stringResource(R.string.settings_state_loading))
                }
                loadError != null -> {
                    SettingsErrorState(
                        message = loadError.orEmpty(),
                        onRetry = ::startLoad,
                    )
                }
                friends.isEmpty() -> {
                    Text(
                        text = stringResource(R.string.privacy_presence_exceptions_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalChatPalette.current.textSecondary,
                    )
                }
                else -> {
                    friends.forEach { user ->
                        PresenceExceptionUserRow(
                            user = user,
                            currentMode = presenceExceptionModeFor(user.id, modes),
                            modeOptions = modeOptions,
                            enabled = !isSaving,
                            onModeSelected = { selectedMode ->
                                modes = withPresenceExceptionMode(modes, user.id, selectedMode)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PresenceExceptionUserRow(
    user: UserDto,
    currentMode: PresenceExceptionMode,
    modeOptions: List<Pair<PresenceExceptionMode, String>>,
    enabled: Boolean,
    onModeSelected: (PresenceExceptionMode) -> Unit,
) {
    val selectedIdx = modeOptions.indexOfFirst { it.first == currentMode }.coerceAtLeast(0)
    val subtitle = user.username?.takeIf { it.isNotBlank() }?.let { "@$it" }
        ?: user.status.takeIf { it.isNotBlank() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("presence_exception_row_${user.id}"),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
    ) {
        PrivacyUserIdentityRow(
            user = user,
            subtitle = subtitle,
        )
        SettingsSegmentedRow(
            options = modeOptions.map { it.second },
            selectedIndex = selectedIdx,
            onSelect = { idx -> onModeSelected(modeOptions[idx].first) },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
