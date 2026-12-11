package ai.antigem.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import ai.antigem.theme.isAppInDarkTheme
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlin.math.roundToInt

/**
 * Tactile Liquid Glass toggle switch inspired by iOS 26 / Anifi 3.0:
 * smooth spring travel + a glowing translucent glass lens thumb that stretches slightly when pressed.
 */
@Composable
fun LiquidToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary
) {
    val isDark = isAppInDarkTheme()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val trackColor by animateColorAsState(
        targetValue = if (checked) accentColor else MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.16f else 0.18f),
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "liquidToggleTrack"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 24.dp else 3.dp,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
        label = "liquidToggleOffset"
    )
    val thumbWidth by animateDpAsState(
        targetValue = if (pressed) 33.dp else 29.dp,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "liquidToggleWidth"
    )

    Box(
        modifier = modifier
            .size(width = 56.dp, height = 30.dp)
            .clip(CircleShape)
            .background(trackColor, CircleShape)
            .border(
                width = 0.85.dp,
                color = if (checked) Color.White.copy(alpha = 0.25f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f),
                shape = CircleShape
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Switch
            ) { onCheckedChange(!checked) },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = if (pressed && checked) thumbOffset - 4.dp else thumbOffset)
                .size(width = thumbWidth, height = 24.dp)
                .shadow(
                    elevation = 4.dp,
                    shape = CircleShape,
                    ambientColor = Color.Black.copy(alpha = 0.35f),
                    spotColor = Color.Black.copy(alpha = 0.40f)
                )
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        if (pressed) {
                            listOf(Color.White.copy(alpha = 0.72f), Color.White.copy(alpha = 0.42f))
                        } else {
                            listOf(Color.White, Color(0xFFF1F5F9))
                        }
                    ),
                    CircleShape
                )
                .border(
                    width = 1.dp,
                    color = Color.White.copy(alpha = if (pressed) 0.95f else 0.65f),
                    shape = CircleShape
                )
        )
    }
}

/**
 * Tactile Liquid Glass horizontal slider with glowing accent fill track and an elongated
 * translucent glass capsule thumb that scales elastically while dragging.
 */
@Composable
fun LiquidSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary
) {
    val isDark = isAppInDarkTheme()
    val density = LocalDensity.current
    var trackWidthPx by remember { mutableIntStateOf(1) }
    var isDragging by remember { mutableStateOf(false) }

    val fraction = ((value - valueRange.start) / (valueRange.endInclusive - valueRange.start))
        .coerceIn(0f, 1f)
    val thumbScale by animateFloatAsState(
        targetValue = if (isDragging) 1.14f else 1.0f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium),
        label = "liquidSliderScale"
    )

    fun updateFromX(xPx: Float) {
        val f = (xPx / trackWidthPx.coerceAtLeast(1)).coerceIn(0f, 1f)
        onValueChange(valueRange.start + f * (valueRange.endInclusive - valueRange.start))
    }

    val thumbWidthDp = 38.dp
    val thumbHeightDp = 24.dp
    val thumbWidthPx = with(density) { thumbWidthDp.toPx() }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
            .onSizeChanged { trackWidthPx = it.width }
            .pointerInput(valueRange) {
                detectTapGestures { offset -> updateFromX(offset.x) }
            }
            .pointerInput(valueRange) {
                detectHorizontalDragGestures(
                    onDragStart = { isDragging = true },
                    onDragEnd = { isDragging = false },
                    onDragCancel = { isDragging = false },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        updateFromX(change.position.x)
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        // Track background
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.14f else 0.12f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .clip(CircleShape)
                    .background(
                        Brush.horizontalGradient(
                            listOf(accentColor.copy(alpha = 0.85f), accentColor)
                        )
                    )
            )
        }

        // Elastic Liquid Glass capsule thumb
        val maxOffsetPx = (trackWidthPx - thumbWidthPx).coerceAtLeast(0f)
        val thumbOffsetDp = with(density) { (fraction * maxOffsetPx).toDp() }
        Box(
            modifier = Modifier
                .offset(x = thumbOffsetDp)
                .graphicsLayer { scaleX = thumbScale; scaleY = thumbScale }
                .size(width = thumbWidthDp, height = thumbHeightDp)
                .shadow(
                    elevation = if (isDragging) 8.dp else 4.dp,
                    shape = CircleShape,
                    ambientColor = Color.Black.copy(alpha = 0.35f),
                    spotColor = Color.Black.copy(alpha = 0.45f)
                )
                .clip(CircleShape)
                .background(
                    Brush.verticalGradient(
                        if (isDragging) {
                            listOf(Color.White.copy(alpha = 0.62f), Color.White.copy(alpha = 0.34f))
                        } else {
                            listOf(Color.White, Color(0xFFF1F5F9))
                        }
                    ),
                    CircleShape
                )
                .border(
                    width = 1.dp,
                    color = Color.White.copy(alpha = if (isDragging) 0.95f else 0.72f),
                    shape = CircleShape
                )
        )
    }
}

