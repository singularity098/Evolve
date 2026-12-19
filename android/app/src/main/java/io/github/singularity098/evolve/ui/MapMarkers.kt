package io.github.singularity098.evolve.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import io.github.singularity098.evolve.core.WorkoutKind
import org.maplibre.android.maps.Style
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * The "you are here" marker of a GPS activity, drawn as the activity: a plane, car or boat
 * seen from above, turned to its heading; a walker, runner, hiker or rider in a disc, facing
 * the way it's going (left or right), and on foot walking or running (or pedalling) while it moves.
 * Drawn once per map style as bitmaps on a 48 grid ([addImages]); the map only picks one.
 */
enum class Marker(val rotates: Boolean, val periodMs: Long) {
    PLANE(true, 0), CAR(true, 0), BOAT(true, 0),
    WALK(false, 1000), RUN(false, 650), HIKE(false, 1100), BIKE(false, 700);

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
    /** Poses in one stride, on foot. */
    const val FRAMES = 8

    /** The image of [frame] (or standing, for -1), facing west (mirrored) or east. */
    fun image(m: Marker, frame: Int, west: Boolean): String =
        "marker-${m.name}-${if (m.animated) frame else 0}-${if (m.rotates || !west) "e" else "w"}"

    /** Adds every image of [m] to the style, in [fill] (the theme's paint). */
    fun addImages(st: Style, m: Marker, density: Float, fill: Int) {
        val frames = if (m.animated) (-1 until FRAMES) else (0..0)
        for (f in frames) {
            val east = draw(m, f, density, fill, mirror = false)
            st.addImage(image(m, f, false), east)
            if (!m.rotates) st.addImage(image(m, f, true), draw(m, f, density, fill, mirror = true))
        }
    }

    private const val INK = 0xFF0B1426.toInt()

    private fun path(d: String): Path = PathParser().parsePathString(d).toPath().asAndroidPath()

