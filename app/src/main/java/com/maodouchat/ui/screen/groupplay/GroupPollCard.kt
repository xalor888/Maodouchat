package com.maodouchat.ui.screen.groupplay

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.maodouchat.R
import com.maodouchat.domain.groups.PollListItem
import com.maodouchat.ui.theme.MaodouDesign

@Composable
internal fun PollCard(
    poll: PollListItem,
    voting: Boolean,
    voteAttempt: Int = 0,
    onVote: (List<Int>) -> Unit,
    canClose: Boolean,
    closing: Boolean,
    onClose: () -> Unit,
) {
    var pendingSelection by remember(poll.id, poll.myVotes) { mutableStateOf(poll.myVotes.toSet()) }
    // 断网时请求可能在一帧内就失败，Compose 观察不到 voting=true；用投票序号兜底，
    // 只要一次投票已结束且不在进行中，就恢复服务端快照（成功路径由 myVotes 变化刷新）。
    LaunchedEffect(voteAttempt, voting, poll.myVotes) {
        if (!voting) pendingSelection = poll.myVotes.toSet()
    }
    GroupPlayCard(
        title = poll.question,
        trailing = when {
            poll.closed -> {
                {
                    Text(
                        stringResource(R.string.group_play_closed),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
            canClose -> {
                {
                    TextButton(onClick = onClose, enabled = !closing) {
                        if (closing) {
                            CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconSmall), strokeWidth = MaodouDesign.Stroke.actionIndicator)
                        } else {
                            Text(stringResource(R.string.group_play_poll_end))
                        }
                    }
                }
            }
            else -> null
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.compact)) {
            poll.options.forEachIndexed { index, option ->
                val count = poll.counts.getOrElse(index) { 0 }
                val selected = if (poll.multi) index in pendingSelection else index in poll.myVotes
                val clickable = !poll.closed && !voting
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (clickable) {
                                Modifier.clickable {
                                    if (!poll.multi) {
                                        onVote(listOf(index))
                                    } else {
                                        val next = if (index in pendingSelection) {
                                            pendingSelection - index
                                        } else {
                                            pendingSelection + index
                                        }
                                        // 服务端拒绝空投票；至少保留一个已选项。
                                        if (next.isNotEmpty()) {
                                            pendingSelection = next
                                            onVote(next.sorted())
                                        }
                                    }
                                }
                            } else {
                                Modifier
                            }
                        )
                        .semantics { this.selected = selected }
                        .heightIn(min = MaodouDesign.Size.minTouchTarget),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GroupPlayPercentBar(
                        label = option,
                        count = count,
                        total = poll.totalVoters,
                        selected = selected
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    pluralStringResource(R.plurals.group_play_voters_count, poll.totalVoters, poll.totalVoters),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (poll.closed) {
                    Text(
                        stringResource(R.string.group_play_ended_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else if (voting) {
                    CircularProgressIndicator(modifier = Modifier.size(MaodouDesign.Size.iconSmall), strokeWidth = MaodouDesign.Stroke.actionIndicator)
                }
            }
        }
    }
}
