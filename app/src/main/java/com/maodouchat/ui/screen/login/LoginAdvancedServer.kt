package com.maodouchat.ui.screen.login

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.ui.theme.MaodouDimens
import com.maodouchat.ui.theme.MaodouDesign

/**
 * 登录页「高级」折叠区：服务器地址入口。
 *
 * 此前切换服务器只能从设置里进——首次登录、换自建服务器、或者连不上默认服务器时，
 * 用户在登录页无路可走。折叠而不是常驻，是因为绝大多数人用默认服务器，常驻会制造噪声；
 * 但一旦需要，入口就在表单正下方，不必离开登录页。
 */
@Composable
internal fun LoginAdvancedServer(
    serverLabel: String,
    isCustomServer: Boolean,
    onOpenServer: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val collapseOrExpandLabel = stringResource(
        if (expanded) R.string.login_advanced_collapse else R.string.login_advanced_expand
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        TextButton(
            onClick = { expanded = !expanded },
            modifier = Modifier
                .heightIn(min = MaodouDesign.Size.minTouchTarget)
                .semantics {
                    contentDescription = collapseOrExpandLabel
                }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs)
            ) {
                Icon(
                    Icons.Outlined.Dns,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = MaodouDesign.Spacing.xxs)
                )
                Text(
                    stringResource(R.string.login_advanced),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Icon(
                    if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(),
            exit = shrinkVertically()
        ) {
            Surface(
                shape = RoundedCornerShape(MaodouDimens.ControlRadius),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(
                        horizontal = MaodouDesign.Spacing.lg,
                        vertical = MaodouDesign.Spacing.md
                    ),
                    verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs)
                ) {
                    Text(
                        stringResource(R.string.login_advanced_server),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = serverLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(
                        onClick = onOpenServer,
                        modifier = Modifier.heightIn(min = MaodouDesign.Size.minTouchTarget)
                    ) {
                        Text(
                            stringResource(R.string.login_advanced_switch_server),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (!isCustomServer) {
                        Text(
                            stringResource(R.string.login_advanced_default_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
