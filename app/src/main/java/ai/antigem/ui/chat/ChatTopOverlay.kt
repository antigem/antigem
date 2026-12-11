package ai.antigem.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import ai.antigem.theme.isAppInDarkTheme
import ai.antigem.theme.spacing

/**
 * Floating Liquid Glass top chrome for the active chat screen.
 *
 * Replaces the opaque 52dp TopAppBar + 1px hairline divider with a subtle ambient
 * top-edge wash derived from the active theme accent and floating circular glass
 * controls flanking a borderless title / project cluster.
 */
@Composable
fun ChatTopOverlay(
    navigationButton: @Composable () -> Unit,
    titleContent: @Composable RowScope.() -> Unit,
    trailingActions: @Composable RowScope.() -> Unit,
    modifier: Modifier = Modifier,
    ambientTint: Color = MaterialTheme.colorScheme.primary
) {
    val isDark = isAppInDarkTheme()
    val scheme = MaterialTheme.colorScheme
    val spacing = MaterialTheme.spacing

    val topWash = if (isDark) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to ambientTint.copy(alpha = 0.14f),
                0.55f to scheme.background.copy(alpha = 0.72f),
                1.0f to Color.Transparent
            )
        )
    } else {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to scheme.background.copy(alpha = 0.92f),
                0.65f to scheme.background.copy(alpha = 0.65f),
                1.0f to Color.Transparent
            )
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(topWash)
            .statusBarsPadding()
            .padding(horizontal = spacing.md, vertical = spacing.xs)
            .height(spacing.floatingTopBarHeight),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            navigationButton()
            Spacer(modifier = Modifier.width(spacing.sm))
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                content = titleContent
            )
            trailingActions()
        }
    }
}
