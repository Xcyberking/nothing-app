package ai.antigem.ui.components.pet

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Nova: Nothing's signature orbital companion. A sleek matte sphere circled by an 8-dot precision ring
 * and a glowing accent satellite dot.
 * Signature move: "Pulse" (expanding sonar rings + radiant burst).
 */
internal class NovaArt(d: Float, palette: Int) : PetArt(d) {
    private val bodyColors: List<Color>
    private val ringDot: Color
    private val accent: Color
    private val ink: Color
    private val eyeColor: Color

    init {
        when (palette) {
            1 -> { // Silver
                bodyColors = listOf(Color(0xFFF6F7FA), Color(0xFFDADDE6), Color(0xFFB1B6C4))
                ringDot = Color(0xFF272732); accent = Color(0xFFFF2E2E); ink = Color(0xFF22222B); eyeColor = Color(0xFF15151B)
            }
            2 -> { // Crimson
                bodyColors = listOf(Color(0xFFFF5252), Color(0xFFD62828), Color(0xFF7D1115))
                ringDot = Color(0xFFFFFFFF); accent = Color(0xFFFFD84D); ink = Color(0xFF45070A); eyeColor = Color(0xFFFFFFFF)
            }
            3 -> { // Glacier
                bodyColors = listOf(Color(0xFFE0F2FE), Color(0xFF38BDF8), Color(0xFF0369A1))
                ringDot = Color(0xFFFFFFFF); accent = Color(0xFF67E8F9); ink = Color(0xFF082F49); eyeColor = Color(0xFFFFFFFF)
            }
            else -> { // Obsidian (Signature Nothing)
                bodyColors = listOf(Color(0xFF2B2B36), Color(0xFF16161D), Color(0xFF08080B))
                ringDot = Color(0xFFFFFFFF); accent = Color(0xFFFF2E2E); ink = Color(0xFF3A3A48); eyeColor = Color(0xFFFFFFFF)
            }
        }
    }

    override val face = FaceSpec(
        eyeY = -0.06f, eyeDX = 0.34f, eyeW = 0.17f, eyeH = 0.21f, mouthY = 0.28f, mouthScale = 0.85f,
        cheekY = 0.12f, cheekDX = 0.58f, plainEyes = true, headTop = -1.1f,
        pupil = eyeColor, cheek = accent.copy(alpha = 0.55f), tongue = accent, ink = eyeColor
    )
    override val sparkleColor get() = accent
    override val bobScale = 1.25f
    override val shadowAlpha = 0.7f

    private val bodyBrush = Brush.radialGradient(
        colors = bodyColors,
        center = Offset(-0.28f * r, -0.32f * r),
        radius = 1.45f * r
    )
    private val ringStroke = Stroke(width = 2.2f * d, cap = StrokeCap.Round)

    override val specialDur = 1.8f

    override fun specialStart(s: PetSim) {
        s.say(s.lines.special(), 1.6f)
        s.fxBurst(FX_GLINT, 6, s.x, s.y, 170f, 0.9f, 5.2f)
    }

    override fun specialTick(s: PetSim, prev: Float, t: Float) {
        if (crossed(prev, t, 0.45f) || crossed(prev, t, 0.95f)) s.light()
        if (crossed(prev, t, 1.25f)) s.jump(190f)
    }

    override fun workTick(s: PetSim) {
        s.fx(FX_GLINT, s.x + (Random.nextFloat() - 0.5f) * s.r * 1.4f, s.y - s.r * 1.2f, 0f, -36f, 1.1f, 3.6f, slow = true)
    }

    override fun celebrate(s: PetSim) {
        s.fxBurst(FX_GLINT, 8, s.x, s.y - s.r * 0.2f, 190f, 0.9f, 5.5f)
    }

    override fun DrawScope.drawTreat() {
        drawCircle(accent, radius = 0.58f, center = Offset.Zero)
        drawCircle(Color.White.copy(alpha = 0.85f), radius = 0.22f, center = Offset(-0.18f, -0.18f))
        drawCircle(Color.White.copy(alpha = 0.65f), radius = 0.92f, center = Offset.Zero, style = unitThin)
    }

    override fun DrawScope.drawCharacter(s: PetSim, mood: Mood) {
        val t = s.animT
        val spinSpeed = if (s.agentWorking) 2.4f else 0.7f
        val orbitDeg = t * 40f * spinSpeed

        // Expanding sonar pulse during signature move
        if (s.trick == Trick.SPECIAL) {
            val p = (s.trickT / specialDur).coerceIn(0f, 1f)
            drawCircle(
                accent.copy(alpha = (1f - p) * 0.85f),
                radius = r * (0.95f + p * 0.95f),
                center = Offset.Zero,
                style = Stroke(width = (3.4f - p * 2.2f) * d)
            )
        }

        // Outer precision 8-dot orbital ring
        withTransform({ rotate(orbitDeg, Offset.Zero) }) {
            for (i in 0 until 8) {
                val ang = i * (PI / 4.0)
                val dx = (cos(ang) * 1.18f * r).toFloat()
                val dy = (sin(ang) * 1.18f * r).toFloat()
                if (i == 1) {
                    drawCircle(accent.copy(alpha = 0.35f), radius = 0.17f * r, center = Offset(dx, dy))
                    drawCircle(accent, radius = 0.10f * r, center = Offset(dx, dy))
                } else {
                    drawCircle(ringDot.copy(alpha = if (i % 2 == 0) 0.92f else 0.52f), radius = 0.068f * r, center = Offset(dx, dy))
                }
            }
        }

        // Subtle outer halo ring
        drawCircle(ringDot.copy(alpha = 0.18f), radius = 1.02f * r, center = Offset.Zero, style = ringStroke)

        // Core obsidian orb
        drawCircle(brush = bodyBrush, radius = 0.88f * r, center = Offset.Zero)
        drawCircle(ink, radius = 0.88f * r, center = Offset.Zero, style = outlineStroke)

        // Top specular glass highlight
        drawOval(
            Color.White.copy(alpha = 0.22f),
            topLeft = Offset(-0.46f * r, -0.72f * r),
            size = Size(0.56f * r, 0.22f * r)
        )

        drawFace(s, this@NovaArt, mood)
    }
}
