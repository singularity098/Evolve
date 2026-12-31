package io.github.singularity098.evolve.ui

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

// The person who shows the nerve glides: a jointed body made of tapered rods, in centimetres,
// posed by the same start and end as each glide's written steps. GlideGlass.kt draws the body as
// glass, Glides.kt the nerve in it, and GlideClose.kt has the hand or foot from close by. No Android
// here, only the maths.

/** A point or a direction: x to the picture's right, y up, z towards you. */
internal data class Vec(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec) = Vec(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec) = Vec(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec(x * s, y * s, z * s)
    infix fun dot(o: Vec) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec) = Vec(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    val length get() = sqrt(this dot this)
    fun unit() = this * (1f / max(length, 1e-6f))

    /** Turned by [angle] (radians) about [axis], a unit vector. */
    fun turned(axis: Vec, angle: Float) =
        this * cos(angle) + (axis cross this) * sin(angle) + axis * ((axis dot this) * (1 - cos(angle)))
}

internal val AxisX = Vec(1f, 0f, 0f)
private val AxisZ = Vec(0f, 0f, 1f)

internal fun rad(degrees: Float) = degrees * PI.toFloat() / 180f
internal fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
internal fun mix(a: Vec, b: Vec, t: Float) = a + (b - a) * t

/** What a rod belongs to: the limb that glides is lit more, the chair less. */
internal enum class Part { BODY, LIMB, CHAIR }

/**
 * A tapered rod from [a] to [b]; [blend] is how softly it melts into its neighbours, and [served]
 * (0 to 1) how much of its feeling is the nerve's, which lights it.
 */
internal class Rod(val a: Vec, val b: Vec, val ra: Float, val rb: Float, val part: Part, val blend: Float, val served: Float = 0f)

/** A nerve, or a branch of one, through [points], with [beads] on it that slide by [slide] of its length. */
internal class Nerve(val points: List<Vec>, val beads: Int, val slide: Float)

/** The end of the limb that glides, for the view from close by: which way its fingers (or toes) and its palm (or sole) point. */
internal class LimbEnd(val upper: Vec, val joint: Vec, val fingers: Vec, val palm: Vec, val curl: Float, val reach: Float)

/**
 * A posed body. The rods are in [groups] that melt together within each group only, so a hand
 * near the face doesn't. The nerve of the whole body runs from the neck (or the low back) to the
 * fingers (or the sole), and [reach] is how far through the glide it is, 0 to 1. It [fades] out
 * towards the bottom where the figure is cut off.
 */
internal class GlideBody(
    val groups: List<List<Rod>>, val nerves: List<Nerve>, val seated: Boolean, val fades: Boolean, val reach: Float,
    val end: LimbEnd,
)

/** All that moves repeats in this many seconds (a glide is 4, the slow turn of the view 14). */
internal const val GLIDE_LOOP_SECS = 28

private const val GLIDE_SECS = 4f

/** Starts and stops as an unhurried limb does. */
private fun ease(x: Float): Float {
    val p = x.coerceIn(0f, 1f)
    return p * p * p * (p * (6 * p - 15) + 10)
}

/** How far through a glide it is at [t] seconds: two seconds out, two back, resting a moment at each end. */
internal fun glideReach(t: Float): Float {
    val p = ((t % GLIDE_SECS) + GLIDE_SECS) % GLIDE_SECS
    return when {
        p < 1.8f -> ease(p / 1.8f)
        p < 2f -> 1f
        p < 3.8f -> 1f - ease((p - 2f) / 1.8f)
        else -> 0f
    }
}

/** Which way it's going and how fast, about -1 to 1. */
internal fun glideSpeed(t: Float) = (glideReach(t + 0.05f) - glideReach(t - 0.05f)) * 10f

/** Where a glide is seen from. [half] is half the height of the view, in centimetres. */
internal class GlideCamera(val centre: Vec, val half: Float, yaw: Float, pitch: Float) {
    val toEye = Vec(sin(yaw) * cos(pitch), sin(pitch), cos(yaw) * cos(pitch))
    val right = Vec(cos(yaw), 0f, -sin(yaw))
    val up = toEye cross right
}

