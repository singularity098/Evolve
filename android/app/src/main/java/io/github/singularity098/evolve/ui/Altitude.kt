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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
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
 * or metres as the distance unit goes; the line breaks across pauses. A tap
 * or a drag shows the altitude and the time at that point.
 */
@Composable
fun AltitudeChart(track: List<TrackPoint>, unit: DistanceUnit, modifier: Modifier = Modifier) {
    val pts = remember(track) { track.filter { it.alt != null } }
    if (pts.size < 2) return
    val look = LocalLook.current
    val measurer = rememberTextMeasurer()
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val textColor = MaterialTheme.colorScheme.onSurface
    var selected by remember(track) { mutableStateOf<Int?>(null) }
    val toUnit = if (unit == DistanceUnit.MI) 3.28084 else 1.0
    val t0 = pts.first().tMs
    val t1 = pts.last().tMs.coerceAtLeast(t0 + 1)
    val top = pts.maxOf { it.alt!! } * toUnit
    val bottom = minOf(0.0, pts.minOf { it.alt!! } * toUnit)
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
    val left = (0..lines).maxOf { measurer.measure(formatElevation((lo + step * it) / toUnit, unit), axisStyle).size.width } + 12f
    fun xOf(t: Long, w: Float) = left + (t - t0).toFloat() / (t1 - t0) * (w - left - 8f)
    fun yOf(v: Double, h: Float) = (h - 24f) - ((v - lo) / (hi - lo)).toFloat() * (h - 40f)
    fun nearest(x: Float, w: Float): Int = pts.indices.minBy { abs(xOf(pts[it].tMs, w) - x) }

    Canvas(
        modifier
            .pointerInput(track) { detectTapGestures { o -> selected = nearest(o.x, size.width.toFloat()) } }
            .pointerInput(track) {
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
            drawText(measurer, formatElevation(v / toUnit, unit), Offset(0f, y - 14f), style)
        }
        drawText(measurer, timeLabel(t0), Offset(left, h - 14f), style)
        val end = measurer.measure(timeLabel(t1), style)
        drawText(end, topLeft = Offset(w - end.size.width, h - 14f))

        val base = h - 24f
        val brush = Brush.verticalGradient(listOf(look.paintB.copy(alpha = 0.30f), Color.Transparent), startY = 0f, endY = h)
        val stroke = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        // One line, and the area under it, a segment.
        pts.groupBy { it.seg }.values.forEach { part ->
            val line = Path()
            val area = Path()
            part.forEachIndexed { i, p ->
                val x = xOf(p.tMs, w)
                val y = yOf(p.alt!! * toUnit, h)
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
            val y = yOf(p.alt!! * toUnit, h)
            drawLine(textColor.copy(alpha = 0.4f), Offset(x, 0f), Offset(x, base), 1.5f)
            drawCircle(Color.White, 6.dp.toPx(), Offset(x, y))
            drawCircle(look.paintB, 4.dp.toPx(), Offset(x, y))
            val label = measurer.measure(
                "${formatElevation(p.alt!!, unit)} · ${timeLabel(p.tMs)}",
                TextStyle(fontSize = 12.sp, color = textColor),
            )
            val lx = (x - label.size.width / 2).coerceIn(left, w - label.size.width)
            drawText(label, topLeft = Offset(lx, 0f))
        }
    }
}
