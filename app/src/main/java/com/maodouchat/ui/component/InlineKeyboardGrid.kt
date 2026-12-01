package com.maodouchat.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.ui.theme.MaodouDesign

// ─── InlineKeyboardGrid ───
@Composable
internal fun InlineKeyboardGrid(
    rows: List<List<InlineKeyboardButtonPresentation>>,
    isOwnMessage: Boolean,
    messageId: String,
    onClick: ((String, String) -> Unit)?
) {
    if (rows.isEmpty() || onClick == null) return
    val tokens = rememberBubblePaletteColors(isOwnMessage = isOwnMessage)
    Column(
        modifier = Modifier
            .padding(top = MaodouDesign.Spacing.tight)
            .fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs)
    ) {
        rows.forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs)
            ) {
                row.forEach { btn ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(MaodouDesign.Radius.sm))
                            .background(tokens.chipBackground)
                            .clickable {
                                val data = btn.callbackData.ifBlank { btn.text }
                                onClick(messageId, data)
                            }
                            .padding(horizontal = MaodouDesign.Spacing.sm, vertical = MaodouDesign.Spacing.compact),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = btn.text,
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.chipContent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