/**
 * A view of [centre] that has room for [wide] centimetres to each side and [tall] above and below, on
 * a canvas [aspect] as wide as it's high. The middle is [side] to the right of [centre], and [top],
 * if given, is how far above it the picture ends: any height to spare is below.
 */
internal fun framed(
    centre: Vec, yaw: Float, pitch: Float, aspect: Float, wide: Float, tall: Float, side: Float = 0f, top: Float? = null,
): GlideCamera {
    val half = max(tall, wide / aspect)
    val c = GlideCamera(centre, half, yaw, pitch)
    return GlideCamera(centre + c.right * side + c.up * (if (top != null) top - half else 0f), half, yaw, pitch)
}

/**
 * The view of glide [id] at [t] seconds, turning slowly a little to each side so the depth shows, on
 * a canvas [aspect] as wide as it's high. All of the glide just fits across it.
 */
internal fun glideCamera(id: String, t: Float, aspect: Float): GlideCamera {
    val sway = 7f * sin(t * 2 * PI.toFloat() / 14f)
    fun see(yaw: Float, pitch: Float, centre: Vec, wide: Float, tall: Float, side: Float, top: Float) =
        framed(centre, rad(yaw + sway), rad(pitch), aspect, wide, tall, side, top)
    return when (id) {
        "median" -> see(14f, 4f, Vec(28f, 39f, 0f), 58f, 42f, 1.6f, 45f)
        "ulnar" -> see(14f, 3f, Vec(27f, 47f, 0f), 58f, 50f, 3.2f, 48f)
        "radial" -> see(42f, 5f, Vec(4f, 24f, 0f), 36f, 57f, 7.8f, 57f)
        else -> see(-70f, 6f, Vec(0f, 15f, 24f), 58f, 71f, 8f, 66f)
    }
}

/** Where a limb of two bones, from [a] to [b], bends: towards [pole]. */
private fun joint(a: Vec, b: Vec, upper: Float, lower: Float, pole: Vec): Vec {
    val d = (b - a).length.coerceIn(1f, upper + lower - 0.05f)
    val u = (b - a).unit()
    val x = (upper * upper - lower * lower + d * d) / (2 * d)
    val side = (pole - u * (pole dot u)).unit()
    return a + u * x + side * sqrt(max(0f, upper * upper - x * x))
}

internal class Builder {
    val groups = List(7) { mutableListOf<Rod>() }
    fun rod(group: Int, a: Vec, b: Vec, ra: Float, rb: Float, part: Part, blend: Float, served: Float = 0f) {
        groups[group] += Rod(a, b, ra, rb, part, blend, served)
    }
}

/** What the nerve needs to know of the hand it ends in. */
private class Hand(val tips: List<Vec>, val thumb: Vec, val at: (Float, Float, Float) -> Vec)

/**
 * A hand at [wrist], its fingers towards [fingers] and its palm facing [palm]. [thumbSide] is 1 or -1:
 * which hand it is. [ok] holds the thumb and first finger in a ring.
 */
