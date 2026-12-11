package ai.antigem.ui.components

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ai.antigem.theme.AntiGemShapes
import ai.antigem.theme.isAppInDarkTheme
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.glass.ContinuousRoundedCornerShape
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.glass.material3.material3

/**
 * User-selectable Liquid Glass rendering policy.
 *
 * - [AUTO]: Full Haze 2.2 refraction + blur on Android 12+ (API 31+) non-low-RAM devices;
 *   zero-allocation translucent scrim + specular rim fallback on older or low-RAM hardware.
 * - [FULL]: Force Haze 2.2 refraction + blur whenever API >= 31.
 * - [REDUCED]: Always use the zero-allocation translucent scrim + hairline rim (battery saver / reduced transparency).
 */
enum class GlassTier(val prefValue: String) {
    AUTO("auto"),
    FULL("full"),
    REDUCED("reduced");

    companion object {
        fun fromPref(value: String?): GlassTier =
            entries.firstOrNull { it.prefValue == value } ?: AUTO
    }
}

object GlassPreferences {
    private const val PREFS_NAME = "app_themes"
    private const val KEY_GLASS_TIER = "liquid_glass_tier"
    private var prefs: SharedPreferences? = null

    var tier by mutableStateOf(GlassTier.AUTO)
        private set

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = p
        tier = GlassTier.fromPref(p.getString(KEY_GLASS_TIER, null))
    }

    fun updateTier(newTier: GlassTier) {
        tier = newTier
        prefs?.edit()?.putString(KEY_GLASS_TIER, newTier.prefValue)?.apply()
    }

    fun shouldUseFullGlass(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return when (tier) {
            GlassTier.REDUCED -> false
            GlassTier.FULL -> true
            GlassTier.AUTO -> {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                am?.isLowRamDevice != true
            }
        }
    }
}

/** Provides the active screen's [HazeState] so floating glass surfaces sample the scrolling backdrop behind them. */
val LocalHazeState = compositionLocalOf<HazeState?> { null }

/** Whether full Haze 2.2 refraction/blur is active for the current device and user preference. */
val LocalFullGlassEnabled = staticCompositionLocalOf { false }

/**
 * Applies AntiGem's refractive Liquid Glass surface to any floating chrome (top buttons,
 * floating composer capsule, bottom FABs, and quick panels).
 *
 * On Android 12+ with [LocalFullGlassEnabled] and a non-null [hazeState], this uses Haze 2.2's
 * refraction-driven `hazeGlass` with continuous corners and restrained frosting so content behind
 * the glass refracts cleanly rather than turning into muddy gray blur. On API 24–30, low-RAM
 * devices, or Reduced mode, it draws a zero-allocation tinted surface with a subtle specular rim.
 */
fun Modifier.liquidGlass(
    shape: CornerBasedShape = AntiGemShapes.large,
    hazeState: HazeState? = null,
    tintColor: Color? = null,
    clear: Boolean = false
): Modifier = composed {
    val activeHaze = hazeState ?: LocalHazeState.current
    val useFullGlass = LocalFullGlassEnabled.current && activeHaze != null
    val isDark = isAppInDarkTheme()
    val scheme = MaterialTheme.colorScheme

    val resolvedTint = tintColor ?: if (isDark) {
        scheme.surfaceContainerHigh.copy(alpha = if (clear) 0.42f else 0.56f)
    } else {
        scheme.surface.copy(alpha = if (clear) 0.54f else 0.72f)
    }
    val rimColor = if (isDark) {
        Color.White.copy(alpha = 0.14f)
    } else {
        Color.White.copy(alpha = 0.65f)
    }
    val outerHairline = scheme.onSurface.copy(alpha = if (isDark) 0.10f else 0.08f)

    if (useFullGlass) {
        val baseStyle = if (clear) GlassStyle.clear else GlassStyle.regular
        val themedStyle = baseStyle.material3(
            containerColor = scheme.surface,
            tint = resolvedTint
        )
        val glassStyle = remember(themedStyle, shape) {
            themedStyle.then {
                when (shape) {
                    is ContinuousRoundedCornerShape -> shape(shape)
                    is RoundedCornerShape -> shape(shape)
                    else -> Unit
                }
            }
        }
        this
            .clip(shape)
            .hazeGlass(
                input = HazeInput.Sources(activeHaze!!),
                style = glassStyle
            )
            .border(
                width = 0.75.dp,
                brush = Brush.verticalGradient(
                    colors = listOf(rimColor, outerHairline)
                ),
                shape = shape
            )
    } else {
        val fallbackFill = tintColor ?: if (isDark) {
            scheme.surfaceContainerHigh.copy(alpha = 0.90f)
        } else {
            scheme.surfaceContainerLowest.copy(alpha = 0.92f)
        }
        this
            .clip(shape)
            .background(fallbackFill, shape)
            .border(
                BorderStroke(
                    width = 0.75.dp,
                    brush = Brush.verticalGradient(
                        colors = listOf(rimColor, outerHairline)
                    )
                ),
                shape = shape
            )
    }
}

/**
 * Floating circular Liquid Glass icon button (guaranteed >= 48dp touch target).
 * Used for floating top bar menu/actions and the bottom-left Settings anchor in the Chats Hub.
 */
@Composable
fun GlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    iconSize: Dp = 20.dp,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    containerTint: Color? = null,
    hazeState: HazeState? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(size)
            .liquidGlass(
                shape = CircleShape,
                hazeState = hazeState,
                tintColor = containerTint
            )
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                role = Role.Button,
                onClick = onClick
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * Floating Liquid Glass pill container (for composer, floating CTAs, or status clusters).
 */
@Composable
fun GlassPill(
    modifier: Modifier = Modifier,
    shape: CornerBasedShape = AntiGemShapes.composerCapsule,
    tintColor: Color? = null,
    clear: Boolean = false,
    hazeState: HazeState? = null,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier.liquidGlass(
            shape = shape,
            hazeState = hazeState,
            tintColor = tintColor,
            clear = clear
        ),
        contentAlignment = contentAlignment,
        content = content
    )
}

/**
 * Soft vertical fade-out gradient placed behind floating bottom controls so scrolling lists
 * melt cleanly into the bottom edge without a hard HorizontalDivider slab.
 */
@Composable
fun GlassBottomFade(
    modifier: Modifier = Modifier,
    height: Dp = 88.dp,
    baseColor: Color = MaterialTheme.colorScheme.background
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        0.55f to baseColor.copy(alpha = 0.72f),
                        1.0f to baseColor.copy(alpha = 0.96f)
                    )
                )
            )
    )
}