/**
 * Floating Liquid Glass Settings Modal (inspired by Anifi 3.0):
 * Lets the user tune Use Liquid Glass, Pure Black Mode, Glass Blur (dp), Glass Saturation (%),
 * Glass Refraction (dp), and Glass Tint (%) with a live refracting preview bar at the top.
 */
@Composable
fun LiquidGlassSettingsSheet(
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val isDark = isAppInDarkTheme()
    val previewBackdrop = rememberLayerBackdrop()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .liquidGlass(shape = RoundedCornerShape(28.dp), elevated = true)
                .padding(horizontal = 22.dp, vertical = 20.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = scheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Liquid Glass",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onSurface
                    )
                }

                // Live AGSL Optical Preview Strip (colorful backdrop behind a real refracting glass pill)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(74.dp)
                        .clip(RoundedCornerShape(18.dp))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .layerBackdrop(previewBackdrop)
                            .background(
                                Brush.linearGradient(
                                    listOf(
                                        Color(0xFF2563EB),
                                        Color(0xFF9333EA),
                                        Color(0xFFEC4899),
                                        Color(0xFFF59E0B),
                                        Color(0xFF10B981)
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            repeat(5) { idx ->
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = if (idx % 2 == 0) 0.45f else 0.25f))
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 16.dp)
                            .fillMaxWidth()
                            .height(48.dp)
                            .liquidGlass(shape = CircleShape, backdrop = previewBackdrop, elevated = false),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Live Optical Preview",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isDark) Color.White else Color(0xFF0F172A)
                        )
                    }
                }

                // Master Toggle: Use Liquid Glass
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = "Use Liquid Glass",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface
                        )
                        Text(
                            text = "Real-time lens refraction across all themes",
                            fontSize = 11.5.sp,
                            color = scheme.onSurfaceVariant
                        )
                    }
                    LiquidToggle(
                        checked = GlassPreferences.enabled,
                        onCheckedChange = { GlassPreferences.updateEnabled(it) }
                    )
                }

                // Pure Black Mode Toggle (AMOLED)
                if (isDark) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Pure Black Canvas",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onSurface
                            )
                            Text(
                                text = "Deep OLED black behind dark glass surfaces",
                                fontSize = 11.5.sp,
                                color = scheme.onSurfaceVariant
                            )
                        }
                        LiquidToggle(
                            checked = GlassPreferences.pureBlackMode,
                            onCheckedChange = { GlassPreferences.updatePureBlackMode(it) }
                        )
                    }
                }

                // Glass Blur Slider
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Glass Blur",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface
                    )
                    Text(
                        text = "${GlassPreferences.blurDp.roundToInt()} dp blur",
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant
                    )
                    LiquidSlider(
                        value = GlassPreferences.blurDp,
                        onValueChange = { GlassPreferences.updateBlurDp(it) },
                        valueRange = 0f..20f
                    )
                }

                // Glass Saturation Slider
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Glass Saturation",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface
                    )
                    Text(
                        text = "${(GlassPreferences.saturation * 100f).roundToInt()}% color intensity",
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant
                    )
                    LiquidSlider(
                        value = GlassPreferences.saturation,
                        onValueChange = { GlassPreferences.updateSaturation(it) },
                        valueRange = 0.5f..1.8f
                    )
                }

                // Glass Refraction Slider
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Glass Refraction",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface
                    )
                    Text(
                        text = "${GlassPreferences.refractionDp.roundToInt()} dp refraction",
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant
                    )
                    LiquidSlider(
                        value = GlassPreferences.refractionDp,
                        onValueChange = { GlassPreferences.updateRefractionDp(it) },
                        valueRange = 0f..24f
                    )
                }

                // Glass Tint Slider
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Glass Tint",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface
                    )
                    Text(
                        text = "${(GlassPreferences.tintAlpha * 100f).roundToInt()}% surface tint",
                        fontSize = 12.sp,
                        color = scheme.onSurfaceVariant
                    )
                    LiquidSlider(
                        value = GlassPreferences.tintAlpha,
                        onValueChange = { GlassPreferences.updateTintAlpha(it) },
                        valueRange = 0.04f..0.45f
                    )
                }

                // Footer Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { GlassPreferences.resetOpticalDefaults() }) {
                        Text(
                            text = "Reset",
                            color = scheme.onSurfaceVariant,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text(
                            text = "Close",
                            color = scheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