private fun Builder.hand(
    group: Int, wrist: Vec, fingers: Vec, palm: Vec, part: Part, thumbSide: Float, curl: Float, ok: Boolean,
): Hand {
    val d = fingers.unit()
    val n = (palm - d * (palm dot d)).unit()
    val s = (d cross n) * thumbSide
    val at = { x: Float, y: Float, z: Float -> wrist + d * x + s * y + n * z }
    rod(group, at(1f, -1.4f, 0f), at(7.4f, -2.5f, 0f), 1.9f, 1.75f, part, 1f)
    rod(group, at(1f, 1.2f, 0f), at(7.6f, 2.3f, 0f), 1.95f, 1.75f, part, 1.5f)
    val fan = if (ok) floatArrayOf(-0.34f, -0.16f, 0.03f) else floatArrayOf(-0.07f, -0.02f, 0.03f, 0.08f)
    val lengths = floatArrayOf(5.6f, 7.2f, 7.8f, 7f)
    val bend = curl * if (ok) 0.4f else 1f
    val tips = fan.mapIndexed { i, f ->
        val dir = d * cos(f) + s * sin(f)
        val root = at(7.4f, -3.2f + i * 2.1f, 0f)
        val knuckle = root + dir * (lengths[i] * 0.55f * cos(bend)) + n * (lengths[i] * 0.55f * sin(bend))
        val tip = knuckle + dir * (lengths[i] * 0.5f * cos(bend * 2)) + n * (lengths[i] * 0.5f * sin(bend * 2))
        rod(group, root, knuckle, 1.12f, 1f, part, 0.5f)
        rod(group, knuckle, tip, 1f, 0.8f, part, 0.5f)
        tip
    }
    if (ok) {
        val first = okFinger(at)
        rod(group, first.root, first.first, 1.12f, 1f, part, 0.5f)
        rod(group, first.first, first.second, 1f, 0.95f, part, 0.3f)
        rod(group, first.second, first.tip, 0.95f, 0.85f, part, 0.3f)
        val thumb = okThumb(at)
        rod(group, thumb.root, thumb.first, 1.6f, 1.2f, part, 0.8f)
        rod(group, thumb.first, thumb.second, 1.15f, 1.05f, part, 0.4f)
        rod(group, thumb.second, thumb.tip, 1.05f, 0.9f, part, 0.3f)
    } else {
        rod(group, at(2.4f, 2.8f, 0.4f), at(5.6f, 5.2f, 1f), 1.5f, 1.2f, part, 0.8f)
        rod(group, at(5.6f, 5.2f, 1f), at(9f, 5.6f, 1.6f), 1.15f, 0.9f, part, 0.4f)
    }
    return Hand(tips, at(9f, 5.6f, 1.6f), at)
}

/** A hand at rest, in fewer pieces. */
private fun Builder.restingHand(wrist: Vec, fingers: Vec, palm: Vec, thumbSide: Float) {
    val d = fingers.unit()
    val n = (palm - d * (palm dot d)).unit()
    val s = (d cross n) * thumbSide
    fun at(x: Float, y: Float, z: Float) = wrist + d * x + s * y + n * z
    rod(3, at(1f, -1.4f, 0f), at(7.4f, -2.5f, 0f), 1.9f, 1.75f, Part.BODY, 1f)
    rod(3, at(1f, 1.2f, 0f), at(7.6f, 2.3f, 0f), 1.95f, 1.75f, Part.BODY, 1.5f)
    rod(3, at(7.4f, -2.2f, 0.1f), at(14f, -1.6f, 2.2f), 1.5f, 1.1f, Part.BODY, 1.2f)
    rod(3, at(7.6f, 1.5f, 0.1f), at(15.2f, 1.2f, 2.4f), 1.6f, 1.1f, Part.BODY, 1.2f)
    rod(3, at(2.4f, 2.8f, 0.4f), at(8f, 4.8f, 1.8f), 1.4f, 1f, Part.BODY, 1f)
}

