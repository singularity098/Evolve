package io.github.singularity098.evolve.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// Nerve glides, drawn: a figure that moves slowly from the start of a glide to its end and back,
// as the glide is done (two seconds each way), the limb that glides painted in the theme's colours.
// Faint ghosts mark both ends of the movement. Drawn on a 100 x 100 grid, scaled to fit.

/**
 * An arm glide, seen from the front. Angles in degrees: 0 points right, 90 down. [head] tilts the
 * head (ear to shoulder); [turn] turns it towards the arm, 0 facing forward to 1 turned.
 */
private data class ArmPose(
    val shoulderDrop: Float, val upper: Float, val fore: Float, val hand: Float, val head: Float, val turn: Float = 0f,
)

/** The seated sciatic glide, seen from the side: the shin, the foot and where the eyes look. */
private data class LegPose(val shin: Float, val foot: Float, val gaze: Float)

private val ArmGlides = mapOf(
    // Elbow bent, palm up, head away → elbow straight, wrist back, head towards the arm.
    "median" to (ArmPose(0f, 12f, -75f, -75f, -20f) to ArmPose(0f, 12f, 12f, 80f, 24f)),
    // An "OK" sign, the other fingers resting on the chin, elbow out, facing forward → the "OK" raised
    // to the eye like a mask, the fingers still along the jaw, elbow lifted, head turned towards it.
    "ulnar" to (ArmPose(0f, 35f, -132f, -152f, 0f, 0f) to ArmPose(0f, -39f, -158f, -188f, 0f, 1f)),
    // Arm by the side → turned in, wrist bent (the waiter's tip), arm a little back, head towards it.
    "radial" to (ArmPose(0f, 78f, 78f, 78f, -16f) to ArmPose(3f, 66f, 66f, 135f, 24f)),
)

// Knee bent, toes pointed, chin down → knee straight, toes pulled up, looking up.
private val LegGlide = LegPose(90f, 55f, 40f) to LegPose(8f, -100f, -35f)

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

private fun at(from: Offset, degrees: Float, length: Float): Offset {
    val r = degrees * PI.toFloat() / 180f
    return Offset(from.x + cos(r) * length, from.y + sin(r) * length)
}

/** Draws glide [id] (median, ulnar, radial, sciatic), moving. */
@Composable
fun GlideFigure(id: String, look: Look, modifier: Modifier) {
    val frameNow by rememberFrameNow()
    val body = look.text.copy(alpha = 0.8f)
    Canvas(modifier) {
        // 0 → 1 → 0 over four seconds, eased at each end like an unhurried movement.
        val phase = (frameNow % 4000L) / 4000f
        val t = 0.5f - 0.5f * cos(2f * PI.toFloat() * phase)
        val u = size.minDimension / 100f
        val origin = Offset((size.width - 100f * u) / 2f, (size.height - 100f * u) / 2f)
        val p: (Float, Float) -> Offset = { x, y -> Offset(origin.x + x * u, origin.y + y * u) }
        val limb = look.paint(p(30f, 10f), p(100f, 90f))
        val arm = ArmGlides[id]
        if (arm != null) {
            val (a, b) = arm
            drawArmFigure(a, p, u, look.text.copy(alpha = 0.12f), SolidGhost, ghost = true)
            drawArmFigure(b, p, u, look.text.copy(alpha = 0.12f), SolidGhost, ghost = true)
            val pose = ArmPose(
                lerp(a.shoulderDrop, b.shoulderDrop, t), lerp(a.upper, b.upper, t), lerp(a.fore, b.fore, t),
                lerp(a.hand, b.hand, t), lerp(a.head, b.head, t), lerp(a.turn, b.turn, t),
            )
            drawArmFigure(pose, p, u, body, limb, ghost = false, ring = id == "ulnar")
        } else {
            val (a, b) = LegGlide
            drawLegFigure(a, p, u, look.text.copy(alpha = 0.12f), SolidGhost, ghost = true)
            drawLegFigure(b, p, u, look.text.copy(alpha = 0.12f), SolidGhost, ghost = true)
            val pose = LegPose(lerp(a.shin, b.shin, t), lerp(a.foot, b.foot, t), lerp(a.gaze, b.gaze, t))
            drawLegFigure(pose, p, u, body, limb, ghost = false)
        }
    }
}

/** Marks a ghost: drawn in the body's colour, not the paint. */
private val SolidGhost: Brush? = null

private fun DrawScope.bone(brush: Brush, from: Offset, to: Offset, w: Float) =
    drawLine(brush, from, to, strokeWidth = w, cap = StrokeCap.Round)

/**
 * [ring]: the hand held in an "OK" sign, drawn as a small ring at the fingertips, the other fingers
 * reaching to the chin; the face is drawn too, so that the head can be seen to turn.
 */
