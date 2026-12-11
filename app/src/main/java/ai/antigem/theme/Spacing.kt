package ai.antigem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Standardized 4dp-grid spacing scale for AntiGem.
 * Eliminates arbitrary dp literals across composables and enforces 48dp minimum touch targets.
 */
@Immutable
data class AntiGemSpacing(
    val xxs: Dp = 2.dp,
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    /** Material 3 minimum interactive touch target size. */
    val touchMin: Dp = 48.dp,
    /** Floating top chrome visual height (excluding status bar inset). */
    val floatingTopBarHeight: Dp = 56.dp,
    /** Standard horizontal screen gutter. */
    val screenHorizontal: Dp = 16.dp
)

val LocalSpacing = staticCompositionLocalOf { AntiGemSpacing() }

val MaterialTheme.spacing: AntiGemSpacing
    @Composable
    @ReadOnlyComposable
    get() = LocalSpacing.current