/** The body doing glide [id] (median, ulnar, radial or sciatic) at [t] seconds. */
internal fun glideBody(id: String, t: Float): GlideBody {
    // The wrist and then the head follow a moment behind the arm, as they do in life.
    val reach = glideReach(t)
    val wristReach = glideReach(t - 0.09f)
    val headReach = glideReach(t - 0.14f)
    val breath = sin(t * 2 * PI.toFloat() / GLIDE_SECS) * 0.35f
    val seated = id == "sciatic"
    val b = Builder()
    val body = Part.BODY
    val limb = Part.LIMB

    // The trunk.
    b.rod(0, Vec(-6.6f, 35f, 0.2f + breath * 0.4f), Vec(-5.6f, 17f, 0f), 9.2f + breath, 7.6f, body, 1f)
    b.rod(0, Vec(6.6f, 35f, 0.2f + breath * 0.4f), Vec(5.6f, 17f, 0f), 9.2f + breath, 7.6f, body, 5f)
    b.rod(0, Vec(-12.5f, 44.6f, -1.6f), Vec(12.5f, 44.6f, -1.6f), 4.6f, 4.6f, body, 5f)
    b.rod(0, Vec(-6f, 37f, 3.6f + breath), Vec(6f, 37f, 3.6f + breath), 5.6f, 5.6f, body, 6f)
    b.rod(0, Vec(-3.8f, 12f, 0.2f), Vec(3.8f, 12f, 0.2f), 8.3f, 8.3f, body, 8f)
    b.rod(0, Vec(-6.6f, 1f, -0.6f), Vec(6.6f, 1f, -0.6f), 9.6f, 9.6f, body, 5f)

    // The head: tilting towards (+) or away from the arm that glides, or nodding. The neck takes half.
    val tilt = when (id) {
        "median" -> lerp(-20f, 24f, headReach)
        "ulnar" -> lerp(-14f, 24f, headReach)
        "radial" -> lerp(-16f, 24f, headReach)
        else -> 0f
    }
    val nod = if (seated) lerp(34f, -32f, headReach) else 0f
    fun turn(v: Vec, share: Float) = v.turned(AxisZ, -rad(tilt) * share).turned(AxisX, rad(nod) * share)
    val neck = Vec(0f, 45f, -2f)
    val pivot = neck + turn(Vec(0f, 10f, 1.4f), 0.55f)
    fun head(x: Float, y: Float, z: Float) = pivot + turn(Vec(x, y, z), 1f)
    fun head(v: Vec) = pivot + turn(v, 1f)
    b.rod(0, neck + Vec(0f, -1f, 0f), head(0f, 3.5f, -1.4f), 5.3f, 4.7f, body, 5f)
    for (s in floatArrayOf(-1f, 1f)) b.rod(0, Vec(s * 3, 50f, -2.6f), Vec(s * 13, 45f, -2.4f), 3f, 3.2f, body, 5f)
    b.rod(1, head(0f, 12f, -2.6f), head(0f, 11.6f, 1f), 8.4f, 7.9f, body, 1f)
    b.rod(1, head(0f, 10.8f, 2f), head(0f, 2.6f, 4.4f), 7.3f, 3.9f, body, 9f)
    b.rod(1, head(0f, 9.4f, 8.6f), head(0f, 6.8f, 10f), 0.6f, 1f, body, 1.6f)
    b.rod(1, head(-8f, 9.6f, -0.6f), head(-7.6f, 6.8f, 0f), 1.5f, 0.9f, body, 0.8f)
    b.rod(1, head(8f, 9.6f, -0.6f), head(7.6f, 6.8f, 0f), 1.5f, 0.9f, body, 0.8f)

    val nerve: List<Vec>
    val end: LimbEnd
    if (!seated) {
        // The arm at rest.
        val restShoulder = Vec(-17.6f, 43.6f, -1.6f)
        val restElbow = restShoulder + Vec(-0.17f, -0.98f, -0.05f).unit() * 28f
        val restWrist = restElbow + Vec(0.03f, -0.985f, 0.16f).unit() * 25f
        b.rod(0, restShoulder, restElbow, 5.5f, 3.9f, body, 3f)
        b.rod(3, restElbow, restWrist, 3.9f, 2.5f, body, 1f)
        b.rod(3, mix(restElbow, restWrist, 0.14f), mix(restElbow, restWrist, 0.36f), 3.5f, 3.6f, body, 4f)
        b.restingHand(restWrist, Vec(0.04f, -0.98f, 0.18f), Vec(1f, 0f, -0.1f), 1f)

        // The arm that glides. Angles are as the eye sees them: 0 points right, 90 down.
        fun dir(degrees: Float) = Vec(cos(rad(degrees)), -sin(rad(degrees)), 0f)
        var shoulder = Vec(17.6f, 43.6f, -1.6f)
        val elbow: Vec
        val wrist: Vec
        val fingers: Vec
        val palm: Vec
        val curl: Float
        when (id) {
            "median" -> {
                // Elbow bent, head away → elbow straight, wrist and fingers back, head towards the arm.
                elbow = shoulder + dir(12f) * 28f
                wrist = elbow + dir(lerp(-75f, 12f, reach)) * 25f
                fingers = dir(lerp(-75f, 80f, wristReach))
                palm = Vec(-fingers.y, fingers.x, 0f)
                curl = lerp(0.3f, -0.12f, wristReach)
            }
            "radial" -> {
                // By the side → turned in, wrist bent (the waiter's tip), eased back, head towards the arm.
                shoulder += Vec(0f, -2.6f * reach, 0f)
                elbow = shoulder + (dir(lerp(78f, 66f, reach)) + Vec(0f, 0f, -0.34f * reach)).unit() * 28f
                val fore = (dir(lerp(80f, 68f, reach)) + Vec(0f, 0f, lerp(0.1f, -0.36f, reach))).unit()
                wrist = elbow + fore * 25f
                val inward = Vec(-1f, 0f, 0f).turned(fore, rad(-68f * reach))
                val across = (inward - fore * (inward dot fore)).unit()
                val bend = rad(lerp(4f, 72f, wristReach))
                fingers = fore * cos(bend) + across * sin(bend)
                palm = across * cos(bend) - fore * sin(bend)
                curl = lerp(0.25f, 0.32f, wristReach)
            }
            else -> {
                // As in the NHS leaflet's photos (see glides.rs): the arm straight out to the side, palm up → the
                // elbow folds over the top and the wrist turns, until the "OK" is round the eye and the other
                // fingers point down the cheek.
                val d = Vec(-0.62f, -0.78f, 0.04f).unit()
                val facing = Vec(0.12f, 0f, -1f)
                val n = (facing - d * (facing dot d)).unit()
                val eye = Vec(3.6f, 9.4f, 10.4f)
                val atFace = head(eye - d * 8.6f - (n cross d) * 5.4f - n * 3f)
                val bent = joint(shoulder, atFace, 28f, 25f, Vec(1f, 0.55f, 0.05f))
                val upper = (bent - shoulder).unit()
                val along = turn(d, 1f)
                val fore = (atFace - bent).unit()
                // Each part swings up and over: its angle as the eye sees it (90 is up), and how far it leans out.
                fun angle(v: Vec) = atan2(v.y, v.x).let { if (it < -0.6f) it + 2 * PI.toFloat() else it }
                fun swung(angle: Float, z: Float) = sqrt(max(0f, 1 - z * z)).let { Vec(cos(angle) * it, sin(angle) * it, z) }
                val midway = sin(PI.toFloat() * reach)
                elbow = shoulder + swung(lerp(rad(-9f), angle(upper), reach), lerp(0.05f, upper.z, reach)) * 28f
                wrist = elbow + swung(lerp(rad(-5f), angle(fore), reach), lerp(0.06f, fore.z, reach) + 0.3f * midway) * 25f
                val across = lerp(rad(-7f), angle(along), wristReach)
                fingers = swung(across, lerp(0.04f, along.z, wristReach) + 0.22f * sin(PI.toFloat() * wristReach))
                palm = mix(Vec(-sin(across), cos(across), 0f), turn(n, 1f), ease((wristReach - 0.25f) / 0.75f)).unit()
                curl = 0.22f
            }
        }
        b.rod(0, shoulder, elbow, 5.5f, 3.9f, limb, 3f)
        b.rod(2, elbow, wrist, 3.9f, 2.5f, limb, 1f)
        b.rod(2, mix(elbow, wrist, 0.14f), mix(elbow, wrist, 0.36f), 3.5f, 3.6f, limb, 4f)
        val hand = b.hand(2, wrist, fingers, palm, limb, -1f, curl, ok = id == "ulnar")
        nerve = armNerve(id, shoulder, elbow, wrist, hand)
        end = LimbEnd(elbow, wrist, fingers, palm, curl, wristReach)

        // The thighs; the views end above the knees.
        for (s in floatArrayOf(-1f, 1f)) b.rod(0, Vec(s * 8.6f, -3f, -0.4f), Vec(s * 9.4f, -45f, 0.6f), 8.6f, 5.6f, body, 3f)
    } else {
        // Knee bent, toes away, chin down → knee straight, toes pulled up, looking up.
        val hip = Vec(-8.8f, -2.5f, 0f)
        val knee = Vec(-9.6f, -3f, 42f)
        val kneeAngle = rad(lerp(90f, 8f, reach))
        val shin = Vec(0f, -sin(kneeAngle), cos(kneeAngle))
        val ankle = knee + shin * 40f
        val footAngle = rad(lerp(52f, -100f, wristReach))
        val foot = Vec(0f, -sin(footAngle), cos(footAngle))
        b.rod(0, hip, knee, 8.6f, 5.7f, limb, 3f)
        b.rod(4, knee, ankle, 5.6f, 3.2f, limb, 1f)
        b.rod(4, knee + shin * 4f, knee + shin * 19f, 5.5f, 4f, limb, 2f)
        val sole = (shin - foot * (shin dot foot)).unit()
        val heel = ankle + sole * 3f
        b.rod(4, heel - foot * 2.6f, heel + foot * 14.5f, 3.1f, 2.3f, limb, 1.2f)
        b.rod(4, ankle, ankle + foot * 8f + sole * 2.4f, 3f, 2.4f, limb, 2f)
        nerve = legNerve(hip, knee, ankle, heel, heel + foot * 16f)
        end = LimbEnd(knee, ankle, foot, sole, 0f, wristReach)

        // The other leg, its foot flat.
        val hip2 = Vec(8.8f, -2.5f, 0f)
        val knee2 = Vec(9.6f, -4f, 41f)
        val ankle2 = Vec(9.8f, -44f, 41f)
        val down = Vec(0f, -1f, 0f)
        b.rod(0, hip2, knee2, 8.6f, 5.7f, body, 3f)
        b.rod(5, knee2, ankle2, 5.5f, 3.2f, body, 1f)
        b.rod(5, knee2 + down * 4f, knee2 + down * 19f, 5.4f, 4f, body, 2f)
        b.rod(5, ankle2 + Vec(0f, -3.2f, -2f), ankle2 + Vec(0f, -4.2f, 14f), 3.2f, 2.4f, body, 1.5f)
        // Hands resting on the thighs.
        for (s in floatArrayOf(-1f, 1f)) {
            val shoulder = Vec(s * 17.6f, 43.6f, -1.6f)
            val wrist = Vec(s * 11.5f, 6.4f, 24f)
            val elbow = joint(shoulder, wrist, 28f, 25f, Vec(s * 0.7f, -0.2f, -1f))
            b.rod(0, shoulder, elbow, 5.5f, 3.9f, body, 3f)
            b.rod(3, elbow, wrist, 3.9f, 2.5f, body, 1f)
            b.restingHand(wrist, Vec(-s * 0.15f, -0.12f, 1f), Vec(0f, -1f, 0f), -s)
        }
        // The chair (its seat is drawn by GlideGlass).
        for (x in floatArrayOf(-15f, 15f)) {
            for (z in floatArrayOf(-12f, 24f)) {
                b.rod(6, Vec(x * 0.9f, -16f, z * 0.92f), Vec(x * 1.12f, -50.5f, z * 1.12f - 1f), 1.5f, 1.1f, Part.CHAIR, 0.5f)
            }
            b.rod(6, Vec(x, -14f, -13f), Vec(x, 30f, -19f), 1.5f, 1.4f, Part.CHAIR, 0.5f)
        }
        for (y in floatArrayOf(16f, 28f)) b.rod(6, Vec(-15f, y, -17.4f), Vec(15f, y, -18.8f), 1.9f, 1.9f, Part.CHAIR, 0.5f)
    }
    return GlideBody(b.groups, listOf(Nerve(nerve, 15, 0.085f)), seated, fades = !seated, reach, end)
}

