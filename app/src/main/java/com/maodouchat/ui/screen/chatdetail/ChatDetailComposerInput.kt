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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.messaging.ComposerLengthPolicy
import com.maodouchat.domain.messaging.ComposerLengthWarning
import com.maodouchat.ui.component.accessibleHintText
import com.maodouchat.ui.theme.MaodouDesign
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
 * @param pendingInsert 待插入文本（表情面板点 emoji 时由上层送到光标处）；
 *   非空时插入到当前选区（选区非空则替换选区），插入后光标停在插入内容之后。
 * @param onInsertConsumed 待插入文本已被消费（上层据此清空 pendingInsert）
 */
@Composable
internal fun ChatDetailComposerInput(
    value: String,
    onValueChange: (String) -> Unit,
    isSending: Boolean,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
    pendingInsert: String? = null,
    onInsertConsumed: () -> Unit = {},
) {
    val context = LocalContext.current
    val enterToSend = com.maodouchat.util.ComposerPreferences.enterToSend(context)
    val hintColor = accessibleHintText()
    val placeholder = stringResource(R.string.chat_message_placeholder)

    // 输入框内部用 TextFieldValue 持有光标：表情面板的 emoji 要插到光标处而不是末尾，
    // 选区非空时替换选区，插入后光标停在 emoji 后面。
    var fieldValue by remember { mutableStateOf(TextFieldValue(value)) }
    // 最近一次由本组件写回上层的文本：区分「上层回灌了我刚写的内容」与「上层改了文本」——
    // 前者不能重置光标，否则插入 emoji 后光标会被弹到末尾。
    var lastEmitted by remember { mutableStateOf(value) }
    LaunchedEffect(value) {
        if (value != lastEmitted) {
            lastEmitted = value
            fieldValue = TextFieldValue(value, TextRange(value.length))
        }
    }
    LaunchedEffect(pendingInsert) {
        val insert = pendingInsert ?: return@LaunchedEffect
        val selection = fieldValue.selection
        val (next, cursor) = insertAtSelection(fieldValue.text, selection.min, selection.max, insert)
        fieldValue = TextFieldValue(next, TextRange(cursor))
        lastEmitted = next
        onValueChange(next)
        onInsertConsumed()
    }
    val lengthWarning = ComposerLengthPolicy.warningLevel(fieldValue.text.length)

    Box(
        modifier = modifier
            .defaultMinSize(minWidth = 0.dp, minHeight = MaodouDesign.Size.composerInputMinHeight)
            .clip(RoundedCornerShape(22.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.85f))
            .border(
                width = MaodouDesign.Spacing.halfDp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                shape = RoundedCornerShape(22.dp)
            )
            .padding(horizontal = MaodouDesign.Spacing.rowGutter, vertical = MaodouDesign.Spacing.compact),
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
                if (fieldValue.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = hintColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = fieldValue,
                    onValueChange = {
                        fieldValue = it
                        lastEmitted = it.text
                        onValueChange(it.text)
                    },
                    singleLine = enterToSend,
                    maxLines = if (enterToSend) 1 else 6,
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
                    text = stringResource(
                        R.string.chat_composer_remaining,
                        (ComposerLengthPolicy.MAX_LENGTH - fieldValue.text.length).coerceAtLeast(0),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (lengthWarning == ComposerLengthWarning.NEAR_LIMIT) UnreadRed else hintColor,
                    modifier = Modifier.padding(start = MaodouDesign.Spacing.tight),
                )
            }
        }
    }
}

/**
 * 在选区处插入文本（表情面板点 emoji 时用）。
 *
 * - 选区**非空**时**替换**选区（不是插到末尾，也不是追加）；
 * - 选区为空时插到光标处；
 * - 返回的新光标停在插入内容**之后**，方便连续输入；
 * - 越界的选区下标会被夹紧，脏数据不会崩。
 *
 * @return 新文本 + 新光标位置
 */
internal fun insertAtSelection(
    text: String,
    selectionStart: Int,
    selectionEnd: Int,
    insert: String,
): Pair<String, Int> {
    // 选区可能反向（左>右）：先归一成 start<=end，再夹到文本长度内。
    val start = minOf(selectionStart, selectionEnd).coerceIn(0, text.length)
    val end = maxOf(selectionStart, selectionEnd).coerceIn(start, text.length)
    return (text.substring(0, start) + insert + text.substring(end)) to (start + insert.length)
}
