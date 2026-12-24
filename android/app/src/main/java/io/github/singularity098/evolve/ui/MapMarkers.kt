package io.github.singularity098.evolve.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Shader
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import io.github.singularity098.evolve.core.WorkoutKind
import org.maplibre.android.maps.Style
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The "you are here" marker of a GPS activity, drawn as the activity: a plane, car or boat
 * seen from above, turned to its heading; a walker, runner, hiker or rider in a disc, facing
 * the way it's going (left or right), and on foot walking or running (or pedalling) while it moves.
 * Drawn once per map style as bitmaps on a 48 grid ([addImages]); the map only picks one.
 */
enum class Marker(val rotates: Boolean, val periodMs: Long) {
    PLANE(true, 0), CAR(true, 0), BOAT(true, 0),
    WALK(false, 1020), RUN(false, 660), HIKE(false, 1160), BIKE(false, 740);

    val animated get() = periodMs > 0

    companion object {
        fun of(kind: WorkoutKind): Marker? = when (kind) {
            WorkoutKind.PLANE -> PLANE
            WorkoutKind.DRIVE -> CAR
            WorkoutKind.BOAT -> BOAT
            WorkoutKind.WALK -> WALK
            WorkoutKind.RUN -> RUN
            WorkoutKind.HIKE -> HIKE
            WorkoutKind.BIKE -> BIKE
            else -> null
        }
    }
}

object MapMarkers {
    /** Poses in one stride, on foot (or one turn of the pedals): enough to look like movement, few enough to be easy on the battery. */
    const val FRAMES = 16

    /** The image of [frame] (or standing, for -1), facing west (mirrored) or east. */
    fun image(m: Marker, frame: Int, west: Boolean): String =
        "marker-${m.name}-${if (m.animated) frame else 0}-${if (m.rotates || !west) "e" else "w"}"

    /** Adds every image of [m] to the style, in the theme's [paint] (its three colours). */
    fun addImages(st: Style, m: Marker, density: Float, paint: IntArray) {
        val frames = if (m.animated) (-1 until FRAMES) else (0..0)
        for (f in frames) {
            val east = draw(m, f, density, paint, mirror = false)
            st.addImage(image(m, f, false), east)
            if (!m.rotates) st.addImage(image(m, f, true), draw(m, f, density, paint, mirror = true))
        }
    }

    private const val INK = 0xFF0B1426.toInt()

    private fun path(d: String): Path = PathParser().parsePathString(d).toPath().asAndroidPath()

