package ai.antigem.ui.components.pet

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Arenita: la mascota de Arenita. Una dunita de arena dorada con una pluma turquesa de guardabarranco
 * y una bufanda color lago. Su movimiento estrella es "Remolino de arena": salta, gira y levanta
 * granitos dorados y turquesa a su alrededor.
 */
internal class ArenitaArt(d: Float, palette: Int) : PetArt(d) {
    private val sand: List<Color>
    private val limb: Color
    private val ink: Color
    private val feather: Color
    private val scarf: Color

    init {
        when (palette) {
            // Lago: arena clara con turquesa profundo
            1 -> {
                sand = listOf(Color(0xFFFFE9BE), Color(0xFFF3C978), Color(0xFFDE9A44))
                limb = Color(0xFFC47F2E); ink = Color(0xFF4A2E14)
                feather = Color(0xFF0E7C86); scarf = Color(0xFF0FA3A3)
            }
            // Volcán: arena rojiza al atardecer
            2 -> {
                sand = listOf(Color(0xFFFFD9B0), Color(0xFFF0A868), Color(0xFFD96F3C))
                limb = Color(0xFFB8562E); ink = Color(0xFF4E2413)
                feather = Color(0xFF12808A); scarf = Color(0xFFE4572E)
            }
            // Noche: arena pálida bajo la luna
            3 -> {
                sand = listOf(Color(0xFFF3E7CE), Color(0xFFD9BE8C), Color(0xFFB08D57))
                limb = Color(0xFF96733F); ink = Color(0xFF3A2C18)
                feather = Color(0xFF2DD4BF); scarf = Color(0xFF155E75)
            }
            // Arena: la clásica dorada
            else -> {
                sand = listOf(Color(0xFFFFEFC4), Color(0xFFF6CE7E), Color(0xFFE8A94E))
                limb = Color(0xFFCE8A34); ink = Color(0xFF503314)
                feather = Color(0xFF0FA3A3); scarf = Color(0xFF0E7C86)
            }
        }
    }

    override val face = FaceSpec(
        eyeY = -0.08f, eyeDX = 0.34f, eyeW = 0.21f, eyeH = 0.26f, mouthY = 0.34f,
        cheekY = 0.16f, cheekDX = 0.58f, headTop = -1.0f,
        pupil = Color(0xFF2A1A08), cheek = Color(0xFFFF9E7A), ink = ink
    )
    override val heartColor = Color(0xFFFF7A59)
    override val sparkleColor = Color(0xFFFFD45E)
    override val starColor = feather

    /** Dune body: a wide, soft mound with a little crest, centered on (0, 0). */
    private val bodyPath = Path().apply {
        moveTo(-1.05f * r, 0.82f * r)
        cubicTo(-1.08f * r, 0.1f * r, -0.72f * r, -0.62f * r, -0.18f * r, -0.92f * r)
        cubicTo(0.28f * r, -1.18f * r, 0.78f * r, -0.78f * r, 0.98f * r, -0.18f * r)
        cubicTo(1.12f * r, 0.28f * r, 1.1f * r, 0.62f * r, 1.05f * r, 0.82f * r)
        quadraticTo(0f, 1.02f * r, -1.05f * r, 0.82f * r)
        close()
    }
    private val bodyBrush = Brush.verticalGradient(colors = sand, startY = -r, endY = r)
    private val featherPath = Path()
    private val scarfPath = Path()

    // ---- signature move: Remolino de arena ----

    override val specialDur = 1.8f

    override fun specialStart(s: PetSim) {
        s.say(s.lines.special(), 1.8f)
        s.jump(260f)
    }

    override fun specialTick(s: PetSim, prev: Float, t: Float) {
        if (crossed(prev, t, 0.3f) || crossed(prev, t, 0.55f) || crossed(prev, t, 0.8f)) {
            s.light()
            for (i in 0 until 10) {
                val a = i * PI_F / 5f + t * 6f
                s.fx(FX_GRAIN, s.x, s.y + s.hop, cos(a) * 190f, sin(a) * 120f - 60f, 0.9f, 4.5f, drag = 2.2f, spin = 300f)
            }
        }
        if (crossed(prev, t, 1.15f)) s.burst(P_SPARKLE, 6)
    }

    override fun workTick(s: PetSim) {
        // granitos que suben mientras el agente trabaja
        s.fx(FX_GRAIN, s.x + (Random.nextFloat() - 0.5f) * s.r * 1.6f, s.y + s.r * 0.7f + s.hop,
            (Random.nextFloat() - 0.5f) * 30f, -55f, 1.1f, 3.5f, drag = 1.5f, spin = 200f, slow = true)
    }

    override fun celebrate(s: PetSim) {
        s.fxBurst(FX_GRAIN, 8, s.x, s.y - s.r * 0.4f, 150f, 1.0f, 4.5f)
    }

    override fun crumbs(s: PetSim) {
        s.fxBurst(FX_GRAIN, 4, s.x, s.y + s.hop, 90f, 0.5f, 3f)
    }

    override fun DrawScope.drawFx(variant: Int, alpha: Float) {
        if (variant == FX_GRAIN) {
            drawCircle(Color(0xFFF6CE7E).copy(alpha = alpha), radius = 0.55f, center = Offset.Zero)
            drawCircle(feather.copy(alpha = alpha * 0.8f), radius = 0.28f, center = Offset(0.35f, -0.3f))
        } else {
            drawPath(sparkle, sparkleColor.copy(alpha = alpha))
        }
    }

