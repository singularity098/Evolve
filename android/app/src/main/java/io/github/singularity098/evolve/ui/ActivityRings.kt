package io.github.singularity098.evolve.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import io.github.singularity098.evolve.core.FlatStep
import io.github.singularity098.evolve.core.Intensity
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// What the activities under way are drawn round: the rest dial, the breath, the meditation ring and
// the interval ring. Each reads its clock only while drawing, so it moves at the screen's own rate
// without recomposing. Sizes are on a 300 grid (the dial's in dp), scaled to fit.

/** Up, where every ring starts. */
private const val TOP = -90f

private const val TURN = 2 * PI.toFloat()

// -------------------------------------------------------------------- rest

/**
 * The rest between sets as a dial: the ring empties as [left] goes from 1 to 0, a bright point at
 * its end. Once the rest is [over] it's full, in [overTint], with a thin ring breathing round it.
 */
@Composable
fun RestDial(left: () -> Float, over: Boolean, overTint: Color, clock: () -> Long, modifier: Modifier, content: @Composable () -> Unit) {
    val look = LocalLook.current
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            // On a dial 118 across.
            val u = size.minDimension / 118f
            val r = 50 * u
            drawCircle(track, r, style = Stroke(8 * u))
            val corner = Offset(r, r)
            if (over) {
                val pulse = sin(clock() % 2000L / 2000f * TURN)
                drawCircle(overTint, r + (7 + 1.5f * pulse) * u, alpha = 0.4f, style = Stroke(u))
                val brush = Brush.linearGradient(
                    0f to lerp(overTint, Color.White, 0.3f), 0.55f to overTint, 1f to lerp(overTint, Color(200, 90, 40), 0.5f),
                    start = center - corner, end = center + corner,
                )
                drawCircle(brush, r, style = Stroke(8 * u))
            } else {
                val sweep = 360f * left().coerceIn(0f, 1f)
                arc(look.paint(center - corner, center + corner), center, r, 8 * u, TOP, sweep, cap = StrokeCap.Round)
                val end = around(center, r, TOP + sweep)
                drawCircle(look.paintA, 9 * u, end, alpha = 0.25f)
                drawCircle(Color.White, 3 * u, end)
            }
        }
        content()
    }
}

// ------------------------------------------------------------------ breath

/** How full the breath is by the pacing guide [ms] into breathing: with no pace set, about half. */
fun guidedFill(ms: Long, paceSecs: Double): Float {
    val paceMs = (paceSecs * 1000).toLong()
    return if (paceMs > 0) 0.5f - 0.5f * cos(TURN * (ms.coerceAtLeast(0L) % paceMs) / paceMs) else 0.55f
}

/** Level lines in the breath. */
private const val LEVELS = 31

/**
 * The breath as a round stack of level lines that lights up from the bottom as you breathe in and
 * dims from the top as you breathe out, the lines near the surface rippling. [fill] is how full it
 * is, 0 to 1, at a time of [clock]'s.
 */
@Composable
fun BreathStrata(startedMs: Long, clock: () -> Long, fill: (Long) -> Float, look: Look, modifier: Modifier) {
    val line = remember { Path() }
    val dark = MaterialTheme.colorScheme.background
    Canvas(modifier) {
        val now = clock()
        val k = fill(now)
        val t = (now - startedMs).coerceAtLeast(0L) / 1000f
        val u = size.minDimension / 300f
        val r = 147 * u
        val level = center.y + r - (0.08f + 0.84f * k) * 2 * r
        for (i in 0 until LEVELS) {
            val y = center.y - r + (i + 0.5f) / LEVELS * 2 * r
            val half = sqrt(r * r - (y - center.y) * (y - center.y))
            // Lit below the surface, and brightest and most stirred at it.
            val lit = smoothStep(-5 * u, 7 * u, y - level)
            val away = (y - level) / (24 * u)
            val near = exp(-away * away)
            val stir = (5.2f * near + 0.5f * lit) * u
            line.rewind()
            for (j in 0..40) {
                val q = j / 20f - 1
                val x = q * half
                val yy = y + sin(x / (19 * u) + t * 2.6f + i * 0.5f) * stir * (1 - q * q)
                if (j == 0) line.moveTo(center.x + x, yy) else line.lineTo(center.x + x, yy)
            }
            val colour = lerp(look.paintAt(i / (LEVELS - 1f)), Color.White, near * 0.55f * lit)
            val brush = Brush.horizontalGradient(
                0f to colour.copy(alpha = 0.2f + 0.35f * lit),
                0.3f to colour.copy(alpha = 0.2f + 0.8f * lit),
                1f to lerp(colour, look.paintC, 0.45f).copy(alpha = 0.2f + 0.6f * lit),
                startX = center.x - half, endX = center.x + half,
            )
            drawPath(line, brush, style = Stroke((0.8f + 2.5f * lit + near * 0.9f) * u, cap = StrokeCap.Round))
        }
        // A soft dark behind the words, so they read over the lines.
        val shade = 112 * u
        scale(1f, 0.62f) {
            drawCircle(
                Brush.radialGradient(
                    0f to dark.copy(alpha = 0.8f), 0.55f to dark.copy(alpha = 0.64f), 1f to dark.copy(alpha = 0f),
                    center = center, radius = shade,
                ),
                shade,
            )
        }
    }
}

// -------------------------------------------------------------- meditation

