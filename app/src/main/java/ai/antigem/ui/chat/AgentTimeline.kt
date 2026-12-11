package ai.antigem.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ai.antigem.theme.AppColors
import ai.antigem.theme.spacing

/**
 * Unified borderless Agent Activity Timeline rail.
 *
 * Replaces boxed 1dp-bordered step pills and disconnected thinking accordions with one
 * cohesive vertical hairline timeline:
 *   • Status glyph + single-line header ("Thinking it through >" or "Worked 14s · 4 tool calls >")
 *   • Optional 1dp vertical hairline rail with muted completed steps and crisp active step
 *   • Zero boxed Surface borders, >= 48dp accessible tap height, spring content sizing
 */
@Composable
fun AgentTimelineHeader(
    isLive: Boolean,
    hasError: Boolean,
    isExpanded: Boolean,
    stateLabel: String,
    clickLabel: String,
    onToggle: () -> Unit,
    leadingLabel: @Composable () -> Unit,
    summaryCounts: AnnotatedString? = null,
    latestStepPreview: String = "",
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    expandedContent: (@Composable () -> Unit)? = null
) {
    val spacing = MaterialTheme.spacing
    val scheme = MaterialTheme.colorScheme
    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 90f else 0f,
        animationSpec = tween(durationMillis = 180),
        label = "agent_timeline_chevron"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
            )
            .padding(vertical = spacing.xs)
    ) {
        // Borderless header row with guaranteed 48dp accessible touch height
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = spacing.touchMin)
                .clip(MaterialTheme.shapes.small)
                .clickable(
                    onClickLabel = clickLabel,
                    role = Role.Button,
                    onClick = onToggle
                )
                .semantics { stateDescription = stateLabel }
                .padding(horizontal = spacing.xs, vertical = spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Leading status indicator aligned with the vertical rail below
            Box(
                modifier = Modifier.size(18.dp),
                contentAlignment = Alignment.Center
            ) {
                when {
                    isLive -> Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                    hasError -> Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = AppColors.danger,
                        modifier = Modifier.size(15.dp)
                    )
                    else -> Icon(
                        imageVector = Icons.Default.DoneAll,
                        contentDescription = null,
                        tint = AppColors.success,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(spacing.sm))

            Row(
                modifier = Modifier.weight(1f, fill = false),
                verticalAlignment = Alignment.CenterVertically
            ) {
                leadingLabel()
                if (summaryCounts != null && summaryCounts.isNotEmpty()) {
                    Text(
                        text = summaryCounts,
                        style = MaterialTheme.typography.titleSmall,
                        color = scheme.onSurface.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
            }

            Spacer(modifier = Modifier.width(spacing.xs))

            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = scheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier
                    .size(18.dp)
                    .rotate(chevronRotation)
            )
        }

        // Compact live/latest step preview anchored to the vertical hairline rail when collapsed
        if (!isExpanded && latestStepPreview.isNotBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .padding(start = 12.dp, end = spacing.sm, bottom = spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(scheme.onSurface.copy(alpha = 0.14f))
                )
                Spacer(modifier = Modifier.width(spacing.md))
                Icon(
                    imageVector = Icons.Outlined.Terminal,
                    contentDescription = null,
                    tint = if (isLive) scheme.onSurface.copy(alpha = 0.85f) else scheme.onSurfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(spacing.sm))
                Text(
                    text = latestStepPreview,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isLive) scheme.onSurface.copy(alpha = 0.88f) else scheme.onSurfaceVariant.copy(alpha = 0.65f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Expandable vertical rail body (for thought prose or nested steps)
        if (expandedContent != null) {
            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically() + fadeIn(tween(150)),
                exit = shrinkVertically() + fadeOut(tween(120))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .padding(start = 12.dp, end = spacing.xs, top = spacing.xxs, bottom = spacing.sm)
                ) {
                    Box(
                        modifier = Modifier
                            .width(1.5.dp)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(
                                if (isLive) accentColor.copy(alpha = 0.45f)
                                else scheme.onSurface.copy(alpha = 0.14f)
                            )
                    )
                    Spacer(modifier = Modifier.width(spacing.md))
                    Column(modifier = Modifier.weight(1f)) {
                        expandedContent()
                    }
                }
            }
        }
    }
}
