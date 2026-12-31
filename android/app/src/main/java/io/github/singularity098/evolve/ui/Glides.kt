package io.github.singularity098.evolve.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

// Nerve glides, drawn: a person of glass who moves slowly from the start of a glide to its end and
// back, as the glide is done (two seconds each way), with the nerve lit inside, sliding as it does.
// The body and how it moves are in GlideBody.kt, the glass in GlideGlass.kt.
//
// Posing the body and drawing the glass is all done on the glass's own thread, and only for a figure
// that's on screen. What's left to the app for each frame is a picture, a line and the beads.

/** The nerve's line. */
private val NERVE_WIDTH = 1.3.dp

/** The beads on the nerve that show it sliding. */
private const val BEADS = 15

/**
 * Draws glide [id] (median, ulnar, radial, sciatic), moving, its glass by [renderer]: the whole
 * person, or, [close] by, the hand or foot with the nerve's branches and the fingers it serves lit.
 */
@Composable
internal fun GlideFigure(id: String, look: Look, renderer: GlassRenderer, modifier: Modifier, close: Boolean = false) {
    val line = remember { Path() }
    val pictures = remember { GlassPictures() }
    val shown = remember { Animatable(0f) }
    val frame = remember { mutableStateOf<GlideFrame?>(null) }
    val outlined by remember { derivedStateOf { frame.value.let { it != null && it.glass == null } } }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var onScreen by remember { mutableStateOf(false) }
    val width = with(LocalDensity.current) { NERVE_WIDTH.toPx() }
    LaunchedEffect(id, close, look, renderer, size) {
        if (size.width == 0 || size.height == 0) return@LaunchedEffect
        snapshotFlow { onScreen }.collectLatest { on ->
            if (!on) return@collectLatest
            renderer.showing++
            try {
                var last = 0L
                while (true) {
                    val now = withFrameMillis { it }
                    if (now - last < GlassPace.gapMs) continue
                    last = now
                    val t = (now % (GLIDE_LOOP_SECS * 1000L)) / 1000f
                    // The body and the nerve in it are always of the same moment, however long it took.
                    frame.value = renderer.draw(id, close, t, look, size.width, size.height, width, pictures)
                    // It fades in once there's something to show.
                    if (shown.targetValue == 0f) this@LaunchedEffect.launch { shown.animateTo(1f, tween(300)) }
                }
            } finally {
                renderer.showing--
            }
        }
    }
    // The frame is only read while drawing, so a new one redraws the figure and nothing else.
    Spacer(
        modifier
            .onGloballyPositioned {
                size = it.size
                onScreen = !it.boundsInWindow().isEmpty
            }
            .graphicsLayer {
                alpha = shown.value
                // The outline is cut out of itself, and the close view's edges off it: that needs a layer of its own.
                compositingStrategy = if (outlined || close) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            }
            .drawBehind {
                val f = frame.value ?: return@drawBehind
                if (f.glass != null) {
                    drawImage(
                        f.glass, dstSize = IntSize(this.size.width.roundToInt(), this.size.height.roundToInt()),
                        filterQuality = FilterQuality.Low,
                    )
                } else {
                    drawOutline(f.body, f.camera, look, line)
                }
                drawNerve(f, look, line)
                if (close) fadeEdges()
            },
    )
}

/** The forearm or shin runs out of the close view: it fades there, rather than being cut off. */
private fun DrawScope.fadeEdges() {
    val across = 0.1f
    drawRect(
        Brush.horizontalGradient(0f to Color.Transparent, across to Color.Black, 1 - across to Color.Black, 1f to Color.Transparent),
        blendMode = BlendMode.DstIn,
    )
    drawRect(
        Brush.verticalGradient(0f to Color.Transparent, across to Color.Black, 1 - across to Color.Black, 1f to Color.Transparent),
        blendMode = BlendMode.DstIn,
    )
}

/** The nerve and its branches, with beads that slide along them as far as the glide has gone. Its glow is in the glass, if there is any. */
private fun DrawScope.drawNerve(frame: GlideFrame, look: Look, line: Path) {
    val w = NERVE_WIDTH.toPx()
    fun stroke(width: Float) = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val bead = lerp(look.paintA, Color.White, 0.75f)
    val pace = min(1f, abs(glideSpeed(frame.t)) * 0.5f)
    frame.nerves.forEachIndexed { b, p ->
        val nerve = frame.body.nerves[b]
        val last = p.size / 2 - 1
        fun point(i: Int) = Offset(p[i * 2], p[i * 2 + 1])
        line.rewind()
        line.moveTo(p[0], p[1])
        for (i in 1..last) line.lineTo(p[i * 2], p[i * 2 + 1])
        if (frame.glass == null) {
            drawPath(line, look.paintB, alpha = 0.07f, style = stroke(w * 9))
            drawPath(line, look.paintB, alpha = 0.12f, style = stroke(w * 5.5f))
            drawPath(line, look.paintB, alpha = 0.25f, style = stroke(w * 3))
        }
        drawPath(line, look.paint(point(0), point(last)), style = stroke(w))
        for (i in 0 until nerve.beads) {
            val s = (i + 0.3f) / nerve.beads + frame.body.reach * nerve.slide - nerve.slide / 2
            if (s < 0.02f || s > 0.985f) continue
            val x = s * last
            val k = x.toInt()
            val at = point(k) + (point(min(k + 1, last)) - point(k)) * (x - k)
            // They come and go at the ends of the nerve.
            val shown = smoothStep(0f, 0.08f, s) * smoothStep(1f, 0.93f, s)
            drawCircle(look.paintA, w * 2.6f, at, alpha = 0.16f * shown)
            drawCircle(bead, w * (1.05f + 0.5f * pace), at, alpha = shown)
        }
    }
}