/** The nerve an arm glide is named for, from the neck to the fingers it serves. */
private fun armNerve(id: String, shoulder: Vec, elbow: Vec, wrist: Vec, hand: Hand): List<Vec> {
    val upper = elbow - shoulder
    val fore = wrist - elbow
    fun up(s: Float, x: Float, y: Float, z: Float) = shoulder + upper * s + Vec(x, y, z)
    val root = listOf(Vec(1.6f, 53f, -2f), Vec(6f, 47.5f, -1f), Vec(12f, 42.6f, 0f))
    return root + when (id) {
        "median" -> {
            // Through the crook of the elbow, which there is less of as the arm straightens.
            val across = fore cross upper
            val bent = (across.length / (fore.length * upper.length) * 4f).coerceAtMost(1f)
            val inner = (across.unit() cross fore).unit() * bent
            listOf(up(0.12f, 0f, -2f, 1f), up(0.55f, 0f, -1.4f, 1f), elbow - inner, elbow + fore * 0.4f, wrist, hand.at(6f, 0f, 0f), hand.tips[2])
        }
        "ulnar" -> listOf(
            up(0.12f, 0f, -2f, 1f), up(0.6f, 1f, -1.6f, 0f),
            // Round the back of the elbow, the "funny bone"; under it when the arm is straight.
            elbow + (upper.unit() - fore.unit() + Vec(0f, -0.35f, -0.1f)).unit() * 2.4f,
            elbow + fore * 0.4f + upper.unit() * 1.6f, wrist + upper.unit() * 0.8f, hand.at(6f, -2.8f, 0f), hand.tips[0],
        )
        else -> listOf(
            up(0.15f, 1f, -1f, -2.6f), up(0.5f, 2.2f, 0f, -2.2f), up(0.85f, 2.6f, 0f, 0.6f),
            elbow + fore * 0.35f + Vec(1.8f, 0f, 0.8f), wrist + Vec(0.8f, 0f, 0.8f), hand.at(4f, 2.4f, -1.2f), hand.thumb,
        )
    }
}