    private fun draw(m: Marker, frame: Int, density: Float, fill: Int, mirror: Boolean): Bitmap {
        // 48 units, plus room round it for the shadow.
        val dp = if (m.rotates) 46f else 42f
        val unit = dp * density / 48f
        val size = (56 * unit).toInt()
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(unit, unit)
        c.translate(4f, 4f)
        if (mirror) {
            c.translate(48f, 0f)
            c.scale(-1f, 1f)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (m.rotates) vehicle(c, paint, m, fill) else badge(c, paint, m, frame, fill)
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

    /** The bicycle on a 24 grid: wheels at (6, 14) and (18, 14), the cranks at (12, 14). */
    private const val BIKE_FRAME =
        "M 6 14 L 9.5 8 L 15.5 8 L 18 14 M 9.5 8 L 12 14 L 15.5 8 M 6 14 L 12 14 " +
            "M 9.5 8 L 9.8 6 M 8.4 6 L 11 6 M 15.5 8 L 16 5.4 L 17.3 5.4"

    private class Gait(val amp: Float, val knee: Float, val arm: Float, val elbow: Float, val lean: Float)

    private fun gait(m: Marker) = when (m) {
        Marker.RUN -> Gait(38f, 85f, 30f, 95f, 12f)
        Marker.HIKE -> Gait(20f, 38f, 18f, 30f, 8f)
        else -> Gait(24f, 40f, 22f, 25f, 4f)
    }

    /** A disc in the paint with a white ring, and the figure in ink, facing east. */
    private fun badge(c: Canvas, p: Paint, m: Marker, frame: Int, fill: Int) {
        p.style = Paint.Style.FILL
        p.color = Color.WHITE
        p.setShadowLayer(2.5f, 0f, 1.2f, 0x66000000)
        c.drawCircle(24f, 24f, 21f, p)
        p.clearShadowLayer()
        p.color = fill
        c.drawCircle(24f, 24f, 18.6f, p)
        p.color = INK
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        if (m == Marker.BIKE) {
            rider(c, p, frame)
            return
        }
        figure(c, p, m, frame)
    }

    /**
     * A rider on a bicycle, on a 24 grid (moved into the disc): [frame] of [FRAMES] in one turn
     * of the cranks, or -1 standing still (pedals level). The legs reach from the saddle to the
     * pedals, knees forward; the wheels' spokes turn as it rolls. The far leg and crank are fainter.
     */
    private fun rider(c: Canvas, p: Paint, frame: Int) {
        val moving = frame >= 0
        val f = if (moving) frame else 0
        val pi = PI.toFloat()
        val crank = if (moving) 2 * pi * f / FRAMES else 0f
        c.save()
        c.translate(10.2f, 14.8f)
        c.scale(1.15f, 1.15f)
        // Wheels: a rim and three spokes, a quarter of a spoke's turn a frame.
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.4f
        for (wx in floatArrayOf(6f, 18f)) {
            c.drawCircle(wx, 14f, 3.5f, p)
            val spin = f * pi / 6f
            p.strokeWidth = 0.7f
            for (k in 0 until 3) {
                val a = spin + k * 2 * pi / 3
                c.drawLine(wx - 3.2f * cos(a), 14f - 3.2f * sin(a), wx + 3.2f * cos(a), 14f + 3.2f * sin(a), p)
            }
            p.strokeWidth = 1.4f
        }
        val hipX = 9.8f
        val hipY = 5.2f
        // A leg from the hip to the pedal at crank angle [a], knee to the front.
        fun leg(a: Float): Path {
            val px = 12f + 2.1f * cos(a)
            val py = 14f + 2.1f * sin(a)
            val l1 = 5.4f
            val l2 = 5.6f
            val dx = px - hipX
            val dy = py - hipY
            val d = kotlin.math.sqrt(dx * dx + dy * dy).coerceIn(0.5f, l1 + l2 - 0.01f)
            val base = kotlin.math.atan2(dy, dx)
            val off = kotlin.math.acos(((l1 * l1 + d * d - l2 * l2) / (2 * l1 * d)).coerceIn(-1f, 1f))
            val kx = hipX + l1 * cos(base - off)
            val ky = hipY + l1 * sin(base - off)
            return Path().apply { moveTo(hipX, hipY); lineTo(kx, ky); lineTo(px, py) }
        }
        fun crankArm(a: Float) = Path().apply { moveTo(12f, 14f); lineTo(12f + 2.1f * cos(a), 14f + 2.1f * sin(a)) }
        // Far side first, fainter.
        p.alpha = 115
        p.strokeWidth = 1.2f
        c.drawPath(crankArm(crank + pi), p)
        p.strokeWidth = 1.9f
        c.drawPath(leg(crank + pi), p)
        p.alpha = 255
        p.strokeWidth = 1.4f
        c.drawPath(path(BIKE_FRAME), p)
        c.drawCircle(12f, 14f, 1.1f, p)
        p.strokeWidth = 1.2f
        c.drawPath(crankArm(crank), p)
        // The rider: leaning to the bars, a hand on them.
        p.strokeWidth = 1.9f
        c.drawPath(leg(crank), p)
        c.drawPath(Path().apply { moveTo(hipX, hipY); lineTo(13.9f, 1.7f); lineTo(15.4f, 3.4f); lineTo(16.6f, 5.2f) }, p)
        p.style = Paint.Style.FILL
        c.drawCircle(15.5f, 0.1f, 1.7f, p)
        c.restore()
    }

    /**
     * A stick figure mid-stride on a 24 grid (moved into the disc): [frame] of [FRAMES] in
     * one stride, or -1 standing. Legs swing from the hip and bend at the knee on the way
     * forward; arms swing against them. The far limbs are fainter.
     */
    private fun figure(c: Canvas, p: Paint, m: Marker, frame: Int) {
        val g = gait(m)
        val moving = frame >= 0
        val k = if (moving) 1f else 0f
        val phase = if (moving) 2 * PI.toFloat() * frame / FRAMES else 0f
        val r = PI.toFloat() / 180f
        val lean = (if (moving) g.lean else 2f) * r
        fun tx(x: Float) = 7.2f + x * 1.4f
        fun ty(y: Float) = 5.6f + y * 1.4f
        val hx = 11.6f
        val hy = 13.2f
        val sx = hx + 5.2f * sin(lean)
        val sy = hy - 5.2f * cos(lean)
        val cx = sx + 2.7f * sin(lean)
        val cy = sy - 2.7f * cos(lean)
        fun limb(pts: FloatArray): Path = Path().apply {
            moveTo(tx(pts[0]), ty(pts[1]))
            var i = 2
            while (i < pts.size) {
                lineTo(tx(pts[i]), ty(pts[i + 1]))
                i += 2
            }
        }
        fun leg(ph: Float): FloatArray {
            val a = k * g.amp * sin(ph) * r
            val fl = (5f + k * g.knee * max(0f, cos(ph))) * r
            val kx = hx + 4.2f * sin(a)
            val ky = hy + 4.2f * cos(a)
            return floatArrayOf(hx, hy, kx, ky, kx + 4.2f * sin(a - fl), ky + 4.2f * cos(a - fl))
        }
        fun arm(ph: Float): FloatArray {
            val b = -k * g.arm * sin(ph) * r + lean
            val e = (if (moving) g.elbow else 10f) * r
            val ex = sx + 3.1f * sin(b)
            val ey = sy + 3.1f * cos(b)
            return floatArrayOf(sx, sy, ex, ey, ex + 2.9f * sin(b + e), ey + 2.9f * cos(b + e))
        }
        val pi = PI.toFloat()
        p.strokeWidth = 2.2f
        p.alpha = 115
        c.drawPath(limb(leg(phase + pi)), p)
        c.drawPath(limb(arm(phase)), p)
        p.alpha = 255
        val nearArm = arm(phase + pi)
        if (m == Marker.HIKE) {
            // A pack on the back, and a stick from the near hand to the ground ahead.
            val bx = sx - 1.2f
            val by = sy + 0.6f
            p.style = Paint.Style.FILL
            c.drawPath(Path().apply {
                moveTo(tx(bx), ty(by)); lineTo(tx(bx - 2.6f), ty(by + 0.4f))
                lineTo(tx(bx - 2.4f), ty(by + 4.6f)); lineTo(tx(bx + 0.2f), ty(by + 4.4f)); close()
            }, p)
            p.style = Paint.Style.STROKE
            c.drawPath(limb(floatArrayOf(nearArm[4] - 0.6f, nearArm[5] - 1.6f, nearArm[4] + 1.2f, 21.6f)), p)
        }
        c.drawPath(limb(leg(phase)), p)
        c.drawPath(limb(floatArrayOf(hx, hy, sx, sy)), p)
        c.drawPath(limb(nearArm), p)
        p.style = Paint.Style.FILL
        c.drawCircle(tx(cx), ty(cy), 2.8f, p)
    }
}
