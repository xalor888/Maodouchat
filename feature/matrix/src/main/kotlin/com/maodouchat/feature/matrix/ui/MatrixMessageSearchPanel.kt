package com.maodouchat.feature.matrix.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maodouchat.feature.matrix.R
import com.maodouchat.feature.matrix.domain.MatrixMessageSearchHit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MatrixMessageSearchResults(
    state: MatrixMessageSearchState,
    onJumpToMessage: (String) -> Unit,
    onRetry: (String) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize(),
    ) {
        when (state) {
            MatrixMessageSearchState.Idle -> CenteredHint(
                stringResource(R.string.matrix_room_search_idle_hint),
            )
            is MatrixMessageSearchState.Searching -> Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(MatrixDesign.Spacing.lg),
            ) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                Spacer(modifier = Modifier.width(MatrixDesign.Spacing.md))
                Column {
                    Text(state.query, style = MaterialTheme.typography.bodyMedium)
                    if (state.pagesLoaded > 0) {
                        Text(
                            text = stringResource(
                                R.string.matrix_room_search_scanning_history,
                                state.pagesLoaded,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            is MatrixMessageSearchState.Empty -> CenteredHint(
                stringResource(R.string.matrix_room_search_empty),
            )
            is MatrixMessageSearchState.Failed -> Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth().padding(MatrixDesign.Spacing.lg),
            ) {
                Text(
                    text = stringResource(R.string.matrix_room_search_failed, state.message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = { onRetry(state.query) }) {
                    Text(stringResource(R.string.matrix_room_search_retry))
                }
            }
            is MatrixMessageSearchState.Results -> Column {
                Text(
                    text = pluralStringResource(
                        R.plurals.matrix_room_search_result_count,
                        state.hits.size,
                        state.hits.size,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(
                        horizontal = MatrixDesign.Spacing.lg,
                        vertical = MatrixDesign.Spacing.sm,
                    ),
                )
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(items = state.hits, key = { it.eventId }) { hit ->
                        SearchHitRow(hit = hit, onClick = { onJumpToMessage(hit.eventId) })
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchHitRow(
    hit: MatrixMessageSearchHit,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = MatrixDesign.Spacing.lg, vertical = MatrixDesign.Spacing.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = hit.senderName
                    ?: hit.senderId?.substringBefore(':')?.removePrefix("@")
                    ?: "",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            hit.timestamp?.let {
                Text(
                    text = SimpleDateFormat("MM/dd HH:mm", Locale.getDefault()).format(Date(it)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(
            text = hit.snippet,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CenteredHint(text: String) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        modifier = Modifier.fillMaxSize().padding(MatrixDesign.Spacing.lg),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
