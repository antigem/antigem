package ai.antigem.ui.components

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ai.antigem.theme.AntiGemShapes
import ai.antigem.theme.isAppInDarkTheme
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow

/**
 * Legacy tier enum retained for settings compatibility alongside fine-grained optical sliders.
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

/**
 * Reactive Liquid Glass optical settings (applies across ALL themes in AntiGem).
 * Defaults tuned for crystal-clear refraction + zero-lag 60/90fps fluidity:
 * - Blur: 6 dp
 * - Saturation: 100% (1.0f)
 * - Refraction: 10 dp
 * - Surface Tint: 12% (0.12f)
 */
object GlassPreferences {
    private const val PREFS_NAME = "app_themes"
    private const val KEY_GLASS_TIER = "liquid_glass_tier"
    private const val KEY_ENABLED = "liquid_glass_enabled"
    private const val KEY_BLUR_DP = "liquid_glass_blur_dp"
    private const val KEY_SATURATION = "liquid_glass_saturation"
    private const val KEY_REFRACTION_DP = "liquid_glass_refraction_dp"
    private const val KEY_TINT_ALPHA = "liquid_glass_tint_alpha"
    private const val KEY_PURE_BLACK = "liquid_glass_pure_black"

    private var prefs: SharedPreferences? = null

    var tier by mutableStateOf(GlassTier.AUTO)
        private set
    var enabled by mutableStateOf(true)
        private set
    var blurDp by mutableFloatStateOf(6f)
        private set
    var saturation by mutableFloatStateOf(1.0f)
        private set
    var refractionDp by mutableFloatStateOf(10f)
        private set
    var tintAlpha by mutableFloatStateOf(0.12f)
        private set
    var pureBlackMode by mutableStateOf(false)
        private set

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = p
        tier = GlassTier.fromPref(p.getString(KEY_GLASS_TIER, null))
        enabled = p.getBoolean(KEY_ENABLED, tier != GlassTier.REDUCED)
        blurDp = p.getFloat(KEY_BLUR_DP, 6f).coerceIn(0f, 20f)
        saturation = p.getFloat(KEY_SATURATION, 1.0f).coerceIn(0.5f, 1.8f)
        refractionDp = p.getFloat(KEY_REFRACTION_DP, 10f).coerceIn(0f, 24f)
        tintAlpha = p.getFloat(KEY_TINT_ALPHA, 0.12f).coerceIn(0.04f, 0.45f)
        pureBlackMode = p.getBoolean(KEY_PURE_BLACK, false)
    }

    fun updateTier(newTier: GlassTier) {
        tier = newTier
        enabled = newTier != GlassTier.REDUCED
        prefs?.edit()
            ?.putString(KEY_GLASS_TIER, newTier.prefValue)
            ?.putBoolean(KEY_ENABLED, enabled)
            ?.apply()
    }

    fun updateEnabled(value: Boolean) {
        enabled = value
        tier = if (value) GlassTier.FULL else GlassTier.REDUCED
        prefs?.edit()
            ?.putBoolean(KEY_ENABLED, value)
            ?.putString(KEY_GLASS_TIER, tier.prefValue)
            ?.apply()
    }

    fun updateBlurDp(value: Float) {
        val clamped = value.coerceIn(0f, 20f)
        blurDp = clamped
        prefs?.edit()?.putFloat(KEY_BLUR_DP, clamped)?.apply()
    }

    fun updateSaturation(value: Float) {
        val clamped = value.coerceIn(0.5f, 1.8f)
        saturation = clamped
        prefs?.edit()?.putFloat(KEY_SATURATION, clamped)?.apply()
    }

    fun updateRefractionDp(value: Float) {
        val clamped = value.coerceIn(0f, 24f)
        refractionDp = clamped
        prefs?.edit()?.putFloat(KEY_REFRACTION_DP, clamped)?.apply()
    }

    fun updateTintAlpha(value: Float) {
        val clamped = value.coerceIn(0.04f, 0.45f)
        tintAlpha = clamped
        prefs?.edit()?.putFloat(KEY_TINT_ALPHA, clamped)?.apply()
    }

    fun updatePureBlackMode(value: Boolean) {
        pureBlackMode = value
        prefs?.edit()?.putBoolean(KEY_PURE_BLACK, value)?.apply()
    }

    fun resetOpticalDefaults() {
        updateEnabled(true)
        updateBlurDp(6f)
        updateSaturation(1.0f)
        updateRefractionDp(10f)
        updateTintAlpha(0.12f)
    }

    fun shouldUseFullGlass(context: Context): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && enabled
    }
}