/**
 * Meditation's ring: a fine line that shortens as [gone] goes from 0 to 1, a soft light at its end,
 * and over the words a lotus that opens and closes a little, slowly, like a breath. Full, with no
 * light, once [complete].
 */
@Composable
fun QuietRing(gone: () -> Float, complete: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val look = LocalLook.current
    val track = MaterialTheme.colorScheme.outlineVariant
    val frameNow by rememberFrameNow()
    val petal = remember { Path() }
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val u = size.minDimension / 300f
            val breath = 0.5f + 0.5f * sin(frameNow % 8000L / 8000f * TURN)
            val r = 136 * u
            val paint = look.paint(center - Offset(r, r), center + Offset(r, r))
            drawCircle(track, r, style = Stroke(2 * u))
            val from = if (complete) TOP else TOP + 360f * gone().coerceIn(0f, 1f)
            val sweep = 270f - from
            arc(paint, center, r, 7 * u, from, sweep, alpha = 0.13f)
            arc(paint, center, r, 3 * u, from, sweep, cap = StrokeCap.Round)
            if (!complete) {
                val at = around(center, r, from)
                glow(look.paintA, 0.7f, at, (13 + 4 * breath) * u)
                drawCircle(Color.White, 4.2f * u, at)
            }
            // The lotus: seven petals from one root, the outer ones behind.
            glow(look.paintB, 0.12f + 0.22f * breath, Offset(center.x, center.y - 52 * u), 62 * u)
            translate(center.x, center.y - 32 * u) {
                for ((i, tall, wide, alpha) in Petals) {
                    petal.rewind()
                    petal.moveTo(0f, -tall * u)
                    petal.cubicTo(wide * u, -tall * 0.64f * u, wide * u, -tall * 0.25f * u, 0f, 0f)
                    petal.cubicTo(-wide * u, -tall * 0.25f * u, -wide * u, -tall * 0.64f * u, 0f, -tall * u)
                    petal.close()
                    rotate(i * (23f + 4 * breath), Offset.Zero) {
                        drawPath(petal, when (abs(i)) { 0 -> look.paintA; 1 -> look.paintB; else -> look.paintC }, alpha = alpha)
                    }
                }
            }
        }
        content()
    }
}

/** A petal of the lotus: which (0 in the middle), how tall, how wide each side, how solid. */
private data class Petal(val i: Int, val tall: Float, val wide: Float, val alpha: Float)

private val Petals = listOf(
    Petal(-3, 30f, 8f, 0.3f), Petal(3, 30f, 8f, 0.3f), Petal(-2, 34f, 9f, 0.5f), Petal(2, 34f, 9f, 0.5f),
    Petal(-1, 38f, 10f, 0.8f), Petal(1, 38f, 10f, 0.8f), Petal(0, 41f, 10.5f, 1f),
)

private fun DrawScope.glow(color: Color, alpha: Float, at: Offset, radius: Float) =
    drawCircle(Brush.radialGradient(listOf(color.copy(alpha = alpha), color.copy(alpha = 0f)), at, radius), radius, at)

// --------------------------------------------------------------- intervals

/** How thick an interval is drawn: the harder, the thicker. */
private fun thickness(i: Intensity) = when (i) {
    Intensity.REST -> 6f
    Intensity.EASY -> 8f
    Intensity.MODERATE -> 10.5f
    Intensity.HARD -> 13f
    Intensity.MAX -> 17f
}

/**
 * A whole interval program round a circle, clockwise from the top: each interval's length to scale,
 * in its intensity's colour, the ones done faded. The current one ([index]) is swollen and fills as
 * [left] goes from 1 to 0, and a thin ring inside empties with it. All lit once [finished].
 */
@Composable
fun ProgramRing(steps: List<FlatStep>, index: Int, left: () -> Float, finished: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val marker = MaterialTheme.colorScheme.onSurface
    val look = LocalLook.current
    val total = remember(steps) { steps.sumOf { it.secs.toLong() }.coerceAtLeast(1) }
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val u = size.minDimension / 300f
            val r = 131 * u
            // Gaps between intervals, narrower when there are many so the colour still shows.
            val gap = if (steps.size > 1) min(1.6f, 360f / steps.size * 0.25f) else 0f
            val usable = 360f - gap * steps.size
            var at = TOP
            steps.forEachIndexed { i, step ->
                val sweep = usable * step.secs.toLong() / total
                val colour = SolidColor(look.intensity(step.intensity))
                if (i == index && !finished) {
                    val filled = sweep * (1 - left().coerceIn(0f, 1f))
                    arc(colour, center, r, 26 * u, at, sweep, alpha = 0.2f)
                    arc(colour, center, r, 22 * u, at, sweep, alpha = 0.28f)
                    arc(colour, center, r, 22 * u, at, filled)
                    drawLine(marker, around(center, 116 * u, at + filled), around(center, 146 * u, at + filled), 2.6f * u, StrokeCap.Round)
                } else {
                    arc(colour, center, r, thickness(step.intensity) * u, at, sweep, alpha = if (i < index && !finished) 0.2f else 0.72f)
                }
                at += sweep + gap
            }
            if (!finished) {
                drawCircle(track, 104 * u, style = Stroke(2 * u))
                steps.getOrNull(index)?.let {
                    arc(SolidColor(look.intensity(it.intensity)), center, 104 * u, 2 * u, TOP, 360f * left().coerceIn(0f, 1f), cap = StrokeCap.Round)
                }
            }
        }
        content()
    }
}