private fun DrawScope.drawArmFigure(
    pose: ArmPose, p: (Float, Float) -> Offset, u: Float, body: Color, limb: Brush?, ghost: Boolean, ring: Boolean = false,
) {
    val w = 3.2f * u
    val b = Brush.linearGradient(listOf(body, body))
    val neck = p(50f, 31f)
    val hips = p(50f, 62f)
    if (!ghost) {
        // Body, the other arm and the legs.
        bone(b, neck, hips, w)
        bone(b, p(38f, 34f), p(62f, 34f), w)
        bone(b, p(38f, 34f), p(35f, 48f), w)
        bone(b, p(35f, 48f), p(34f, 61f), w)
        bone(b, p(44f, 62f), p(56f, 62f), w)
        bone(b, p(44f, 62f), p(42f, 93f), w)
        bone(b, p(56f, 62f), p(58f, 93f), w)
    }
    // The head, tilting from the neck.
    val tilt = pose.head * PI.toFloat() / 180f
    val head = Offset(neck.x + sin(tilt) * 10f * u, neck.y - cos(tilt) * 10f * u)
    if (!ghost) bone(b, neck, Offset(neck.x + sin(tilt) * 3f * u, neck.y - cos(tilt) * 3f * u), w)
    drawCircle(body, 7.5f * u, head, style = Stroke(if (ghost) 1.6f * u else w))
    // The face, for a head that turns: the eyes and nose slide towards the side it turns to.
    val face = pose.turn * 2.6f * u
    val chin = Offset(head.x + 2f * u + face, head.y + 6.5f * u)
    if (ring && !ghost) {
        drawCircle(body, 1.2f * u, Offset(head.x - 2.8f * u + face, head.y - 1.2f * u))
        drawCircle(body, 1.2f * u, Offset(head.x + 2.8f * u + face, head.y - 1.2f * u))
        bone(b, Offset(head.x + face * 1.2f, head.y + 0.5f * u), Offset(head.x + face * 1.5f + 0.6f * u, head.y + 2.6f * u), 1.2f * u)
    }
    // The arm that glides: shoulder, elbow, wrist, fingertips.
    val shoulder = p(62f, 34f + pose.shoulderDrop)
    val elbow = at(shoulder, pose.upper, 16f * u)
    val wrist = at(elbow, pose.fore, 14f * u)
    val tip = at(wrist, pose.hand, 6f * u)
    val armBrush = limb ?: b
    val aw = if (ghost) 1.6f * u else w * 1.15f
    bone(armBrush, shoulder, elbow, aw)
    bone(armBrush, elbow, wrist, aw)
    bone(armBrush, wrist, tip, aw)
    if (!ghost) drawCircle(armBrush, 1.9f * u, wrist)
    if (ring) {
        drawCircle(armBrush, 2.2f * u, tip, style = Stroke(1.4f * u))
        bone(armBrush, tip, chin, 1.6f * u)
    }
}

private fun DrawScope.drawLegFigure(pose: LegPose, p: (Float, Float) -> Offset, u: Float, body: Color, limb: Brush?, ghost: Boolean) {
    val w = 3.2f * u
    val b = Brush.linearGradient(listOf(body, body))
    val hip = p(40f, 58f)
    val knee = p(62f, 58f)
    if (!ghost) {
        // The chair.
        val chair = Brush.linearGradient(listOf(body.copy(alpha = 0.35f), body.copy(alpha = 0.35f)))
        bone(chair, p(28f, 63f), p(60f, 63f), 2f * u)
        bone(chair, p(30f, 63f), p(30f, 94f), 2f * u)
        bone(chair, p(58f, 63f), p(58f, 94f), 2f * u)
        bone(chair, p(28f, 63f), p(28f, 30f), 2f * u)
        // The other leg, resting bent, behind.
        val rest = Brush.linearGradient(listOf(body.copy(alpha = 0.45f), body.copy(alpha = 0.45f)))
        bone(rest, p(42f, 59f), p(60f, 60f), w)
        bone(rest, p(60f, 60f), p(60f, 85f), w)
        bone(rest, p(60f, 85f), p(68f, 85f), w)
        // Trunk, sitting tall, and the arm resting on the thigh.
        bone(b, hip, p(42f, 32f), w)
        bone(b, p(42f, 33f), p(46f, 46f), w)
        bone(b, p(46f, 46f), p(55f, 55f), w)
    }
    // The head, nodding from the neck: chin down to the chest, or up to look at the ceiling.
    // The eye shows where it looks.
    val neck = p(43f, 30f)
    val head = at(neck, -90f + pose.gaze * 0.5f, 9f * u)
    if (!ghost) bone(b, p(42f, 32f), neck, w)
    drawCircle(body, 7f * u, head, style = Stroke(if (ghost) 1.6f * u else w))
    drawCircle(body, (if (ghost) 1f else 1.5f) * u, at(head, pose.gaze, 3.8f * u))
    // The leg that glides: hip, knee, ankle, toes.
    val ankle = at(knee, pose.shin, 22f * u)
    val toes = at(ankle, pose.foot, 8f * u)
    val legBrush = limb ?: b
    val lw = if (ghost) 1.6f * u else w * 1.15f
    if (!ghost) bone(legBrush, hip, knee, lw)
    bone(legBrush, knee, ankle, lw)
    bone(legBrush, ankle, toes, lw)
    if (!ghost) drawCircle(legBrush, 1.9f * u, ankle)
}
