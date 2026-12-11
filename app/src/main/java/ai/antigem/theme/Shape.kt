package ai.antigem.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Canonical shape scale for AntiGem.
 *
 * Uses continuous (squircle-eased) corners from Kyant0 Backdrop so Liquid Glass refraction,
 * specular rim highlights, and standard Compose clips share identical corner geometry.
 */
object AntiGemShapes {
    val extraSmall: CornerBasedShape = RoundedCornerShape(8.dp)
    val small: CornerBasedShape = RoundedCornerShape(12.dp)
    val medium: CornerBasedShape = RoundedCornerShape(16.dp)
    val large: CornerBasedShape = RoundedCornerShape(24.dp)
    val extraLarge: CornerBasedShape = RoundedCornerShape(28.dp)

    /** Floating composer capsule and primary pill CTAs. */
    val composerCapsule: CornerBasedShape = RoundedCornerShape(28.dp)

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