    override fun DrawScope.drawTreat() {
        // una rosquilla de maíz dorada
        drawCircle(Color(0xFFF2B84B), radius = 0.72f, center = Offset.Zero)
        drawCircle(Color(0xFFCE8A34), radius = 0.72f, center = Offset.Zero, style = unitOutline)
        drawCircle(Color(0xFFFFEFC4), radius = 0.3f, center = Offset.Zero)
        drawCircle(ink, radius = 0.3f, center = Offset.Zero, style = unitThin)
        for (i in 0 until 8) {
            val a = i * PI_F / 4f
            drawCircle(Color(0xFFB8562E), radius = 0.09f, center = Offset(cos(a) * 0.52f, sin(a) * 0.52f))
        }
    }

    // ---- drawing ----

    override fun DrawScope.drawCharacter(s: PetSim, mood: Mood) {
        drawFeet(s, this@ArenitaArt, limb, ink)
        drawArms(s, this@ArenitaArt, mood, limb, ink,
            extra = if (s.trick == Trick.SPECIAL) -70f * sin(s.trickP() * PI_F) else 0f)
        drawPath(bodyPath, bodyBrush)
        if (mood == Mood.ANGRY) drawPath(bodyPath, Color(0xFFFF3B3B).copy(alpha = 0.22f))
        // dune ripples
        for (i in 0..2) {
            val y = (0.42f + i * 0.2f) * r
            val w = (0.72f - i * 0.14f) * r
            drawLine(
                limb.copy(alpha = 0.35f), Offset(-w, y), Offset(w, y - 0.06f * r),
                strokeWidth = 1.6f * d, cap = StrokeCap.Round
            )
        }
        drawOval(Color.White.copy(alpha = 0.35f), topLeft = Offset(-0.62f * r, -0.8f * r), size = Size(0.42f * r, 0.2f * r))
        drawPath(bodyPath, ink, style = outlineStroke)
        drawScarf(s)
        drawFeather(s, mood)
        drawFace(s, this@ArenitaArt, mood)
    }

    /** Turquoise lake scarf around the base of the dune, with a little tail that waves. */
    private fun DrawScope.drawScarf(s: PetSim) {
        val wave = sin(s.animT * 3f) * 0.05f * r
        scarfPath.reset()
        scarfPath.moveTo(-0.92f * r, 0.52f * r)
        scarfPath.quadraticTo(0f, 0.72f * r, 0.92f * r, 0.52f * r)
        scarfPath.lineTo(0.88f * r, 0.72f * r)
        scarfPath.quadraticTo(0f, 0.92f * r, -0.88f * r, 0.72f * r)
        scarfPath.close()
        drawPath(scarfPath, scarf)
        drawPath(scarfPath, ink, style = thinStroke)
        // tail
        scarfPath.reset()
        scarfPath.moveTo(0.72f * r, 0.62f * r)
        scarfPath.quadraticTo(1.05f * r, 0.72f * r + wave, 1.02f * r, 1.02f * r + wave)
        scarfPath.lineTo(0.78f * r, 0.98f * r + wave)
        scarfPath.quadraticTo(0.8f * r, 0.78f * r, 0.6f * r, 0.72f * r)
        scarfPath.close()
        drawPath(scarfPath, scarf)
        drawPath(scarfPath, ink, style = thinStroke)
    }

    /** The guardabarranco feather on the crest: it leans with the antenna spring and glows while thinking. */
    private fun DrawScope.drawFeather(s: PetSim, mood: Mood) {
        val t = s.animT
        val baseX = 0.18f * r
        val baseY = -0.98f * r
        val len = 0.78f * r
        val ang = s.antenna.v * (PI_F / 180f) + 0.35f
        val tipX = baseX + sin(ang) * len
        val tipY = baseY - cos(ang) * len
        val midX = baseX + sin(ang * 0.6f) * len * 0.55f
        val midY = baseY - cos(ang * 0.6f) * len * 0.55f
        val glow = when (mood) {
            Mood.THINKING -> 0.55f + 0.45f * sin(t * 7f)
            Mood.SLEEP -> 0.12f
            else -> 0.3f + 0.1f * sin(t * 2f)
        }
        drawCircle(feather.copy(alpha = (0.4f * glow).coerceAtMost(0.65f)),
            radius = 0.34f * r * (0.8f + glow * 0.4f), center = Offset(tipX, tipY))
        // shaft
        featherPath.reset()
        featherPath.moveTo(baseX, baseY)
        featherPath.quadraticTo(midX, midY, tipX, tipY)
        drawPath(featherPath, ink, style = featureStroke)
        // vane: a teardrop leaf along the shaft
        withTransform({
            translate(tipX, tipY)
            rotate(ang * 180f / PI_F + 18f, Offset.Zero)
            scale(0.3f * r, 0.52f * r, Offset.Zero)
        }) {
            val leaf = Path().apply {
                moveTo(0f, -1f)
                cubicTo(0.75f, -0.45f, 0.7f, 0.55f, 0f, 1f)
                cubicTo(-0.7f, 0.55f, -0.75f, -0.45f, 0f, -1f)
                close()
            }
            drawPath(leaf, feather)
            drawPath(leaf, ink, style = unitOutline)
            drawLine(Color.White.copy(alpha = 0.65f), Offset(0f, -0.85f), Offset(0f, 0.85f),
                strokeWidth = 0.14f, cap = StrokeCap.Round)
        }
        if (mood == Mood.THINKING) {
            for (i in 0..2) {
                val o = t * 3f + i * 2.094f
                drawCircle(Color(0xFFFFD45E), radius = 0.06f * r,
                    center = Offset(tipX + cos(o) * 0.42f * r, tipY + sin(o) * 0.2f * r))
            }
        }
    }

    private companion object {
        const val FX_GRAIN = 1
    }
}
