package io.github.singularity098.evolve.ui

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// The hand or foot at the end of a glide, from close by: how it's held as the glide goes, where the
// nerve and its branches run in it, and, lit, the fingers and the side that nerve serves. It's posed
// just as the whole figure is (GlideBody.kt), with more to it. No Android here, only the maths.
//
// Which nerve serves what is as anatomy books have it: the median the palm side of the thumb, first
// two fingers and the near half of the ring finger; the ulnar the little finger and the other half;
// the radial the back of the hand on the thumb side, but not the fingertips; the sciatic, through its
// tibial and peroneal branches, all of the foot but a strip along its inner edge.

/** The hand or foot of [whole], the body doing glide [id]. */
internal fun glideClose(id: String, whole: GlideBody): GlideBody = if (id == "sciatic") closeFoot(whole) else closeHand(id, whole)

/** Follows the hand or foot of [whole], swaying a little as the whole view does, on a canvas [aspect] as wide as it's high. */
internal fun closeCamera(id: String, whole: GlideBody, t: Float, aspect: Float): GlideCamera {
    val sway = 9f * sin(t * 2 * PI.toFloat() / 14f)
    val e = whole.end
    fun see(yaw: Float, pitch: Float, wide: Float, tall: Float, side: Float, out: Float = 0f) =
        framed(e.joint + e.fingers.unit() * 6f + e.palm.unit() * out, rad(yaw + sway), rad(pitch), aspect, wide, tall, side)
    return when (id) {
        "median" -> see(52f, 12f, 11f, 13f, 1.7f)
        "ulnar" -> see(22f, 32f, 12.8f, 13f, 0f)
        "radial" -> see(35f, 22f, 9.7f, 12.5f, -1.7f)
        else -> see(-48f, 4f, 14.2f, 16f, 1.5f, out = 2f)
    }
}

/** A finger's middle line: its root, its two joints and its tip. */
internal class Finger(val root: Vec, val first: Vec, val second: Vec, val tip: Vec) {
    fun along(side: Vec, upTo: Int = 3) = listOf(root, first, second, tip).take(upTo + 1).map { it + side }
}

/** The first finger of a hand that makes an "OK"; [at] places a point on the hand (along it, towards the thumb, out of the palm). */
internal fun okFinger(at: (Float, Float, Float) -> Vec) =
    Finger(at(7.6f, 3.1f, 0.2f), at(11.4f, 4f, 0.9f), at(12.4f, 6.3f, 1.3f), at(11.1f, 8.2f, 1.4f))

/** And its thumb, whose tip meets the finger's. */
internal fun okThumb(at: (Float, Float, Float) -> Vec) =
    Finger(at(1.7f, 2.3f, 0.5f), at(4.4f, 5.1f, 0.9f), at(6.9f, 7.9f, 1.3f), at(9.7f, 9f, 1.4f))