    private fun draw(m: Marker, frame: Int, density: Float, colours: IntArray, mirror: Boolean): Bitmap {
        // 48 units, plus room round it for the shadow.
        val dp = if (m.rotates) 46f else 42f
        val unit = dp * density / 48f
        val size = (56 * unit).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(unit, unit)
        c.translate(4f, 4f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (m.rotates) vehicle(c, paint, m, colours[0]) else badge(c, paint, m, frame, colours, mirror)
        return bmp
    }

    // ------------------------------------------------------------ vehicles

    private const val PLANE =
        "M24 2.5 C25.6 2.5 26.6 4.5 26.6 7.5 L26.6 17.5 L44.5 27.5 L44.5 30.5 L26.6 25.5 L26.4 36.5 L33 41.5 L33 44 " +
            "L24.9 42.2 L24 44.8 L23.1 42.2 L15 44 L15 41.5 L21.6 36.5 L21.4 25.5 L3.5 30.5 L3.5 27.5 L21.4 17.5 L21.4 7.5 " +
            "C21.4 4.5 22.4 2.5 24 2.5 Z M31 22 L34.4 22 L34.4 27.6 L31 27.6 Z M13.6 22 L17 22 L17 27.6 L13.6 27.6 Z"
    private const val CAR =
        "M20 4 L28 4 C31 4 33 6 33 9 L33 39 C33 42 31 44 28 44 L20 44 C17 44 15 42 15 39 L15 9 C15 6 17 4 20 4 Z " +
            "M15 16.2 L12.2 15 L12.2 17.8 L15 18.4 Z M33 16.2 L35.8 15 L35.8 17.8 L33 18.4 Z"
    private const val CAR_GLASS =
        "M17.2 15 L30.8 15 L29.2 20.5 L18.8 20.5 Z M18.8 34 L29.2 34 L30.6 38.5 L17.4 38.5 Z " +
            "M16.6 21.8 L18 22.4 L18 32.6 L16.6 33.2 Z M31.4 21.8 L30 22.4 L30 32.6 L31.4 33.2 Z"
    private const val CAR_LIGHTS = "M17 5.4 L21.2 5.4 L21.2 7.2 L17 7.2 Z M26.8 5.4 L31 5.4 L31 7.2 L26.8 7.2 Z"
    private const val CAR_TAIL = "M17 41.2 L21.2 41.2 L21.2 42.6 L17 42.6 Z M26.8 41.2 L31 41.2 L31 42.6 L26.8 42.6 Z"
    private const val BOAT =
        "M24 3 C30 9 33 17 33 27 L33 40 C33 43 31 45 28 45 L20 45 C17 45 15 43 15 40 L15 27 C15 17 18 9 24 3 Z"

    /** Seen from above, nose to the north: a white edge (with a soft shadow), the paint, the details. */
    private fun vehicle(c: Canvas, p: Paint, m: Marker, fill: Int) {
        val body = path(when (m) { Marker.PLANE -> PLANE; Marker.CAR -> CAR; else -> BOAT })
        p.style = Paint.Style.STROKE
        p.strokeJoin = Paint.Join.ROUND
        p.strokeWidth = 3f
        p.color = Color.WHITE
        p.setShadowLayer(2.5f, 0f, 1.2f, 0x66000000)
        c.drawPath(body, p)
        p.clearShadowLayer()
        p.style = Paint.Style.FILL
        p.color = fill
        c.drawPath(body, p)
        when (m) {
            Marker.PLANE -> {
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.2f
                p.strokeCap = Paint.Cap.ROUND
                p.color = INK
                p.alpha = 150
                c.drawPath(path("M22.3 7.6 Q24 6.3 25.7 7.6"), p)
            }
            Marker.CAR -> {
                p.color = INK
                p.alpha = 190
                c.drawPath(path(CAR_GLASS), p)
                p.color = Color.WHITE
                p.alpha = 230
                c.drawPath(path(CAR_LIGHTS), p)
                p.color = 0xFFFF5468.toInt()
                c.drawPath(path(CAR_TAIL), p)
            }
            else -> {
                p.color = Color.WHITE
                p.alpha = 230
                c.drawRoundRect(18.5f, 22f, 29.5f, 34f, 1.5f, 1.5f, p)
                p.color = INK
                p.alpha = 190
                c.drawRect(18.5f, 22f, 29.5f, 25.4f, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 1.2f
                p.strokeCap = Paint.Cap.ROUND
                p.alpha = 150
                c.drawLine(24f, 7f, 24f, 19f, p)
            }
        }
    }

    // ------------------------------------------------------------ figures

    /** A disc in the paint with a white ring, and the figure in ink on it, facing east or (mirrored) west. */
    private fun badge(c: Canvas, p: Paint, m: Marker, frame: Int, paint: IntArray, mirror: Boolean) {
        p.style = Paint.Style.FILL
        p.color = Color.WHITE
        p.setShadowLayer(2.5f, 0f, 1.2f, 0x66000000)
        c.drawCircle(24f, 24f, 21f, p)
        p.clearShadowLayer()
        p.shader = LinearGradient(5f, 5f, 43f, 43f, paint, floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(24f, 24f, 18.7f, p)
        p.shader = null
        p.color = INK
        if (mirror) c.scale(-1f, 1f, 24f, 24f)
        val phase = if (frame < 0) null else frame / FRAMES.toFloat()
        if (m == Marker.BIKE) {
            // The wheels stand on y = 0, the bicycle centred on x = 0.
            c.translate(24f, 34.6f)
            c.scale(1.12f, 1.12f)
            rider(c, p, phase ?: 0f)
        } else {
            // On a 24 grid, the feet at y = 22.
            c.translate(24f, 36.4f)
            c.scale(1.13f, 1.13f)
            c.translate(-11.4f, -22.2f)
            walker(c, p, m, phase)
        }
    }

    /** The parts of a figure, far side and near: tapered rods, each side filled in one go. */
    private class Limbs {
        private val far = Path()
        private val near = Path()
        fun add(a: PointF, b: PointF, ra: Float, rb: Float, isFar: Boolean = false) =
            (if (isFar) far else near).addRod(a.x, a.y, b.x, b.y, ra, rb)

        /** The far side fainter, then [between], then the near side. */
        fun draw(c: Canvas, p: Paint, between: () -> Unit = {}) {
            p.style = Paint.Style.FILL
            p.alpha = 107
            c.drawPath(far, p)
            p.alpha = 255
            between()
            p.style = Paint.Style.FILL
            c.drawPath(near, p)
        }
    }

    /** The point [length] from here at [degrees] from straight down, forward being positive. */
    private fun PointF.swing(degrees: Float, length: Float) =
        PointF(x + sin(rad(degrees)) * length, y + cos(rad(degrees)) * length)

    private fun rad(degrees: Float) = degrees * PI.toFloat() / 180f

    /** Where a limb of two bones from [a] to [b] bends; [side] is which way. */
    private fun bend(a: PointF, b: PointF, upper: Float, lower: Float, side: Float): PointF {
        val d = hypot(b.x - a.x, b.y - a.y).coerceIn(0.5f, upper + lower - 0.02f)
        val turn = atan2(b.y - a.y, b.x - a.x) +
            side * acos(((upper * upper + d * d - lower * lower) / (2 * upper * d)).coerceIn(-1f, 1f))
        return PointF(a.x + upper * cos(turn), a.y + upper * sin(turn))
    }

    /** A rise and fall round [middle] of a stride (which wraps round), [wide] across. */
    private fun bump(phase: Float, middle: Float, wide: Float): Float {
        val d = abs(phase - middle).let { min(it, 1 - it) }
        return exp(-d * d / (2 * wide * wide))
    }

    /**
     * How the joints move through one stride of a leg, which lands at 0 and leaves the ground at
     * about 0.6: the hip's swing, the knee's bend and the foot's tip (up positive), in degrees.
     */
    private class Gait(
        val hip: (Float) -> Float, val knee: (Float) -> Float, val foot: (Float) -> Float,
        val arm: Float, val elbow: Float, val lean: Float, val hop: Float = 0f,
    )

    private fun wave(phase: Float) = cos(2 * PI.toFloat() * phase)

    private val Walking = Gait(
        hip = { 9 + 21 * wave(it) },
        knee = { 6 + 13 * bump(it, 0.13f, 0.06f) + 56 * bump(it, 0.72f, 0.095f) },
        foot = { 20 * bump(it, 0f, 0.05f) - 48 * bump(it, 0.62f, 0.07f) + 6 * bump(it, 0.85f, 0.06f) },
        arm = 23f, elbow = 22f, lean = 3f,
    )
    private val Running = Gait(
        hip = { 14 + 36 * wave(it + 0.02f) },
        knee = { 18 + 22 * bump(it, 0.14f, 0.07f) + 98 * bump(it, 0.66f, 0.115f) },
        foot = { 6 * bump(it, 0f, 0.05f) - 62 * bump(it, 0.5f, 0.11f) - 20 * bump(it, 0.7f, 0.1f) },
        arm = 40f, elbow = 96f, lean = 11f, hop = 1.1f,
    )
    private val Hiking = Gait(
        hip = { 13 + 20 * wave(it) },
        knee = { 11 + 13 * bump(it, 0.13f, 0.06f) + 58 * bump(it, 0.72f, 0.1f) },
        foot = { 18 * bump(it, 0f, 0.05f) - 42 * bump(it, 0.62f, 0.07f) },
        arm = 17f, elbow = 48f, lean = 9f,
    )

    /** Standing: the feet a little apart, the arms at rest. */
    private val Standing = Gait(hip = { 2 + 7 * wave(it) }, knee = { 4f }, foot = { 0f }, arm = 6f, elbow = 14f, lean = 1f)

    /**
     * Someone on foot, [phase] (0 to 1) through a stride, or standing if null. The lower foot is
     * always on the ground, so the body rises and falls with the step; the arms swing against the
     * legs, and the far limbs are fainter.
     */
    private fun walker(c: Canvas, p: Paint, m: Marker, phase: Float?) {
        val g = when {
            phase == null -> Standing
            m == Marker.RUN -> Running
            m == Marker.HIKE -> Hiking
            else -> Walking
        }
        val now = phase ?: 0f

        class Leg(at: Float) {
            val hip = g.hip(at)
            val shin = hip - g.knee(at)
            val foot = rad(g.foot(at))
            // From a hip at the origin.
            val knee = PointF(0f, 0f).swing(hip, 5.1f)
            val ankle = knee.swing(shin, 5f)
            val toe = PointF(ankle.x + cos(foot) * 2.5f, ankle.y + 0.55f - sin(foot) * 2.5f)
        }
        val near = Leg(now)
        val far = Leg((now + 0.5f) % 1f)
        val lowest = max(max(near.ankle.y, near.toe.y), max(far.ankle.y, far.toe.y))
        val hop = g.hop * max(0f, sin(2 * PI.toFloat() * (now * 2 - 0.1f)))
        val hip = PointF(10.6f, 21.6f - lowest - hop)
        val lean = rad(g.lean)
        val neck = PointF(hip.x + sin(lean) * 6.3f, hip.y - cos(lean) * 6.3f)
        val head = PointF(neck.x + sin(lean) * 3.1f + 0.35f, neck.y - cos(lean) * 3f)
        val shoulder = PointF(neck.x, neck.y + 0.7f)

        val limbs = Limbs()
        fun arm(at: Float, isFar: Boolean): PointF {
            val upper = g.lean * 0.6f - g.arm * wave(at)
            val elbow = shoulder.swing(upper, 3.7f)
            val hand = elbow.swing(upper + g.elbow + 8 * sin(2 * PI.toFloat() * at), 3.5f)
            limbs.add(shoulder, elbow, 1.02f, 0.8f, isFar)
            limbs.add(elbow, hand, 0.8f, 0.62f, isFar)
            return hand
        }
        fun leg(l: Leg, isFar: Boolean) {
            fun at(q: PointF) = PointF(hip.x + q.x, hip.y + q.y)
            limbs.add(hip, at(l.knee), 1.55f, 1.1f, isFar)
            limbs.add(at(l.knee), at(l.ankle), 1.1f, 0.72f, isFar)
            limbs.add(at(l.ankle), at(l.toe), 0.85f, 0.62f, isFar)
        }
        arm(now, isFar = true)
        leg(far, isFar = true)
        leg(near, isFar = false)
        limbs.add(PointF(hip.x, hip.y - 0.3f), PointF(neck.x, neck.y + 0.6f), 1.65f, 1.95f)
        limbs.add(neck, head, 0.85f, 0.85f)
        limbs.add(head, head, 2.05f, 2.05f)
        val hand = arm(now + 0.5f, isFar = false)
        if (m == Marker.HIKE) {
            // A pack on the back, and a stick from the near hand to the ground ahead.
            fun back(away: Float, up: Float) =
                PointF(hip.x + sin(lean) * up - cos(lean) * away, hip.y - cos(lean) * up - sin(lean) * away)
            limbs.add(back(2.4f, 1.5f), back(2.3f, 5.6f), 1.75f, 1.5f)
            val swing = if (phase == null) 0f else sin(2 * PI.toFloat() * now)
            limbs.add(hand, PointF(hand.x + 1.5f + 1.2f * swing, 22f), 0.28f, 0.24f)
            limbs.add(hand, PointF(hand.x - 0.35f, hand.y - 1.1f), 0.34f, 0.34f)
        }
        limbs.draw(c, p)
    }

    private const val BIKE_FRAME =
        "M -5.6 -3.6 L -0.4 -3.6 L 4 -9.2 L -2.2 -9 M -5.6 -3.6 L -2.4 -9 L -0.4 -3.6 M -2.4 -9 L -2.7 -10.4 " +
            "M 4 -9.2 L 5.6 -3.6 M 4 -9.2 L 3.8 -10.6 L 5.3 -10.9 M -3.7 -10.5 L -1.6 -10.4"

    /**
     * Someone on a bicycle, the cranks [turn] (0 to 1) of the way round; at 0 they're level. The
     * legs reach from the saddle to the pedals, knees forward, and the hands to the bars.
     */
    private fun rider(c: Canvas, p: Paint, turn: Float) {
        val hip = PointF(-2.6f, -11.8f)
        val shoulders = PointF(2.5f, -16.4f)
        val shoulder = PointF(2.5f, -16f)
        val bars = PointF(4.9f, -10.9f)
        val head = PointF(4.5f, -19f)
        val limbs = Limbs()
        fun leg(isFar: Boolean) {
            val a = 2 * PI.toFloat() * turn + if (isFar) PI.toFloat() else 0f
            val ankle = PointF(-0.4f + 1.75f * cos(a), -4.1f + 1.75f * sin(a))
            val knee = bend(hip, ankle, 5f, 5.2f, -1f)
            limbs.add(hip, knee, 1.35f, 0.95f, isFar)
            limbs.add(knee, ankle, 0.95f, 0.62f, isFar)
            limbs.add(PointF(ankle.x - 0.5f, ankle.y + 0.35f), PointF(ankle.x + 1.6f, ankle.y + 0.5f + 0.25f * sin(a)), 0.62f, 0.5f, isFar)
        }
        leg(isFar = true)
        val farElbow = bend(shoulder, bars, 3.3f, 3.4f, 1f)
        limbs.add(shoulder, farElbow, 0.85f, 0.66f, isFar = true)
        limbs.add(farElbow, bars, 0.66f, 0.52f, isFar = true)
        leg(isFar = false)
        limbs.add(hip, shoulders, 1.6f, 1.65f)
        limbs.add(shoulders, head, 0.8f, 0.8f)
        limbs.add(head, head, 1.85f, 1.85f)
        val elbow = bend(shoulder, bars, 3.4f, 3.4f, 1f)
        limbs.add(shoulder, elbow, 0.95f, 0.7f)
        limbs.add(elbow, bars, 0.7f, 0.56f)
        limbs.draw(c, p) {
            // The bicycle, between the far leg and the near one.
            p.style = Paint.Style.STROKE
            p.strokeCap = Paint.Cap.ROUND
            p.strokeJoin = Paint.Join.ROUND
            for (x in floatArrayOf(-5.6f, 5.6f)) {
                p.strokeWidth = 0.75f
                c.drawCircle(x, -3.6f, 3.3f, p)
                p.strokeWidth = 0.16f
                for (i in 0 until 5) {
                    // 2.2 turns of the wheel to one of the cranks brings the spokes round to match.
                    val a = 2 * PI.toFloat() * turn * 2.2f + i * PI.toFloat() / 5
                    c.drawLine(x - cos(a) * 3, -3.6f - sin(a) * 3, x + cos(a) * 3, -3.6f + sin(a) * 3, p)
                }
            }
            p.strokeWidth = 0.75f
            c.drawPath(path(BIKE_FRAME), p)
        }
    }
}
