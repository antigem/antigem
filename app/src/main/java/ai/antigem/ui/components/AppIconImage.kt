package ai.antigem.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import ai.antigem.R
import ai.antigem.data.preferences.AppIconManager

/**
 * Renders the AntiGem app icon (either the currently active launcher style or an explicit [styleOverride]).
 * For the default Prism icon, both adaptive-icon layers are 108 units with the visible part in the middle 72,
 * so they are scaled 1.5x and clipped to this box. For Liquid Glass Light/Dark, renders the transparent PNG directly.
 * Clip the caller's modifier to the shape you want (rounded square, circle).
 */
@Composable
fun AppIconImage(
    contentDescription: String?,
    modifier: Modifier = Modifier,
    styleOverride: String? = null
) {
    val context = LocalContext.current
    val resolvedStyle = styleOverride ?: remember(context) { AppIconManager.getIconStyle(context) }

    when (resolvedStyle) {
        AppIconManager.STYLE_LIQUID_GLASS_LIGHT -> {
            Image(
                painter = painterResource(id = R.drawable.ic_app_liquid_glass_light),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = modifier
            )
        }
        AppIconManager.STYLE_LIQUID_GLASS_DARK -> {
            Image(
                painter = painterResource(id = R.drawable.ic_app_liquid_glass_dark),
                contentDescription = contentDescription,
                contentScale = ContentScale.Fit,
                modifier = modifier
            )
        }
        else -> {
            Box(modifier.clipToBounds()) {
                val layer = Modifier.matchParentSize().graphicsLayer { scaleX = 1.5f; scaleY = 1.5f }
                Image(
                    painter = painterResource(id = R.drawable.ic_launcher_background),
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = layer
                )
                Image(
                    painter = painterResource(id = R.drawable.ic_launcher_foreground),
                    contentDescription = contentDescription,
                    contentScale = ContentScale.FillBounds,
                    modifier = layer
                )
            }
        }
    }
}