private fun closeHand(id: String, whole: GlideBody): GlideBody {
    val e = whole.end
    val ok = id == "ulnar"
    val limb = Part.LIMB
    val b = Builder()
    val d = e.fingers.unit()
    val n = (e.palm - d * (e.palm dot d)).unit()
    // Towards the thumb: the arm that glides is the one on the picture's right.
    val s = (d cross n) * -1f
    fun at(x: Float, y: Float, z: Float) = e.joint + d * x + s * y + n * z

    // The forearm, flat towards the wrist, and the hand.
    val fore = (e.joint - e.upper).unit()
    for (y in floatArrayOf(-1f, 1f)) b.rod(2, e.upper + s * (y * 0.8f), e.joint + s * (y * 0.75f), 3.2f, 1.95f, limb, 2f)
    val back = if (id == "radial") 0.45f else 0f
    b.rod(2, at(0.6f, -1.2f, 0f), at(7f, -3f, 0f), 1.7f, 1.2f, limb, 1.5f, if (id == "ulnar") 0.6f else 0f)
    b.rod(2, at(0.6f, -0.3f, 0f), at(7.5f, -1f, 0f), 1.75f, 1.25f, limb, 1.5f)
    b.rod(2, at(0.6f, 0.5f, 0f), at(7.7f, 1.1f, 0f), 1.75f, 1.3f, limb, 1.5f, back)
    b.rod(2, at(0.6f, 1.1f, 0f), at(7.5f, 3.1f, 0f), 1.75f, 1.25f, limb, 1.5f, back)

    // The fingers, from the little one to the first.
    val fan = if (ok) floatArrayOf(-0.3f, -0.13f, 0.04f) else floatArrayOf(-0.13f, -0.04f, 0.03f, 0.1f)
    val lengths = floatArrayOf(6f, 7.7f, 8.3f, 7.4f)
    val bend = e.curl * if (ok) 0.4f else 1f
    val fingers = fan.mapIndexed { i, f ->
        val dir = d * cos(f) + s * sin(f)
        // Each joint bends as much again.
        fun go(from: Vec, share: Float, joint: Int) =
            from + dir * (lengths[i] * share * cos(bend * joint * 0.8f)) + n * (lengths[i] * share * sin(bend * joint * 0.8f))
        val root = at(if (i == 0) 7f else 7.7f, -3.1f + i * 2.1f, 0f)
        val first = go(root, 0.46f, 1)
        val second = go(first, 0.3f, 2)
        Finger(root, first, second, go(second, 0.24f, 3))
    }
    // How much of a finger's feeling is this nerve's, on the side away from the thumb and the side towards it.
    fun served(finger: Int): Pair<Float, Float> = when (id) {
        "median" -> when (finger) { 0 -> 0f to 0f; 1 -> 0f to 1f; else -> 1f to 1f }
        "ulnar" -> when (finger) { 0 -> 1f to 1f; 1 -> 1f to 0f; else -> 0f to 0f }
        else -> if (finger >= 2) 1f to 1f else 0f to 0f
    }
    fingers.forEachIndexed { i, f ->
        val (far, near) = served(i)
        val thick = if (i == 0) 0.88f else 1f
        val joints = listOf(f.root, f.first, f.second, f.tip)
        for (j in 0 until 3) {
            // The radial's stop short of the fingertips.
            val lit = if (id == "radial" && j > 0) 0f else 1f
            val ra = (0.98f - 0.09f * j) * thick
            val rb = (0.9f - 0.1f * j) * thick
            if (far == near) {
                b.rod(2, joints[j], joints[j + 1], ra, rb, limb, 0.15f, far * lit)
            } else {
                // Two halves, side by side.
                b.rod(2, joints[j] - s * 0.22f, joints[j + 1] - s * 0.2f, ra - 0.2f, rb - 0.18f, limb, 0.18f, far * lit)
                b.rod(2, joints[j] + s * 0.22f, joints[j + 1] + s * 0.2f, ra - 0.2f, rb - 0.18f, limb, 0.18f, near * lit)
            }
        }
    }

    // The thumb, or the ring it makes with the first finger.
    val thumbServed = if (id == "ulnar") 0f else 1f
    val thumb: Finger
    if (ok) {
        // Each bends at its own joints and no more, and the tips meet.
        val first = okFinger(::at)
        thumb = okThumb(::at)
        b.rod(2, first.root, first.first, 1.02f, 0.95f, limb, 0.5f)
        b.rod(2, first.first, first.second, 0.95f, 0.88f, limb, 0.25f)
        b.rod(2, first.second, first.tip, 0.88f, 0.76f, limb, 0.25f)
        b.rod(2, thumb.root, thumb.first, 1.7f, 1.15f, limb, 0.9f)
        b.rod(2, thumb.first, thumb.second, 1.12f, 1f, limb, 0.3f)
        b.rod(2, thumb.second, thumb.tip, 1f, 0.82f, limb, 0.25f)
    } else {
        thumb = Finger(at(1.6f, 2.2f, 0.5f), at(4.8f, 5f, 1f), at(7.6f, 6.1f, 1.3f), at(10f, 6.4f, 1.5f))
        b.rod(2, thumb.root, thumb.first, 1.7f, 1.2f, limb, 0.9f, 0.7f * thumbServed)
        b.rod(2, thumb.first, thumb.second, 1.15f, 1f, limb, 0.4f, thumbServed)
        b.rod(2, thumb.second, thumb.tip, 1f, 0.82f, limb, 0.4f, if (id == "radial") 0f else thumbServed)
    }

    fun branch(vararg points: Vec, then: List<Vec>) = Nerve(points.toList() + then, 4, 0.12f)
    fun arm(x: Float, y: Float, z: Float) = e.joint - fore * x + s * y + n * z
    val nerves = when (id) {
        "median" -> {
            // Down the middle of the palm side, through the wrist, to the thumb and the fingers next to it.
            val fork = at(3f, 0.4f, 0.8f)
            listOf(
                Nerve(listOf(arm(15f, 0.1f, 0.6f), arm(6f, 0.1f, 0.8f), at(0.3f, 0.2f, 0.9f), fork), 6, 0.09f),
                branch(fork, at(3.7f, 2.4f, 1f), then = thumb.along(n * 0.4f).drop(1)),
                branch(fork, at(5.6f, 2.2f, 0.7f), then = fingers[3].along(n * 0.4f)),
                branch(fork, at(5.6f, 0.7f, 0.7f), then = fingers[2].along(n * 0.4f)),
                branch(fork, at(5.6f, -0.4f, 0.7f), then = fingers[1].along(n * 0.4f + s * 0.45f)),
            )
        }
        "ulnar" -> {
            // Down the little finger's side.
            val fork = at(3.2f, -1.9f, 0.7f)
            listOf(
                Nerve(listOf(arm(15f, -1.9f, 0.4f), arm(6f, -1.8f, 0.6f), at(0.3f, -1.7f, 0.7f), fork), 6, 0.09f),
                branch(fork, then = fingers[0].along(n * 0.4f)),
                branch(fork, at(5.6f, -2f, 0.7f), then = fingers[1].along(n * 0.4f - s * 0.45f)),
            )
        }
        else -> {
            // Round the thumb's side of the forearm to the back of the hand.
            val fork = at(1.2f, 1.7f, -1f)
            listOf(
                Nerve(listOf(arm(15f, 2.2f, 0.4f), arm(7f, 2.4f, -0.2f), arm(2f, 2.1f, -0.8f), fork), 6, 0.09f),
                branch(fork, at(2.6f, 3f, -0.9f), then = thumb.along(n * -0.6f, upTo = 2).drop(1)),
                branch(fork, at(4.6f, 2.5f, -1f), then = fingers[3].along(n * -0.7f, upTo = 1)),
                branch(fork, at(4.6f, 1.4f, -1f), then = fingers[2].along(n * -0.7f, upTo = 1)),
            )
        }
    }
    // By the face, the face: what the hand is held against says how to hold it.
    val head = if (ok) whole.groups[1] else emptyList()
    return GlideBody(listOf(head, b.groups[2]), nerves, seated = false, fades = false, whole.reach, e)
}

