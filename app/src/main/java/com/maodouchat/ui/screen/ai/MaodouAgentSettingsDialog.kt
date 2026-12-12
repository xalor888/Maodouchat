package com.maodouchat.ui.screen.ai

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.ai.agent.AiSettingsSync
import com.maodouchat.domain.messaging.AiSettingsSyncPolicy
import com.maodouchat.ui.theme.MaodouDesign

/**
 * AI 页设置：编辑随账号同步的系统提示词。模型与温度仍在「AI 与隐私」端点表单，
 * 保存时自动推送同一份账号设置。
 */
@Composable
internal fun AgentSettingsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var prompt by remember { mutableStateOf(AiSettingsSync.cachedSystemPrompt(context)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.agent_settings_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    stringResource(R.string.agent_settings_prompt_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(MaodouDesign.Spacing.sm))
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it.take(AiSettingsSyncPolicy.MAX_SYSTEM_PROMPT_CHARS) },
                    label = { Text(stringResource(R.string.agent_settings_prompt)) },
                    minLines = 4,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    AiSettingsSync.stageSystemPrompt(context, prompt)
                    AiSettingsSync.pushAsync(context)
                    Toast.makeText(context, R.string.agent_settings_saved, Toast.LENGTH_SHORT).show()
                    onDismiss()
                }
            ) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        }
    )
}
