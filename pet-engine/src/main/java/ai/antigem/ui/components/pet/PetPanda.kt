package ai.antigem.ui.components.pet

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.random.Random

/**
 * Panda: a round, cozy bamboo-loving panda with chubby ears, soft eye patches and rosy blush.
 * Signature move: "Munch" (bamboo leaf shower + happy hop).
 */
internal class PandaArt(d: Float, palette: Int) : PetArt(d) {
    private val fur: List<Color>
    private val patch: Color
    private val ink: Color
    private val leaf: Color

    init {
        when (palette) {
            1 -> { fur = listOf(Color(0xFFFFF5F8), Color(0xFFFFE4EC), Color(0xFFF9CBD9)); patch = Color(0xFF6B2D47); ink = Color(0xFF4A1D30); leaf = Color(0xFFF472B6) }
            2 -> { fur = listOf(Color(0xFFF5FBF4), Color(0xFFE0F2DC), Color(0xFFC2E2BB)); patch = Color(0xFF1F4E2D); ink = Color(0xFF13331C); leaf = Color(0xFF22C55E) }
            3 -> { fur = listOf(Color(0xFFE5E7EB), Color(0xFF9CA3AF), Color(0xFF6B7280)); patch = Color(0xFF18181B); ink = Color(0xFF09090B); leaf = Color(0xFF38BDF8) }
            else -> { fur = listOf(Color(0xFFFFFFFF), Color(0xFFF3F4F6), Color(0xFFDCDFE5)); patch = Color(0xFF24242E); ink = Color(0xFF18181F); leaf = Color(0xFF34D399) }
        }
    }

    override val face = FaceSpec(
        eyeY = -0.10f, eyeDX = 0.36f, eyeW = 0.16f, eyeH = 0.19f, mouthY = 0.30f, mouthScale = 0.85f,
        cheekY = 0.14f, cheekDX = 0.62f, plainEyes = true, animalMouth = true, headTop = -1.0f,
        pupil = Color(0xFFFFFFFF), cheek = Color(0xFFFF9BB5), ink = ink
    )
    override val sparkleColor get() = leaf

    private val bodyBrush = Brush.verticalGradient(colors = fur, startY = -r, endY = r)

    override val specialDur = 1.6f

    override fun specialStart(s: PetSim) {
        s.say(s.lines.special(), 1.5f)
        s.jump(210f)
        s.fxBurst(FX_GLINT, 7, s.x, s.y - s.r * 0.4f, 160f, 0.9f, 5.2f)
    }

    override fun workTick(s: PetSim) {
        s.fx(FX_GLINT, s.x + (Random.nextFloat() - 0.5f) * s.r, s.y - s.r * 1.4f, (Random.nextFloat() - 0.5f) * 30f, -35f, 1.1f, 3.8f, slow = true)
    }

    override fun celebrate(s: PetSim) {
        s.fxBurst(FX_GLINT, 8, s.x, s.y - s.r * 0.3f, 180f, 0.9f, 5f)
    }

    override fun DrawScope.drawTreat() {
        drawRoundRect(Color(0xFF22C55E), topLeft = Offset(-0.22f, -0.95f), size = Size(0.44f, 1.9f), cornerRadius = CornerRadius(0.18f))
        drawLine(Color(0xFF15803D), Offset(-0.22f, 0f), Offset(0.22f, 0f), strokeWidth = 0.14f)
        drawRoundRect(Color(0xFF14532D), topLeft = Offset(-0.22f, -0.95f), size = Size(0.44f, 1.9f), cornerRadius = CornerRadius(0.18f), style = unitThin)
    }

    override fun DrawScope.drawCharacter(s: PetSim, mood: Mood) {
        // Round panda ears
        for (side in 0..1) {
            val sgn = if (side == 0) -1f else 1f
            drawCircle(patch, radius = 0.34f * r, center = Offset(sgn * 0.68f * r, -0.70f * r))
            drawCircle(ink, radius = 0.34f * r, center = Offset(sgn * 0.68f * r, -0.70f * r), style = outlineStroke)
        }
        drawFeet(s, this@PandaArt, patch, ink, dx = 0.42f, y = 0.86f, w = 0.42f, h = 0.28f)
        drawArms(s, this@PandaArt, mood, patch, ink, ax = 0.92f, ay = 0.18f, len = 0.40f, thick = 0.26f)

        // Plump body
        drawOval(brush = bodyBrush, topLeft = Offset(-0.98f * r, -0.84f * r), size = Size(1.96f * r, 1.78f * r))
        drawOval(ink, topLeft = Offset(-0.98f * r, -0.84f * r), size = Size(1.96f * r, 1.78f * r), style = outlineStroke)

        // Iconic tilted eye patches
        for (side in 0..1) {
            val sgn = if (side == 0) -1f else 1f
            withTransform({
                translate(sgn * 0.36f * r, -0.09f * r)
                rotate(sgn * -16f, Offset.Zero)
            }) {
                drawOval(patch, topLeft = Offset(-0.27f * r, -0.22f * r), size = Size(0.54f * r, 0.46f * r))
            }
        }

        // Little button nose
        drawOval(ink, topLeft = Offset(-0.10f * r, 0.08f * r), size = Size(0.20f * r, 0.13f * r))

        drawFace(s, this@PandaArt, mood)
    }
}