private fun closeFoot(whole: GlideBody): GlideBody {
    val e = whole.end
    val limb = Part.LIMB
    val b = Builder()
    val d = e.fingers.unit()
    val n = (e.palm - d * (e.palm dot d)).unit()
    // Towards the big toe and the other foot.
    val s = AxisX
    fun at(x: Float, y: Float, z: Float) = e.joint + d * x + s * y + n * z
    val shin = (e.joint - e.upper).unit()
    val front = (AxisX cross shin).let { if ((it dot d) < 0) it * -1f else it }.unit()
    fun leg(x: Float, y: Float, z: Float) = e.joint - shin * x + s * y + front * z

    b.rod(4, leg(26f, 0f, 0f), leg(0f, 0f, 0f), 5f, 2.7f, limb, 2f)
    b.rod(4, leg(0f, 2f, 0f), leg(-0.6f, 2.2f, 0f), 1.4f, 1.3f, limb, 1.2f)
    b.rod(4, leg(-0.6f, -2f, -0.3f), leg(-1.4f, -2.2f, -0.3f), 1.4f, 1.2f, limb, 1.2f, 0.5f)
    // The tendon at the back, the heel, the arch along the inner side and the outer edge.
    b.rod(4, leg(9f, 0f, -2.6f), at(-3.6f, 0f, 2f), 1.1f, 1.6f, limb, 2f)
    b.rod(4, at(-3.2f, 0f, 4f), at(-0.5f, 0f, 3.6f), 2.7f, 2.6f, limb, 1.6f, 0.7f)
    b.rod(4, at(0f, 0f, 0.4f), at(9f, 0.8f, 3.4f), 2.7f, 1.7f, limb, 2f, 0.3f)
    b.rod(4, at(1f, 1.2f, 3.4f), at(12.6f, 2.7f, 5f), 1.9f, 1.75f, limb, 1.6f)
    b.rod(4, at(4f, 0f, 3.8f), at(12.8f, 0.3f, 5f), 1.9f, 1.5f, limb, 1.4f, 0.7f)
    b.rod(4, at(-1f, -1f, 4.6f), at(11f, -2.7f, 5.4f), 1.9f, 1.4f, limb, 1.6f, 0.7f)

    // The toes, from the big one, pulled up or pointed with the foot.
    val up = lerp(-0.3f, 0.45f, e.reach)
    val rootX = floatArrayOf(14f, 14.2f, 13.6f, 12.8f, 11.8f)
    val rootY = floatArrayOf(2.9f, 1f, -0.6f, -2f, -3.3f)
    val lengths = floatArrayOf(5f, 4.6f, 4f, 3.5f, 2.9f)
    val toes = List(5) { i ->
        val fan = 0.05f - 0.04f * i
        val dir = (d * cos(fan) + s * sin(fan)) * cos(up) - n * sin(up)
        // The ends of the toes come back down a little.
        val end = (d * cos(fan) + s * sin(fan)) * cos(up - 0.45f) - n * sin(up - 0.45f)
        val root = at(rootX[i] - 0.6f, rootY[i], 5.2f)
        val first = root + dir * (lengths[i] * 0.55f)
        val tip = first + end * (lengths[i] * 0.45f)
        val r = if (i == 0) 1.3f else 0.88f - 0.03f * i
        b.rod(4, root, first, r, r * 0.95f, limb, 0.4f, 1f)
        b.rod(4, first, tip, r * 0.95f, r * 0.85f, limb, 0.3f, 1f)
        listOf(root, first, tip)
    }

    fun toe(i: Int, z: Float) = toes[i].map { it + n * z }
    // The tibial: down the back, round behind the inner ankle bone, and along the sole.
    val sole = at(0.6f, 1.2f, 4.6f)
    // The peroneal: down the outer front, and over the top.
    val top = at(3f, -0.8f, 0.6f)
    val nerves = listOf(
        Nerve(listOf(leg(22f, 0.4f, -2.6f), leg(10f, 1f, -2.2f), leg(2f, 2.1f, -2.3f), at(-1.6f, 2.2f, 2.4f), sole), 7, 0.08f),
        Nerve(listOf(sole, at(6f, 1.6f, 5.4f), at(10f, 2.2f, 6f)) + toe(0, 0.6f), 5, 0.1f),
        Nerve(listOf(sole, at(6f, 0.4f, 5.4f), at(10f, -0.2f, 6f)) + toe(2, 0.4f), 5, 0.1f),
        Nerve(listOf(sole, at(5f, -1.2f, 5.6f), at(9f, -2.4f, 6.2f)) + toe(4, 0.4f), 5, 0.1f),
        Nerve(listOf(leg(22f, -3f, 1.4f), leg(10f, -2.2f, 1.8f), leg(2f, -1.2f, 2.2f), top), 6, 0.08f),
        Nerve(listOf(top, at(7f, -0.6f, 1.6f), at(11f, 0.2f, 3f)) + toe(1, -0.5f), 5, 0.1f),
    )
    return GlideBody(listOf(b.groups[4]), nerves, seated = false, fades = false, whole.reach, e)
}
