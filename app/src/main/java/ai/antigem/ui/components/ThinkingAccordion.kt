package ai.antigem.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import ai.antigem.i18n.L
import ai.antigem.ui.chat.AgentTimelineHeader

@Composable
fun ThinkingAccordion(
    thoughtText: String,
    durationMs: Long?,
    isStreaming: Boolean,
    modifier: Modifier = Modifier
) {
    var isExpanded by remember { mutableStateOf(isStreaming) }
    var hasUserManuallyToggled by remember { mutableStateOf(false) }

    // Auto-expand while actively streaming thoughts if user hasn't manually toggled
    LaunchedEffect(isStreaming) {
        if (isStreaming && !hasUserManuallyToggled) {
            isExpanded = true
        }
    }

    val previewText = remember(thoughtText) {
        thoughtText.trim()
            .lines()
            .map { it.trim().removePrefix("#").removePrefix("*").removePrefix("-").trim() }
            .firstOrNull { it.isNotBlank() } ?: ""
    }

    val title = if (isStreaming) {
        L.components.thinkingAccordion.thinking
    } else if (durationMs != null && durationMs > 0) {
        L.components.thinkingAccordion.thoughtForFormatduration(formatDuration(durationMs))
    } else {
        L.components.thinkingAccordion.thinkingProcess
    }

    AgentTimelineHeader(
        isLive = isStreaming,
        hasError = false,
        isExpanded = isExpanded,
        stateLabel = if (isExpanded) L.components.a11y.expanded else L.components.a11y.collapsed,
        clickLabel = if (isExpanded) L.common.collapse else L.common.expand,
        onToggle = {
            hasUserManuallyToggled = true
            isExpanded = !isExpanded
        },
        leadingLabel = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (isStreaming) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        latestStepPreview = if (!isExpanded) previewText else "",
        modifier = modifier
    ) {
        Text(
            text = thoughtText,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
            modifier = Modifier.fillMaxWidth()
        )
    }
}
