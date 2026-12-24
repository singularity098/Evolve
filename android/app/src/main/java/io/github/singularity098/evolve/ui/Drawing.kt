package io.github.singularity098.evolve.ui

import android.graphics.Path
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

// Small helpers the drawn figures and rings share.

/** 0 below [from], 1 above [to], easing in between. */
internal fun smoothStep(from: Float, to: Float, x: Float): Float {
    val p = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return p * p * (3 - 2 * p)
}

/** Fast, then settling: 0 to 1. */
internal fun settle(x: Float): Float {
    val p = 1 - x.coerceIn(0f, 1f)
    return 1 - p * p * p
}

/** An arc of a circle round [center], from [start] degrees (0 points right, clockwise) through [sweep]. */
internal fun DrawScope.arc(
    brush: Brush, center: Offset, radius: Float, width: Float, start: Float, sweep: Float,
    alpha: Float = 1f, cap: StrokeCap = StrokeCap.Butt,
) = drawArc(
    brush, start, sweep, useCenter = false,
    topLeft = Offset(center.x - radius, center.y - radius), size = Size(radius * 2, radius * 2),
    alpha = alpha, style = Stroke(width, cap = cap),
)

/** The point [radius] from [center] at [degrees] (0 points right, clockwise). */
internal fun around(center: Offset, radius: Float, degrees: Float): Offset {
    val a = degrees * PI.toFloat() / 180f
    return Offset(center.x + cos(a) * radius, center.y + sin(a) * radius)
}

/** Adds the outline of a tapered rod: a round end of radius [ra] at a, one of [rb] at b, and the sides between. */
internal fun Path.addRod(ax: Float, ay: Float, bx: Float, by: Float, ra: Float, rb: Float) {
    val d = hypot(bx - ax, by - ay)
    if (d <= abs(ra - rb) + 1e-3f) {
        // One end is inside the other: a disc.
        if (ra > rb) addCircle(ax, ay, ra, Path.Direction.CW) else addCircle(bx, by, max(rb, 1e-3f), Path.Direction.CW)
        return
    }
    val along = atan2(by - ay, bx - ax) * 180f / PI.toFloat()
    val side = acos((ra - rb) / d) * 180f / PI.toFloat()
    arcTo(ax - ra, ay - ra, ax + ra, ay + ra, along + side, 360f - 2 * side, true)
    arcTo(bx - rb, by - rb, bx + rb, by + rb, along - side, 2 * side, false)
    close()
}
