package ai.antigem.ui.components.pet

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.sin
import kotlin.random.Random

/**
 * Astro: a tiny space pilot wearing a glossy visor helmet with twin glowing antennae.
 * Signature move: "Warp" (zero-G flip + cosmic sparkle burst).
 */
internal class AstroArt(d: Float, palette: Int) : PetArt(d) {
    private val suit: List<Color>
    private val visor: Color
    private val glow: Color
    private val ink: Color

    init {
        when (palette) {
            1 -> { suit = listOf(Color(0xFFE0F2FE), Color(0xFF93C5FD), Color(0xFF3B82F6)); visor = Color(0xFF0C1E3A); glow = Color(0xFF7DD3FC); ink = Color(0xFF172554) }
            2 -> { suit = listOf(Color(0xFFFFEDD5), Color(0xFFFDBA74), Color(0xFFF97316)); visor = Color(0xFF2B1408); glow = Color(0xFFFFE27A); ink = Color(0xFF7C2D12) }
            3 -> { suit = listOf(Color(0xFF272732), Color(0xFF16161D), Color(0xFF0A0A0E)); visor = Color(0xFF050508); glow = Color(0xFFFF2E2E); ink = Color(0xFF454556) }
            else -> { suit = listOf(Color(0xFFD1FAE5), Color(0xFF6EE7B7), Color(0xFF10B981)); visor = Color(0xFF06251B); glow = Color(0xFF34D399); ink = Color(0xFF064E3B) }
        }
    }

    override val face = FaceSpec(
        eyeY = -0.08f, eyeDX = 0.34f, eyeW = 0.18f, eyeH = 0.22f, mouthY = 0.24f, mouthScale = 0.85f,
        cheekY = 0.12f, cheekDX = 0.56f, plainEyes = true, headTop = -1.15f,
        pupil = glow, cheek = glow.copy(alpha = 0.45f), tongue = glow, ink = glow
    )
    override val sparkleColor get() = glow
    override val bobScale = 1.35f
    override val shadowAlpha = 0.65f

    private val suitBrush = Brush.verticalGradient(colors = suit, startY = -r, endY = r)

    override val specialDur = 1.7f

    override fun specialStart(s: PetSim) {
        s.say(s.lines.special(), 1.5f)
        s.jump(230f)
        s.fxBurst(FX_GLINT, 8, s.x, s.y, 185f, 0.9f, 5.4f)
    }

    override fun workTick(s: PetSim) {
        s.fx(FX_GLINT, s.x + (Random.nextFloat() - 0.5f) * s.r * 1.2f, s.y - s.r * 1.5f, 0f, -42f, 1.2f, 3.6f, slow = true)
    }

    override fun celebrate(s: PetSim) {
        s.fxBurst(FX_GLINT, 9, s.x, s.y - s.r * 0.2f, 195f, 0.95f, 5.5f)
    }

    override fun DrawScope.drawTreat() {
        drawPath(star, Color(0xFFFFD84D))
        drawPath(star, Color(0xFFB45309), style = unitThin)
    }

    override fun DrawScope.drawCharacter(s: PetSim, mood: Mood) {
        val wiggle = sin(s.animT * 5f) * 6f
        // Twin antennae
        for (side in 0..1) {
            val sgn = if (side == 0) -1f else 1f
            withTransform({
                translate(sgn * 0.42f * r, -0.78f * r)
                rotate(sgn * 20f + wiggle * sgn, Offset.Zero)
            }) {
                drawLine(ink, Offset.Zero, Offset(0f, -0.44f * r), strokeWidth = 0.08f * r, cap = StrokeCap.Round)
                drawCircle(glow.copy(alpha = 0.35f), radius = 0.16f * r, center = Offset(0f, -0.46f * r))
                drawCircle(glow, radius = 0.10f * r, center = Offset(0f, -0.46f * r))
            }
        }
        drawFeet(s, this@AstroArt, suit[2], ink, dx = 0.38f, y = 0.86f, w = 0.36f, h = 0.26f)
        drawArms(s, this@AstroArt, mood, suit[1], ink, ax = 0.94f, ay = 0.20f, len = 0.42f, thick = 0.24f)

        // Helmet shell
        drawOval(brush = suitBrush, topLeft = Offset(-0.98f * r, -0.84f * r), size = Size(1.96f * r, 1.76f * r))
        drawOval(ink, topLeft = Offset(-0.98f * r, -0.84f * r), size = Size(1.96f * r, 1.76f * r), style = outlineStroke)

        // Glossy visor glass
        drawRoundRect(
            visor,
            topLeft = Offset(-0.76f * r, -0.46f * r),
            size = Size(1.52f * r, 0.92f * r),
            cornerRadius = CornerRadius(0.42f * r)
        )
        drawRoundRect(
            glow.copy(alpha = 0.32f),
            topLeft = Offset(-0.76f * r, -0.46f * r),
            size = Size(1.52f * r, 0.92f * r),
            cornerRadius = CornerRadius(0.42f * r),
            style = thinStroke
        )
        // Diagonal visor reflection
        drawLine(Color.White.copy(alpha = 0.18f), Offset(-0.56f * r, 0.26f * r), Offset(-0.22f * r, -0.34f * r), strokeWidth = 0.11f * r, cap = StrokeCap.Round)

        drawFace(s, this@AstroArt, mood)
    }
}
