package ai.antigem.ui.components.pet

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.sin
import kotlin.random.Random

/**
 * Shiba: a warm, energetic shiba pup with pointed ears, creamy snout and a fluffy curled tail.
 * Signature move: "Zoomies" (happy bounce + heart sparkle burst).
 */
internal class ShibaArt(d: Float, palette: Int) : PetArt(d) {
    private val fur: List<Color>
    private val cream: Color
    private val innerEar: Color
    private val ink: Color

    init {
        when (palette) {
            1 -> { fur = listOf(Color(0xFFFFF8E8), Color(0xFFF6E3C3), Color(0xFFE0C29A)); cream = Color(0xFFFFFFFF); innerEar = Color(0xFFF5B7B1); ink = Color(0xFF5C4033) }
            2 -> { fur = listOf(Color(0xFF4A4A52), Color(0xFF2B2B32), Color(0xFF18181D)); cream = Color(0xFFE6BE8A); innerEar = Color(0xFFDF98A4); ink = Color(0xFF0E0E12) }
            3 -> { fur = listOf(Color(0xFFD6B99E), Color(0xFFA88367), Color(0xFF75553E)); cream = Color(0xFFF7EDE2); innerEar = Color(0xFFEFAEB4); ink = Color(0xFF3E2723) }
            else -> { fur = listOf(Color(0xFFFCCB7A), Color(0xFFEFA143), Color(0xFFC97822)); cream = Color(0xFFFFF7EA); innerEar = Color(0xFFFFB6B9); ink = Color(0xFF5B3110) }
        }
    }

    override val face = FaceSpec(
        eyeY = -0.10f, eyeDX = 0.36f, eyeW = 0.16f, eyeH = 0.19f, mouthY = 0.29f, mouthScale = 0.85f,
        cheekY = 0.12f, cheekDX = 0.60f, plainEyes = true, animalMouth = true, headTop = -1.05f,
        pupil = Color(0xFF1E140E), cheek = Color(0xFFFF9898), ink = ink
    )
    override val sparkleColor = Color(0xFFFFD166)

    private val bodyBrush = Brush.verticalGradient(colors = fur, startY = -r, endY = r)
    private val tailStroke = Stroke(width = 0.28f * r, cap = StrokeCap.Round)
    private val tailOutline = Stroke(width = 0.28f * r + 2.6f * d, cap = StrokeCap.Round)

    private val earPath = Path().apply {
        moveTo(-0.26f * r, 0.08f * r)
        quadraticTo(-0.08f * r, -0.46f * r, 0.06f * r, -0.58f * r)
        quadraticTo(0.28f * r, -0.22f * r, 0.26f * r, 0.10f * r)
        close()
    }
    private val earInner = Path().apply {
        moveTo(-0.14f * r, 0.04f * r)
        quadraticTo(-0.04f * r, -0.28f * r, 0.05f * r, -0.40f * r)
        quadraticTo(0.16f * r, -0.14f * r, 0.14f * r, 0.06f * r)
        close()
    }

    override val specialDur = 1.6f

    override fun specialStart(s: PetSim) {
        s.say(s.lines.special(), 1.5f)
        s.jump(240f)
        s.fxBurst(FX_GLINT, 7, s.x, s.y - s.r * 0.2f, 180f, 0.9f, 5f)
    }

    override fun workTick(s: PetSim) {
        s.fx(FX_GLINT, s.x + (Random.nextFloat() - 0.5f) * s.r, s.y - s.r * 1.3f, 0f, -38f, 1.0f, 3.6f, slow = true)
    }

    override fun celebrate(s: PetSim) {
        s.fxBurst(FX_GLINT, 8, s.x, s.y - s.r * 0.3f, 190f, 0.9f, 5.2f)
    }

    override fun DrawScope.drawTreat() {
        drawOval(Color(0xFFF5F5F4), topLeft = Offset(-0.78f, -0.26f), size = Size(1.56f, 0.52f))
        for (sx in listOf(-0.68f, 0.68f)) {
            for (sy in listOf(-0.24f, 0.24f)) {
                drawCircle(Color(0xFFF5F5F4), radius = 0.28f, center = Offset(sx, sy))
            }
        }
        drawOval(Color(0xFF78716C), topLeft = Offset(-0.78f, -0.26f), size = Size(1.56f, 0.52f), style = unitThin)
    }

    override fun DrawScope.drawCharacter(s: PetSim, mood: Mood) {
        val wag = sin(s.animT * (if (s.agentWorking || mood == Mood.HAPPY) 13f else 4.5f)) * 12f
        // Curled fluffy tail on the right
        withTransform({
            translate(0.84f * r, 0.35f * r)
            rotate(wag, Offset.Zero)
        }) {
            drawArc(ink, startAngle = 210f, sweepAngle = 220f, useCenter = false, topLeft = Offset(-0.18f * r, -0.48f * r), size = Size(0.56f * r, 0.56f * r), style = tailOutline)
            drawArc(fur[1], startAngle = 210f, sweepAngle = 220f, useCenter = false, topLeft = Offset(-0.18f * r, -0.48f * r), size = Size(0.56f * r, 0.56f * r), style = tailStroke)
        }
        // Pointy shiba ears
        for (side in 0..1) {
            val sgn = if (side == 0) -1f else 1f
            withTransform({
                translate(sgn * 0.56f * r, -0.60f * r)
                scale(sgn, 1f, Offset.Zero)
                rotate(16f, Offset.Zero)
            }) {
                drawPath(earPath, fur[0])
                drawPath(earInner, innerEar)
                drawPath(earPath, ink, style = outlineStroke)
            }
        }
        drawFeet(s, this@ShibaArt, cream, ink, dx = 0.40f, y = 0.86f, w = 0.38f, h = 0.25f)
        drawArms(s, this@ShibaArt, mood, fur[1], ink, ax = 0.92f, ay = 0.20f, len = 0.38f, thick = 0.24f)

        // Head/body
        drawOval(brush = bodyBrush, topLeft = Offset(-0.98f * r, -0.82f * r), size = Size(1.96f * r, 1.76f * r))
        // Cream cheeks & snout mask
        drawOval(cream, topLeft = Offset(-0.78f * r, -0.02f * r), size = Size(1.56f * r, 0.94f * r))
        drawOval(ink, topLeft = Offset(-0.98f * r, -0.82f * r), size = Size(1.96f * r, 1.76f * r), style = outlineStroke)

        // Tiny shiba eyebrows
        for (side in 0..1) {
            val sgn = if (side == 0) -1f else 1f
            drawOval(cream, topLeft = Offset((sgn * 0.36f - 0.10f) * r, -0.44f * r), size = Size(0.20f * r, 0.11f * r))
        }
        // Nose
        drawOval(ink, topLeft = Offset(-0.10f * r, 0.08f * r), size = Size(0.20f * r, 0.13f * r))

        drawFace(s, this@ShibaArt, mood)
    }
}
