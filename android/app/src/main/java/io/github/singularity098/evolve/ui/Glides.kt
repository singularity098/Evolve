package io.github.singularity098.evolve.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Nerve glides, drawn: a person of glass who moves slowly from the start of a glide to its end and
// back, as the glide is done (two seconds each way), with the nerve lit inside, sliding as it does.
// The body and how it moves are in GlideBody.kt, the glass in GlideGlass.kt.

/**
 * The glass is soft: drawn at this share of the screen's own resolution it looks the same, for far
 * less work. A phone that still takes longer than [SLOW_MS] over [SLOW_FRAMES] frames in a row goes
 * down a step, no lower than the lowest.
 */
private const val GLASS_QUALITY = 0.66f
private const val LOWEST_QUALITY = 0.35f
private const val SLOW_MS = 22
private const val SLOW_FRAMES = 20

/** The width for its height the views were framed for; a narrower one sees from further away. */
private const val FRAMED = 300f / 190f

/** Points along the nerve, and the beads on it that show it sliding. */
private const val NERVE_POINTS = 90
private const val BEADS = 15

/** A moment of a glide, ready to show: the body in glass, or null to draw it in outline. */
private class GlideFrame(val t: Float, val glass: ImageBitmap?)

/** Draws glide [id] (median, ulnar, radial, sciatic), moving, its glass by [renderer]. */
@Composable
internal fun GlideFigure(id: String, look: Look, renderer: GlassRenderer, modifier: Modifier) {
    val line = remember { Path() }
    val outline = remember { Path() }
    val pictures = remember { GlassPictures() }
    val shown = remember { Animatable(0f) }
    BoxWithConstraints(modifier) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        // The body and the nerve in it are always of the same moment, however long the glass took.
        val frame by produceState<GlideFrame?>(null, id, look, w, h) {
            var quality = GLASS_QUALITY
            var slow = 0
            var last = 0L
            while (true) {
                withFrameMillis { }
                val now = System.currentTimeMillis()
                // Sixty frames a second is plenty for this, also on a faster screen.
                if (now - last in 0 until 15) continue
                last = now
                val t = (now % (GLIDE_LOOP_SECS * 1000L)) / 1000f
                val glass = renderer.draw(
                    id, glideBody(id, t), glideCamera(id, t, back(w, h)), look,
                    (w * quality).roundToInt().coerceAtLeast(1), (h * quality).roundToInt().coerceAtLeast(1), pictures,
                )
                slow = if (System.currentTimeMillis() - now > SLOW_MS) slow + 1 else 0
                if (slow == SLOW_FRAMES) {
                    quality = max(LOWEST_QUALITY, quality * 0.8f)
                    slow = 0
                }
                value = GlideFrame(t, glass)
            }
        }
        // It fades in once there's something to show.
        val ready = frame != null
        LaunchedEffect(ready) { if (ready) shown.animateTo(1f, tween(300)) }
        Canvas(
            Modifier.fillMaxSize().graphicsLayer {
                alpha = shown.value
                compositingStrategy = CompositingStrategy.Offscreen
            },
        ) {
            val f = frame ?: return@Canvas
            val body = glideBody(id, f.t)
            val camera = glideCamera(id, f.t, back(w, h))
            if (f.glass != null) {
                drawImage(f.glass, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)
            } else {
                drawOutline(body, camera, look, outline)
            }
            drawNerve(body, camera, f.t, look, line)
        }
    }
}

/** How many times further back than framed to stand, for a picture [w] x [h]. */
private fun back(w: Int, h: Int) = max(1f, FRAMED * h / w)

/** The nerve, glowing, with beads that slide along it as far as the glide has gone. */
private fun DrawScope.drawNerve(body: GlideBody, camera: GlideCamera, t: Float, look: Look, line: Path) {
    val p = evenly(body.nerve, NERVE_POINTS).map { camera.place(it, size) }
    val w = 1.5.dp.toPx()
    line.rewind()
    line.moveTo(p[0].x, p[0].y)
    for (i in 1 until p.size) line.lineTo(p[i].x, p[i].y)
    fun stroke(width: Float) = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
    drawPath(line, look.paintB, alpha = 0.07f, style = stroke(w * 9))
    drawPath(line, look.paintB, alpha = 0.12f, style = stroke(w * 5.5f))
    drawPath(line, look.paintB, alpha = 0.25f, style = stroke(w * 3))
    drawPath(line, look.paint(p.first(), p.last()), style = stroke(w))
    val bead = lerp(look.paintA, Color.White, 0.75f)
    val pace = min(1f, abs(glideSpeed(t)) * 0.5f)
    for (i in 0 until BEADS) {
        val s = (i + 0.3f) / BEADS + body.reach * 0.085f - 0.04f
        if (s < 0.02f || s > 0.985f) continue
        val x = s * (NERVE_POINTS - 1)
        val k = x.toInt()
        val a = p[k]
        val b = p[min(k + 1, NERVE_POINTS - 1)]
        val at = Offset(a.x + (b.x - a.x) * (x - k), a.y + (b.y - a.y) * (x - k))
        // They come and go at the ends of the nerve.
        val shown = smoothStep(0f, 0.08f, s) * smoothStep(1f, 0.93f, s)
        drawCircle(look.paintA, w * 2.6f, at, alpha = 0.16f * shown)
        drawCircle(bead, w * (1.05f + 0.5f * pace), at, alpha = shown)
    }
}
