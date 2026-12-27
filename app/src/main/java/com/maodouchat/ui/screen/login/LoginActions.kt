package com.maodouchat.ui.screen.login

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.maodouchat.R
import com.maodouchat.domain.messaging.LoginUiState
import com.maodouchat.network.ApiConfig
import com.maodouchat.network.ServerIdentity
import com.maodouchat.ui.theme.MaodouDimens
import com.maodouchat.ui.theme.MaodouDesign
import java.net.URI

// 表单操作区：提交按钮与当前服务器身份入口
@Composable
internal fun LoginActions(
    state: LoginUiState,
    onSubmit: () -> Unit,
    onOpenServer: () -> Unit,
    onStartOidcLogin: () -> Unit = {},
) {
    // 提交按钮
    val btnInteractionSource = remember { MutableInteractionSource() }
    val btnPressed by btnInteractionSource.collectIsPressedAsState()
    val btnScale by animateFloatAsState(
        targetValue = if (btnPressed) 0.97f else 1f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 400f),
        label = "loginBtnScale"
    )
    Button(
        onClick = { onSubmit() },
        enabled = !state.isLoading && !state.oidcLoading,
        shape = RoundedCornerShape(MaodouDimens.ControlRadius),
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
        interactionSource = btnInteractionSource,
        modifier = Modifier
            .fillMaxWidth()
            .height(MaodouDesign.Size.primaryButtonHeight)
            .graphicsLayer {
                scaleX = btnScale
                scaleY = btnScale
            }
    ) {
        if (state.isLoading) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.onPrimary,
                strokeWidth = MaodouDesign.Stroke.emphasis,
                modifier = Modifier.size(MaodouDesign.Size.iconMedium)
            )
        } else {
            val label = when (state.selectedTab) {
                0 -> stringResource(R.string.login_tab)
                1 -> stringResource(R.string.register_tab)
                else -> stringResource(R.string.reset_password_action)
            }
            Text(label, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium, fontSize = 16.sp))
        }
    }

    if (state.selectedTab == 0 && state.oidcEnabled) {
        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
        OutlinedButton(
            onClick = onStartOidcLogin,
            enabled = !state.isLoading && !state.oidcLoading,
            shape = RoundedCornerShape(MaodouDimens.ControlRadius),
            modifier = Modifier
                .fillMaxWidth()
                .height(MaodouDesign.Size.primaryButtonHeight)
        ) {
            if (state.oidcLoading) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = MaodouDesign.Stroke.emphasis,
                    modifier = Modifier.size(MaodouDesign.Size.iconMedium)
                )
            } else {
                Text(
                    stringResource(R.string.login_oidc_button),
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium, fontSize = 15.sp)
                )
            }
        }
    }

    // 第三方服务器模式下登录前明示当前服务器身份，避免误登。
    // 2026-11-30：入口从「常驻一行服务器地址」改成「高级」折叠区，地址不再抢占表单空间，
    // 但换服务器仍然只需要一次点击（展开 → 切换）。
    val serverIdentity by ServerIdentity.current.collectAsStateWithLifecycle()
    val serverLabel = if (ApiConfig.isUsingRuntimeServer) {
        val host = runCatching { URI(ApiConfig.BASE_URL).host }
            .getOrNull() ?: ApiConfig.BASE_URL
        serverIdentity?.name?.takeIf(String::isNotBlank)?.let { "$it · $host" } ?: host
    } else {
        stringResource(R.string.settings_server)
    }
    LoginAdvancedServer(
        serverLabel = serverLabel,
        isCustomServer = ApiConfig.isUsingRuntimeServer,
        onOpenServer = onOpenServer,
    )
}
