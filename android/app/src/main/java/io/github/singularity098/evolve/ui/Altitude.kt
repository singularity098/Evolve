package io.github.singularity098.evolve.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.singularity098.evolve.core.DistanceUnit
import io.github.singularity098.evolve.core.TrackPoint
import io.github.singularity098.evolve.core.formatElevation
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * A flight's altitude over its time, from the GPS fixes that have one. Feet
 * or metres as the distance unit goes; the line breaks across pauses.
 */
@Composable
fun AltitudeChart(track: List<TrackPoint>, unit: DistanceUnit, modifier: Modifier = Modifier) {
    val toUnit = if (unit == DistanceUnit.MI) 3.28084 else 1.0
    val pts = remember(track, unit) { track.mapNotNull { p -> p.alt?.let { TimePoint(p.tMs, it * toUnit, p.seg) } } }
    TimeChart(pts, modifier, fromZero = true, format = { formatElevation(it / toUnit, unit) })
}

/** A value at a time; the line isn't joined from one [seg] to the next. */
data class TimePoint(val tMs: Long, val value: Double, val seg: UInt = 0u)

/**
 * Something to mark under a chart: a stretch of the time, or a moment ([fromMs] and [toMs] the same).
 * A stretch also shades the chart above it, by [shade] (0 to 1).
 */
data class TimeMark(val fromMs: Long, val toMs: Long, val label: String, val color: Color, val shade: Float = 0f)

/**
 * Something over an activity's time. The scale starts at zero (or below it)
 * with [fromZero], else near the lowest value. A tap or a drag shows the
 * value and the time at that point, and the mark it's at.
 * The [marks] are along the bottom: a bar for a stretch, a dot for a moment.
 */