/** The sciatic nerve, from the low back down the back of the leg to the sole. */
private fun legNerve(hip: Vec, knee: Vec, ankle: Vec, heel: Vec, toe: Vec): List<Vec> {
    val shin = (ankle - knee).unit()
    val across = (shin cross AxisX).unit()
    val back = if (across.y < 0 || across.z < 0) across else across * -1f
    return listOf(
        Vec(-1.5f, 20f, -7f), Vec(-4f, 8f, -8f), Vec(-8.5f, -4f, -7.5f), Vec(-9f, -7.8f, 6f), Vec(-9.3f, -7.2f, 26f),
        knee + Vec(0f, -4.4f, -1f), knee + shin * 12f + back * 3.4f, knee + shin * 28f + back * 2.2f,
        ankle + shin + back * 1.4f, mix(heel, toe, 0.45f), mix(heel, toe, 0.85f),
    )
}

/** [n] points evenly spaced along a smooth line through [p] (Catmull-Rom). */
internal fun evenly(p: List<Vec>, n: Int): List<Vec> {
    val fine = ArrayList<Vec>(p.size * 14)
    for (i in 0 until p.size - 1) {
        val b = p[i]
        val d = p[i + 1]
        val a = p.getOrElse(i - 1) { b }
        val e = p.getOrElse(i + 2) { d }
        for (j in 0 until 14) {
            val x = j / 14f
            fine += (b * 2f + (d - a) * x + (a * 2f - b * 5f + d * 4f - e) * (x * x) + (b * 3f - a - d * 3f + e) * (x * x * x)) * 0.5f
        }
    }
    fine += p.last()
    val far = FloatArray(fine.size)
    for (i in 1 until fine.size) far[i] = far[i - 1] + (fine[i] - fine[i - 1]).length
    var j = 0
    return List(n) { i ->
        val at = far.last() * i / (n - 1)
        while (j < fine.size - 2 && far[j + 1] < at) j++
        mix(fine[j], fine[j + 1], ((at - far[j]) / max(far[j + 1] - far[j], 1e-6f)).coerceIn(0f, 1f))
    }
}