/** Provides the active screen's live [Backdrop] so floating glass surfaces refract real scrolling content behind them. */
val LocalBackdrop = compositionLocalOf<Backdrop?> { null }

/** Whether hardware AGSL Liquid Glass refraction is active on this device (API 33+ and enabled). */
val LocalFullGlassEnabled = staticCompositionLocalOf { false }

/**
 * Applies true single-pass AGSL Liquid Glass (`io.github.kyant0:backdrop`) to any floating surface.
 *
 * On Android 13+ (API 33+) when [GlassPreferences.enabled] is true and a [Backdrop] is provided,
 * this refracts live pixels behind the surface with user-tunable blur, saturation, lens refraction,
 * chromatic aberration, ambient rim highlight, and sheer surface tint.
 *
 * On API 24–32 or when disabled, falls back to a crisp zero-allocation frosted optical glass finish.
 */
@Composable
fun Modifier.liquidGlass(
    shape: CornerBasedShape = AntiGemShapes.large,
    backdrop: Backdrop? = null,
    tintColor: Color? = null,
    clear: Boolean = false,
    elevated: Boolean = true
): Modifier {
    val activeBackdrop = backdrop ?: LocalBackdrop.current
    val useRealRefraction = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        GlassPreferences.enabled &&
        activeBackdrop != null

    val isDark = isAppInDarkTheme()
    val scheme = MaterialTheme.colorScheme

    val blurDpVal = GlassPreferences.blurDp
    val satVal = GlassPreferences.saturation
    val refractDpVal = GlassPreferences.refractionDp
    val tintAlphaVal = GlassPreferences.tintAlpha

    val specularTop = remember(isDark, scheme.primary) {
        if (isDark) lerp(Color.White, scheme.primary, 0.12f).copy(alpha = 0.28f)
        else Color.White.copy(alpha = 0.94f)
    }
    val specularBottom = remember(isDark, scheme.onSurface) {
        if (isDark) Color.White.copy(alpha = 0.08f)
        else scheme.onSurface.copy(alpha = 0.12f)
    }
    val borderBrush = remember(specularTop, specularBottom) {
        Brush.verticalGradient(listOf(specularTop, specularBottom))
    }

    if (useRealRefraction) {
        val surfaceTint = remember(tintColor, isDark, scheme.surface, scheme.surfaceContainerHigh, tintAlphaVal, clear) {
            if (tintColor != null) {
                tintColor.copy(alpha = if (clear) (tintAlphaVal * 0.75f) else tintAlphaVal)
            } else if (isDark) {
                val base = if (GlassPreferences.pureBlackMode) Color(0xFF0A0A0D) else scheme.surfaceContainerHigh
                base.copy(alpha = if (clear) (tintAlphaVal * 0.7f).coerceAtLeast(0.04f) else tintAlphaVal)
            } else {
                // Light themes need a slightly higher white veil so dark text stays WCAG-readable over colorful backdrops
                Color.White.copy(alpha = (tintAlphaVal + if (clear) 0.18f else 0.28f).coerceIn(0.22f, 0.72f))
            }
        }
        return this
            .drawBackdrop(
                backdrop = activeBackdrop!!,
                shape = { shape },
                effects = {
                    vibrancy()
                    if (kotlin.math.abs(satVal - 1.0f) > 0.02f) {
                        colorControls(saturation = satVal)
                    }
                    if (blurDpVal > 0.25f) {
                        blur(blurDpVal.dp.toPx())
                    }
                    if (refractDpVal > 0.25f) {
                        val hPx = refractDpVal.dp.toPx()
                        lens(
                            refractionHeight = hPx,
                            refractionAmount = hPx * 2.2f,
                            depthEffect = true,
                            chromaticAberration = true
                        )
                    }
                },
                highlight = { Highlight.Ambient },
                shadow = if (elevated) {
                    { Shadow(radius = if (isDark) 10.dp else 12.dp, color = Color.Black.copy(alpha = if (isDark) 0.35f else 0.12f)) }
                } else null,
                onDrawSurface = { drawRect(surfaceTint) }
            )
            .border(BorderStroke(0.85.dp, borderBrush), shape)
    }

    // Zero-lag optical fallback (API 24-32 or Liquid Glass toggled off)
    val shadowMod = if (elevated) {
        Modifier.shadow(
            elevation = if (isDark) 8.dp else 10.dp,
            shape = shape,
            ambientColor = if (isDark) Color.Black.copy(alpha = 0.45f) else scheme.primary.copy(alpha = 0.10f),
            spotColor = if (isDark) Color.Black.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.14f)
        )
    } else Modifier

    val baseFill = tintColor ?: if (isDark) {
        if (GlassPreferences.pureBlackMode) Color(0xFF0E1015)
        else lerp(scheme.surfaceContainerHigh, scheme.primary, 0.05f)
    } else {
        lerp(scheme.surfaceContainerLowest, Color.White, 0.5f)
    }
    val topAlpha = if (clear) (if (isDark) 0.62f else 0.76f) else (if (isDark) 0.80f else 0.88f)
    val botAlpha = if (clear) (if (isDark) 0.54f else 0.70f) else (if (isDark) 0.74f else 0.84f)
    val fillBrush = remember(baseFill, isDark, topAlpha, botAlpha) {
        Brush.verticalGradient(
            listOf(
                if (isDark) lerp(baseFill, Color.White, 0.07f).copy(alpha = topAlpha) else Color.White.copy(alpha = topAlpha),
                baseFill.copy(alpha = botAlpha)
            )
        )
    }

    return this
        .then(shadowMod)
        .clip(shape)
        .background(fillBrush, shape)
        .border(BorderStroke(0.85.dp, borderBrush), shape)
}

