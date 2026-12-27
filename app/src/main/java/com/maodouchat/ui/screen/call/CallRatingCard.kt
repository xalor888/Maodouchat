package com.maodouchat.ui.screen.call

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.maodouchat.R
import com.maodouchat.call.CallRatingIssue
import com.maodouchat.call.CallRatingPolicy
import com.maodouchat.call.CallRatingRecord
import com.maodouchat.domain.calls.CallState
import com.maodouchat.ui.theme.MaodouDesign
import com.maodouchat.util.CallRatingPreferences
import kotlinx.coroutines.delay

internal const val CallRatingCardTestTag = "callRatingCard"
internal const val CallRatingStarTestTagPrefix = "callRatingStar_"
internal const val CallRatingIssueTestTagPrefix = "callRatingIssue_"
internal const val CallRatingSubmitTestTag = "callRatingSubmit"
internal const val CallRatingSkipTestTag = "callRatingSkip"
internal const val CallRatingSavedTestTag = "callRatingSaved"

private val RatingCardBackground = Color.White.copy(alpha = 0.10f)
private val RatingCardBorder = Color.White.copy(alpha = 0.14f)
private val RatingStarActive = Color(0xFFFFC107)
private val RatingStarInactive = Color.White.copy(alpha = 0.45f)
private val RatingChipActiveBackground = Color.White.copy(alpha = 0.22f)
private val RatingChipInactiveBackground = Color.White.copy(alpha = 0.08f)

@Stable
internal class CallRatingSession internal constructor(
    val showRating: Boolean,
    val submitted: Boolean,
    val displayDuration: String,
    val shouldStayOnHangUp: () -> Boolean,
    val onInteract: () -> Unit,
    val onSubmit: (stars: Int, issues: List<String>) -> Unit,
    val onSkip: () -> Unit,
)

