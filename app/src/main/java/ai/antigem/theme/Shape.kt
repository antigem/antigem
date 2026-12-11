package ai.antigem.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.glass.ContinuousRoundedCornerShape

/**
 * Canonical shape scale for AntiGem.
 *
 * Uses continuous (squircle-eased) corners from Haze 2.2 so Liquid Glass refraction,
 * specular rim highlights, and standard Compose clips share identical corner geometry.
 */
object AntiGemShapes {
    val extraSmall: CornerBasedShape = ContinuousRoundedCornerShape(8.dp)
    val small: CornerBasedShape = ContinuousRoundedCornerShape(12.dp)
    val medium: CornerBasedShape = ContinuousRoundedCornerShape(16.dp)
    val large: CornerBasedShape = ContinuousRoundedCornerShape(24.dp)
    val extraLarge: CornerBasedShape = ContinuousRoundedCornerShape(28.dp)

    /** Floating composer capsule and primary pill CTAs. */
    val composerCapsule: CornerBasedShape = ContinuousRoundedCornerShape(28.dp)

    /** Soft translucent user message capsule with a subtle anchored tail corner. */
    val userMessageBubble: CornerBasedShape = RoundedCornerShape(
        topStart = 20.dp,
        topEnd = 20.dp,
        bottomStart = 20.dp,
        bottomEnd = 6.dp
    )

    /** Bottom sheets and floating panels. */
    val sheetTop: CornerBasedShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

    val pill: CornerBasedShape = CircleShape

    val materialShapes: Shapes = Shapes(
        extraSmall = extraSmall,
        small = small,
        medium = medium,
        large = large,
        extraLarge = extraLarge
    )
}