/**
 * Subtle frosted glass card modifier for elevated containers (welcome chips, message bubbles,
 * settings squircle icon badges, and hero cards) that harmonizes with every AntiGem theme.
 */
@Composable
fun Modifier.glassCard(
    shape: CornerBasedShape = AntiGemShapes.large,
    accentGlow: Color? = null,
    elevated: Boolean = false
): Modifier {
    val isDark = isAppInDarkTheme()
    val scheme = MaterialTheme.colorScheme
    val tint = accentGlow ?: scheme.primary

    val fillBrush = remember(isDark, scheme.surfaceContainer, scheme.surfaceContainerHigh, tint, GlassPreferences.pureBlackMode) {
        if (isDark) {
            val base = if (GlassPreferences.pureBlackMode) Color(0xFF101218) else scheme.surfaceContainerHigh
            val low = if (GlassPreferences.pureBlackMode) Color(0xFF0A0B0F) else scheme.surfaceContainer
            Brush.verticalGradient(
                colors = listOf(
                    lerp(base, tint, 0.09f).copy(alpha = 0.78f),
                    low.copy(alpha = 0.68f)
                )
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.90f),
                    lerp(scheme.surfaceContainerLowest, tint, 0.04f).copy(alpha = 0.80f)
                )
            )
        }
    }
    val rimBrush = remember(isDark, tint, scheme.onSurface) {
        if (isDark) {
            Brush.verticalGradient(
                colors = listOf(
                    lerp(Color.White, tint, 0.18f).copy(alpha = 0.24f),
                    scheme.onSurface.copy(alpha = 0.08f)
                )
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.96f),
                    scheme.onSurface.copy(alpha = 0.11f)
                )
            )
        }
    }
    val shadowMod = if (elevated) {
        Modifier.shadow(
            elevation = if (isDark) 6.dp else 8.dp,
            shape = shape,
            ambientColor = if (isDark) Color.Black.copy(alpha = 0.35f) else tint.copy(alpha = 0.08f),
            spotColor = if (isDark) Color.Black.copy(alpha = 0.45f) else Color.Black.copy(alpha = 0.10f)
        )
    } else Modifier

    return this
        .then(shadowMod)
        .clip(shape)
        .background(fillBrush, shape)
        .border(BorderStroke(0.85.dp, rimBrush), shape)
}

/**
 * Floating circular Liquid Glass icon button with elastic spring press scale.
 */
@Composable
fun GlassCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 20.dp,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    containerTint: Color? = null,
    backdrop: Backdrop? = null
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "glassBtnScale"
    )
    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .size(size)
            .liquidGlass(
                shape = CircleShape,
                backdrop = backdrop,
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
    backdrop: Backdrop? = null,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier.liquidGlass(
            shape = shape,
            backdrop = backdrop,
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
    val gradient = remember(baseColor) {
        Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to Color.Transparent,
                0.55f to baseColor.copy(alpha = 0.65f),
                1.0f to baseColor.copy(alpha = 0.94f)
            )
        )
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(gradient)
    )
}