@Composable
internal fun rememberCallRatingSession(
    callState: CallState,
    duration: String,
    errorMessage: String?,
    isVideo: Boolean,
    liveCallId: String,
    peerId: String,
    peerName: String,
    onExit: () -> Unit,
): CallRatingSession {
    val context = LocalContext.current
    val currentOnExit by rememberUpdatedState(onExit)
    var lastCallId by rememberSaveable { mutableStateOf("") }
    var lastConnectedDuration by rememberSaveable { mutableStateOf("00:00") }
    var endedAtMs by rememberSaveable { mutableLongStateOf(0L) }
    var interacted by rememberSaveable { mutableStateOf(false) }
    var submitted by rememberSaveable { mutableStateOf(false) }
    var dismissed by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(callState, duration, liveCallId) {
        if (liveCallId.isNotBlank()) {
            lastCallId = liveCallId
        }
        when (callState) {
            CallState.CALLING, CallState.RINGING -> {
                lastConnectedDuration = "00:00"
                endedAtMs = 0L
                interacted = false
                submitted = false
                dismissed = false
            }
            CallState.CONNECTED -> {
                if (CallRatingPolicy.parseDurationSeconds(duration) > 0) {
                    lastConnectedDuration = duration
                }
            }
            CallState.DISCONNECTED -> {
                if (endedAtMs == 0L) {
                    endedAtMs = System.currentTimeMillis()
                }
            }
            CallState.IDLE -> Unit
        }
    }

    val showRating = !dismissed &&
        CallRatingPolicy.shouldPrompt(callState, lastConnectedDuration, errorMessage)
    val displayDuration = if (
        callState == CallState.DISCONNECTED &&
        CallRatingPolicy.parseDurationSeconds(lastConnectedDuration) > 0
    ) {
        lastConnectedDuration
    } else {
        duration
    }

    LaunchedEffect(callState, showRating, interacted, submitted) {
        if (callState != CallState.DISCONNECTED) return@LaunchedEffect
        val delayMs = CallRatingPolicy.autoDismissDelayMs(
            showRating = showRating,
            interacted = interacted,
            submitted = submitted,
        ) ?: return@LaunchedEffect
        delay(delayMs)
        currentOnExit()
    }

    return remember(
        context,
        callState,
        duration,
        errorMessage,
        isVideo,
        lastCallId,
        lastConnectedDuration,
        endedAtMs,
        peerId,
        peerName,
        showRating,
        submitted,
        displayDuration,
    ) {
        CallRatingSession(
            showRating = showRating,
            submitted = submitted,
            displayDuration = displayDuration,
            shouldStayOnHangUp = {
                CallRatingPolicy.shouldStayForRatingOnHangUp(callState, duration, errorMessage)
            },
            onInteract = {
                if (!submitted) {
                    interacted = true
                }
            },
            onSubmit = { stars, issues ->
                val resolvedEndedAt = if (endedAtMs > 0L) endedAtMs else System.currentTimeMillis()
                val record = CallRatingRecord(
                    key = CallRatingPolicy.resolveKey(lastCallId, peerId, resolvedEndedAt),
                    peerId = peerId,
                    peerName = peerName,
                    isVideo = isVideo,
                    stars = stars,
                    issues = issues,
                    durationSeconds = CallRatingPolicy.parseDurationSeconds(lastConnectedDuration),
                    ratedAt = resolvedEndedAt,
                )
                if (CallRatingPreferences.save(context, record)) {
                    interacted = true
                    submitted = true
                }
            },
            onSkip = {
                dismissed = true
                currentOnExit()
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CallRatingCard(
    isVideo: Boolean,
    submitted: Boolean,
    onInteract: () -> Unit,
    onSubmit: (stars: Int, issues: List<String>) -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedStars by rememberSaveable { mutableIntStateOf(0) }
    var selectedIssuesRaw by rememberSaveable { mutableStateOf("") }
    val selectedIssues = remember(selectedIssuesRaw) {
        selectedIssuesRaw.split(',').filter(String::isNotEmpty)
    }
    val issues = remember(isVideo) { CallRatingPolicy.availableIssues(isVideo) }
    val cardShape = RoundedCornerShape(MaodouDesign.Radius.lg)

    Box(
        modifier = modifier
            .widthIn(max = MaodouDesign.Size.callRatingCardWidth)
            .fillMaxWidth()
            .padding(horizontal = MaodouDesign.Spacing.lg)
            .clip(cardShape)
            .background(RatingCardBackground)
            .border(MaodouDesign.Stroke.hairlineBorder, RatingCardBorder, cardShape)
            .padding(horizontal = MaodouDesign.Spacing.lg, vertical = MaodouDesign.Spacing.md)
            .testTag(CallRatingCardTestTag),
        contentAlignment = Alignment.Center,
    ) {
        if (submitted) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.testTag(CallRatingSavedTestTag),
            ) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = RatingStarActive,
                    modifier = Modifier.size(MaodouDesign.Size.iconCompact),
                )
                Spacer(modifier = Modifier.width(MaodouDesign.Spacing.sm))
                Text(
                    text = stringResource(R.string.call_rating_saved),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = Color.White,
                )
            }
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.call_rating_title),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                Text(
                    text = stringResource(R.string.call_rating_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.68f),
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.sm))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (star in CallRatingPolicy.MIN_STARS..CallRatingPolicy.MAX_STARS) {
                        val isFilled = star <= selectedStars
                        val starDescription = pluralStringResource(R.plurals.call_rating_star_cd, star, star)
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(MaodouDesign.Size.minTouchTarget)
                                .clip(RoundedCornerShape(MaodouDesign.Radius.pill))
                                .clickable(role = Role.Button) {
                                    selectedStars = star
                                    if (star == CallRatingPolicy.MAX_STARS) {
                                        selectedIssuesRaw = ""
                                    }
                                    onInteract()
                                }
                                .semantics {
                                    contentDescription = starDescription
                                    selected = isFilled
                                }
                                .testTag("$CallRatingStarTestTagPrefix$star"),
                        ) {
                            Icon(
                                imageVector = if (isFilled) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                contentDescription = null,
                                tint = if (isFilled) RatingStarActive else RatingStarInactive,
                                modifier = Modifier.size(MaodouDesign.Size.iconWide),
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = selectedStars in CallRatingPolicy.MIN_STARS until CallRatingPolicy.MAX_STARS,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                        Text(
                            text = stringResource(R.string.call_rating_issue_prompt),
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White.copy(alpha = 0.72f),
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(
                                MaodouDesign.Spacing.xs,
                                Alignment.CenterHorizontally,
                            ),
                            verticalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.xxs),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            issues.forEach { issue ->
                                val isSelected = issue.key in selectedIssues
                                val label = stringResource(callRatingIssueLabelRes(issue))
                                val pillShape = RoundedCornerShape(MaodouDesign.Radius.pill)
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .heightIn(min = MaodouDesign.Size.minTouchTarget)
                                        .clickable(role = Role.Checkbox) {
                                            val updated = if (isSelected) {
                                                selectedIssues.filterNot { it == issue.key }
                                            } else {
                                                selectedIssues + issue.key
                                            }
                                            selectedIssuesRaw = updated.joinToString(",")
                                            onInteract()
                                        }
                                        .semantics { selected = isSelected }
                                        .testTag("$CallRatingIssueTestTagPrefix${issue.key}"),
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isSelected) Color.White else Color.White.copy(alpha = 0.78f),
                                        modifier = Modifier
                                            .clip(pillShape)
                                            .background(
                                                if (isSelected) RatingChipActiveBackground
                                                else RatingChipInactiveBackground,
                                            )
                                            .border(
                                                width = MaodouDesign.Stroke.hairlineBorder,
                                                color = if (isSelected) RatingStarActive.copy(alpha = 0.7f)
                                                else RatingCardBorder,
                                                shape = pillShape,
                                            )
                                            .padding(
                                                horizontal = MaodouDesign.Spacing.md,
                                                vertical = MaodouDesign.Spacing.tight,
                                            ),
                                    )
                                }
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = selectedStars == CallRatingPolicy.MAX_STARS,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    Text(
                        text = stringResource(R.string.call_rating_praise),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.80f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = MaodouDesign.Spacing.xs),
                    )
                }

                Spacer(modifier = Modifier.height(MaodouDesign.Spacing.xs))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(MaodouDesign.Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onSkip,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = Color.White.copy(alpha = 0.72f),
                        ),
                        modifier = Modifier
                            .heightIn(min = MaodouDesign.Size.minTouchTarget)
                            .testTag(CallRatingSkipTestTag),
                    ) {
                        Text(stringResource(R.string.call_rating_skip))
                    }
                    if (selectedStars in CallRatingPolicy.MIN_STARS..CallRatingPolicy.MAX_STARS) {
                        TextButton(
                            onClick = {
                                val sanitized = CallRatingPolicy.sanitizeIssues(
                                    rawKeys = selectedIssues,
                                    stars = selectedStars,
                                    isVideo = isVideo,
                                )
                                onSubmit(selectedStars, sanitized)
                            },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = RatingStarActive,
                            ),
                            modifier = Modifier
                                .heightIn(min = MaodouDesign.Size.minTouchTarget)
                                .testTag(CallRatingSubmitTestTag),
                        ) {
                            Text(
                                text = stringResource(R.string.call_rating_submit),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun callRatingIssueLabelRes(issue: CallRatingIssue): Int = when (issue) {
    CallRatingIssue.AUDIO -> R.string.call_rating_issue_audio
    CallRatingIssue.ECHO -> R.string.call_rating_issue_echo
    CallRatingIssue.VIDEO -> R.string.call_rating_issue_video
    CallRatingIssue.NETWORK -> R.string.call_rating_issue_network
}