@Composable
fun TimeChart(
    pts: List<TimePoint>, modifier: Modifier = Modifier, fromZero: Boolean, marks: List<TimeMark> = emptyList(), format: (Double) -> String,
) {
    if (pts.size < 2) return
    val look = LocalLook.current
    val measurer = rememberTextMeasurer()
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val textColor = MaterialTheme.colorScheme.onSurface
    val labelBack = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f)
    var selected by remember(pts) { mutableStateOf<Int?>(null) }
    // The marks may begin before the first reading, or go on after the last.
    val t0 = minOf(pts.first().tMs, marks.minOfOrNull { it.fromMs } ?: Long.MAX_VALUE)
    val t1 = maxOf(pts.last().tMs, marks.maxOfOrNull { it.toMs } ?: Long.MIN_VALUE, t0 + 1)
    val top = pts.maxOf { it.value }
    val bottom = pts.minOf { it.value }.let { if (fromZero) minOf(0.0, it) else it }
    // From the ground (or below it, for a field under sea level) to the round
    // height over the top: lines 1, 2 or 5 times a power of ten apart, about three.
    val raw = ((top - bottom) / 3).coerceAtLeast(10.0)
    val mag = 10.0.pow(floor(log10(raw)))
    val step = listOf(1.0, 2.0, 5.0, 10.0).first { it * mag >= raw } * mag
    val lo = floor(bottom / step) * step
    val lines = ceil((top - lo) / step).toInt().coerceAtLeast(1)
    val hi = lo + step * lines
    val axisStyle = TextStyle(fontSize = 10.sp, color = labelColor)
    // The plot starts past the widest height label.
    val left = (0..lines).maxOf { measurer.measure(format(lo + step * it), axisStyle).size.width } + 12f
    fun xOf(t: Long, w: Float) = left + (t - t0).toFloat() / (t1 - t0) * (w - left - 8f)
    // Below the plot: the marks, if there are any, then the times.
    val lane = if (marks.isEmpty()) 0f else with(LocalDensity.current) { 18.dp.toPx() }
    fun yOf(v: Double, h: Float) = (h - lane - 24f) - ((v - lo) / (hi - lo)).toFloat() * (h - lane - 40f)
    fun nearest(x: Float, w: Float): Int = pts.indices.minBy { abs(xOf(pts[it].tMs, w) - x) }

    Canvas(
        modifier
            .pointerInput(pts) { detectTapGestures { o -> selected = nearest(o.x, size.width.toFloat()) } }
            .pointerInput(pts) {
                detectHorizontalDragGestures { change, _ -> selected = nearest(change.position.x, size.width.toFloat()) }
            },
    ) {
        val w = size.width
        val h = size.height
        val style = axisStyle
        for (i in 0..lines) {
            val v = lo + step * i
            val y = yOf(v, h)
            drawLine(grid, Offset(left, y), Offset(w, y), 1f)
            drawText(measurer, format(v), Offset(0f, y - 14f), style)
        }
        // Measured first: drawn straight off, it's cut to what's left of the canvas below it.
        drawText(measurer.measure(timeLabel(t0), style), topLeft = Offset(left, h - 14f))
        val end = measurer.measure(timeLabel(t1), style)
        drawText(end, topLeft = Offset(w - end.size.width, h - 14f))

        val base = h - lane - 24f
        val middle = base + lane / 2 + 2.dp.toPx()
        for (m in marks) {
            val x = xOf(m.fromMs, w)
            if (m.toMs > m.fromMs) {
                // A sliver of a gap between one and the next, but never so much that a short one goes.
                val wide = (xOf(m.toMs, w) - x).let { maxOf(it - 1.5.dp.toPx(), it * 0.6f, 1f) }
                val tall = 8.dp.toPx()
                val round = minOf(2.dp.toPx(), wide / 2)
                if (m.shade > 0f) {
                    drawRect(m.color.copy(alpha = m.shade), Offset(x, 16f), Size(wide, base - 16f))
                    // Its beginning, as a set's moment has: a short one would be lost otherwise.
                    drawLine(m.color.copy(alpha = 0.45f), Offset(x, 16f), Offset(x, base), 1.dp.toPx())
                }
                drawRoundRect(m.color, Offset(x, middle - tall / 2), Size(wide, tall), CornerRadius(round, round))
            } else {
                drawLine(m.color.copy(alpha = 0.22f), Offset(x, 16f), Offset(x, base), 1.dp.toPx())
                drawCircle(m.color, 3.5.dp.toPx(), Offset(x, middle))
            }
        }
        val brush = Brush.verticalGradient(listOf(look.paintB.copy(alpha = 0.30f), Color.Transparent), startY = 0f, endY = h)
        val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        // One line, and the area under it, a segment.
        pts.groupBy { it.seg }.values.forEach { part ->
            val line = Path()
            val area = Path()
            part.forEachIndexed { i, p ->
                val x = xOf(p.tMs, w)
                val y = yOf(p.value, h)
                if (i == 0) {
                    line.moveTo(x, y)
                    area.moveTo(x, base)
                    area.lineTo(x, y)
                } else {
                    line.lineTo(x, y)
                    area.lineTo(x, y)
                }
            }
            area.lineTo(xOf(part.last().tMs, w), base)
            area.close()
            drawPath(area, brush)
            drawPath(line, look.paintHorizontal, style = stroke)
        }
        selected?.let { i ->
            val p = pts[i]
            val x = xOf(p.tMs, w)
            val y = yOf(p.value, h)
            drawLine(textColor.copy(alpha = 0.4f), Offset(x, 0f), Offset(x, base), 1.5f)
            drawCircle(Color.White, 6.dp.toPx(), Offset(x, y))
            drawCircle(look.paintB, 4.dp.toPx(), Offset(x, y))
            // The stretch this is in, or the moment nearest, within a finger's width.
            val mark = marks.firstOrNull { p.tMs in it.fromMs until it.toMs }
                ?: marks.filter { it.toMs == it.fromMs }.minByOrNull { abs(it.fromMs - p.tMs) }?.takeIf { abs(xOf(it.fromMs, w) - x) < 14.dp.toPx() }
            val label = measurer.measure(
                "${format(p.value)} · ${timeLabel(p.tMs)}" + (mark?.let { "\n${it.label}" } ?: ""),
                TextStyle(fontSize = 12.sp, color = textColor, textAlign = TextAlign.Center),
                overflow = TextOverflow.Ellipsis,
                maxLines = 2,
                constraints = Constraints(maxWidth = (w - left).toInt().coerceAtLeast(1)),
            )
            if (mark != null) {
                drawRoundRect(
                    labelBack, Offset((x - label.size.width / 2).coerceAtLeast(left).coerceAtMost(w - label.size.width).coerceAtLeast(0f) - 4.dp.toPx(), 0f),
                    Size(label.size.width + 8.dp.toPx(), label.size.height.toFloat()), CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                )
            }
            // Clear of the numbers, unless large text leaves no room for that.
            val lx = (x - label.size.width / 2).coerceAtLeast(left).coerceAtMost(w - label.size.width).coerceAtLeast(0f)
            drawText(label, topLeft = Offset(lx, 0f))
        }
    }
}
