package com.maodouchat.feature.matrix.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maodouchat.feature.matrix.R
import com.maodouchat.feature.matrix.domain.normalizeHomeserverUrl
import com.maodouchat.feature.matrix.BuildConfig

/**
 * First-screen Matrix login: homeserver + username + password.
 * Deliberately plain Material 3 so it renders with the same theme the app
 * already supplies, without importing the app's private screen components.
 */
@Composable
fun MatrixLoginScreen(
    isLoading: Boolean,
    errorMessage: String?,
    onLogin: (homeserverUrl: String, username: String, password: String) -> Unit,
) {
    var homeserver by remember { mutableStateOf(BuildConfig.MATRIX_DEFAULT_HOMESERVER) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val errorInvalidHomeserver = stringResource(R.string.matrix_login_invalid_homeserver)

    val normalized = normalizeHomeserverUrl(homeserver)
    val canSubmit = !isLoading && normalized != null && username.isNotBlank() && password.isNotBlank()

    Box(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MatrixDesign.Spacing.screenHorizontal)
                .padding(top = MatrixDesign.Spacing.xl, bottom = MatrixDesign.Spacing.xl),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth().widthIn(max = 400.dp),
            ) {
                Spacer(modifier = Modifier.height(MatrixDesign.Spacing.xxl))
                Text(
                    text = "Matrix",
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Spacer(modifier = Modifier.height(MatrixDesign.Spacing.sm))
                Text(
                    text = stringResource(R.string.matrix_login_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(MatrixDesign.Spacing.xxl))

                Column(verticalArrangement = Arrangement.spacedBy(MatrixDesign.Spacing.md)) {
                    OutlinedTextField(
                        value = homeserver,
                        onValueChange = { homeserver = it; localError = null },
                        label = { Text(stringResource(R.string.matrix_login_homeserver)) },
                        placeholder = { Text("https://matrix.org") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        shape = RoundedCornerShape(MatrixDesign.Radius.control),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it; localError = null },
                        label = { Text(stringResource(R.string.matrix_login_username)) },
                        placeholder = { Text("@user:matrix.org") },
                        singleLine = true,
                        shape = RoundedCornerShape(MatrixDesign.Radius.control),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; localError = null },
                        label = { Text(stringResource(R.string.matrix_login_password)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        shape = RoundedCornerShape(MatrixDesign.Radius.control),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(modifier = Modifier.height(MatrixDesign.Spacing.xl))
                Button(
                    onClick = {
                        val base = normalizeHomeserverUrl(homeserver)
                        if (base == null) {
                            localError = errorInvalidHomeserver
                        } else {
                            onLogin(base, username.trim(), password)
                        }
                    },
                    enabled = canSubmit,
                    shape = RoundedCornerShape(MatrixDesign.Radius.control),
                    modifier = Modifier.fillMaxWidth().height(MatrixDesign.Size.primaryButtonHeight),
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(MatrixDesign.Size.iconMedium),
                        )
                    } else {
                        Text(
                            stringResource(R.string.matrix_login_action),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                val visibleError = localError ?: errorMessage
                if (!visibleError.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(MatrixDesign.Spacing.md))
                    Text(
                        text = visibleError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(modifier = Modifier.height(MatrixDesign.Spacing.xl))
                Text(
                    text = stringResource(R.string.matrix_login_phase_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
