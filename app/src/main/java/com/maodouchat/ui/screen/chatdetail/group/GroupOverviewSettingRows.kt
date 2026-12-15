package com.maodouchat.ui.screen.chatdetail.group

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.maodouchat.R
import com.maodouchat.ui.theme.MaodouDesign

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.fillMaxWidth().padding(
            start = MaodouDesign.Group.headerStart,
            top = MaodouDesign.Group.headerTop,
            bottom = MaodouDesign.Group.headerBottom,
        )
    )
}

@Composable
fun SettingTextFieldRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    onSave: () -> Unit,
    saveEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .groupSettingsSurface(isTop = true, isBottom = true)
            .padding(
                horizontal = MaodouDesign.Group.itemHorizontal,
                vertical = MaodouDesign.Group.itemVertical,
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
            TextField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                singleLine = true,
                label = { Text(label) },
                modifier = Modifier.weight(1f),
                colors = groupTextFieldColors(),
                shape = MaodouDesign.DesignShapes.chip
            )
        Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
        Button(onClick = onSave, enabled = saveEnabled) { Text(stringResource(R.string.common_save)) }
    }
}
