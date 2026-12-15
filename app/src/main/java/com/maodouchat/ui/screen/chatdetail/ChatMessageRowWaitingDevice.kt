package com.maodouchat.ui.screen.chatdetail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.core.model.Message
import com.maodouchat.ui.theme.MaodouDesign

/** 气泡下方「等待对方设备」提示行：打开解释弹窗，而不是把消息误报成发送失败。 */
@Composable
internal fun ChatMessageRowWaitingDevice(
    message: Message,
    onWaitingDeviceClick: ((Message) -> Unit)?,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
        modifier = Modifier.padding(
            top = MaodouDesign.Spacing.xxs,
            end = MaodouDesign.Spacing.rowGutter,
        ).then(
            if (onWaitingDeviceClick != null) {
                Modifier.clickable { onWaitingDeviceClick(message) }
            } else {
                Modifier
            },
        ),
    ) {
        Icon(
            imageVector = Icons.Default.Schedule,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(MaodouDesign.Size.bubbleMetaIcon),
        )
        Text(
            text = stringResource(R.string.chat_send_waiting_device),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
