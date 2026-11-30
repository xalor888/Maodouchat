package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.messaging.ComposerLengthPolicy
import com.maodouchat.domain.messaging.ComposerLengthWarning
import com.maodouchat.ui.component.accessibleHintText
import com.maodouchat.ui.theme.UnreadRed

/**
 * 输入框本体（G95 从 `ChatDetailComponents.kt` 的 `ComposerPane` 拆出，原 46 行）。
 *
 * 内含三条容易在后续改动中被破坏的判定：
 * 1. **1.175 回车发送偏好三处联动**——`singleLine` / `imeAction` / `keyboardActions.onSend`
 *    必须同源于一个 `enterToSend`：开 → 单行 + IME Send + 回车即发；
 *    关 → 多行 + 回车换行。只改其中一处会出现「看着能回车发但实际换了行」这类割裂；
 * 2. **字数计数 80% 才出现、90% 变红**——不到 80% 不显示（避免常态噪音），
 *    超过 90% 用 `UnreadRed` 提示即将触顶；
 * 3. **容器与指示线全透明**——外层 `Box` 已画好圆角背景，TextField 自己的
 *    container/indicator 若不一并透明会画出双层边框。
 *
 * **拆解约束**：不抓任何全局单例、不读数据库、不 import `MaodouchatApp`；
 * `Context` 只用 `LocalContext.current`（读回车发送偏好）。纯搬移，不改判断。
 *
 * @param value 当前输入文本
 * @param onValueChange 文本变化
 * @param isSending 是否正在发送（发送中禁用回车发送，防重复）
 */
@Composable
internal fun ChatDetailComposerInput(
    value: String,
    onValueChange: (String) -> Unit,
    isSending: Boolean,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val enterToSend = com.maodouchat.util.ComposerPreferences.enterToSend(context)
    val lengthWarning = ComposerLengthPolicy.warningLevel(value.length)
    val hintColor = accessibleHintText()
    val placeholder = stringResource(R.string.chat_message_placeholder)

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 0.dp, minHeight = 42.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f))
            .border(
                width = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                shape = RoundedCornerShape(22.dp)
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = hintColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = enterToSend,
                    maxLines = if (enterToSend) 1 else 4,
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    keyboardOptions = KeyboardOptions(
                        imeAction = if (enterToSend) ImeAction.Send else ImeAction.Default
                    ),
                    keyboardActions = KeyboardActions(
                        onSend = { if (enterToSend && !isSending) onSend() }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = placeholder },
                )
            }
            if (lengthWarning != ComposerLengthWarning.NONE) {
                Text(
                    text = "${value.length}/${ComposerLengthPolicy.MAX_LENGTH}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (lengthWarning == ComposerLengthWarning.NEAR_LIMIT) UnreadRed else hintColor,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
    }
}
