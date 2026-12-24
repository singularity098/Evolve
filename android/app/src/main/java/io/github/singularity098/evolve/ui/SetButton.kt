package io.github.singularity098.evolve.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import io.github.singularity098.evolve.core.Contrast
import kotlinx.coroutines.delay
import kotlin.math.sin

/**
 * How a set still to do is drawn: its ring, its number and (the next set only) a wash
 * inside. Greys only, no theme colour until it's done; brighter at higher contrast.
 */
private data class SetGreys(val ring: Color, val number: Color, val wash: Color)

@Composable
private fun setGreys(next: Boolean): SetGreys {
    // ring, number, wash: the next set a little brighter, with a faint fill.
    val (r, n, w) = when (LocalContrast.current) {
        Contrast.STANDARD -> if (next) Triple(0.55f, 0.85f, 0.07f) else Triple(0.22f, 0.42f, 0f)
        Contrast.HIGH -> if (next) Triple(0.75f, 0.95f, 0.10f) else Triple(0.40f, 0.60f, 0f)
        Contrast.MAXIMUM -> if (next) Triple(0.90f, 1f, 0.14f) else Triple(0.60f, 0.78f, 0f)
    }
    return SetGreys(Color.White.copy(alpha = r), Color.White.copy(alpha = n), Color.White.copy(alpha = w))
}

/** How long a set takes to fill, and to drain when it's undone. */
private const val POUR_MS = 750
private const val DRAIN_MS = 280

/**
 * A set's button, with its reps on it: a thin, light grey ring while it's to do (the next set's a
 * little brighter, with a soft wash inside). Marked done, it fills with the theme's paint like a
 * glass with water; undone, it drains.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SetButton(reps: UInt, done: Boolean, next: Boolean, size: Dp, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    // How far it has filled. Nothing moves when the button first comes on screen.
    val water = remember { Animatable(if (done) 1f else 0f) }
    LaunchedEffect(done) {
        if (done) water.animateTo(1f, tween((POUR_MS * (1 - water.value)).toInt(), easing = LinearEasing))
        else water.animateTo(0f, tween((DRAIN_MS * water.value).toInt(), easing = LinearEasing))
    }
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .semantics { stateDescription = if (done) "Done" else "To do" },
        contentAlignment = Alignment.Center,
    ) {
        SetFace(reps, next) { water.value }
    }
}

/** What a set's button shows, filled as far as [water], 0 to 1. Sizes are for a 48 dp button, scaled with it. */
@Composable
private fun BoxScope.SetFace(reps: UInt, next: Boolean, water: () -> Float) {
    val look = LocalLook.current
    val greys = setGreys(next)
    val wet = setGreys(next = true)
    val style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal)
    val surface = remember { Path() }
    Box(
        Modifier.matchParentSize().drawBehind {
            if (water() >= 1f) return@drawBehind
            val r = size.minDimension / 2
            val w = (if (next) 1.2f else 1f) * r / 24f
            if (next) drawCircle(greys.wash, r)
            drawCircle(greys.ring, r - w / 2, style = Stroke(w))
        },
    )
    BasicText("$reps", style = style, color = { if (water() > 0f) wet.number else greys.number })
    // The water covers that number, with a dark one in it: the number changes at the surface, as it rises.
    Box(
        Modifier
            .matchParentSize()
            .drawWithContent {
                val p = water()
                if (p <= 0f) return@drawWithContent
                val r = size.minDimension / 2
                val u = r / 24f
                val full = settle(p)
                val level = center.y + r - full * (2 * r + 5 * u)
                // It ripples as it comes in, and is still once it's full.
                val ripple = 3.2f * u * (1 - p)
                surface.rewind()
                surface.moveTo(center.x - r, center.y + r)
                for (i in 0..WAVE_STEPS) {
                    val x = 2 * r * i / WAVE_STEPS
                    surface.lineTo(center.x - r + x, level + sin(x / (7 * u) + p * 9.75f) * ripple)
                }
                surface.lineTo(center.x + r, center.y + r)
                surface.close()
                val corner = Offset(r, r)
                // Filled, not clipped, for a smooth edge; the button's own clip rounds it.
                drawPath(surface, look.paint(center - corner, center + corner))
                clipPath(surface) {
                    this@drawWithContent.drawContent()
                    // A soft light on the glass, near the top.
                    drawOval(
                        Brush.verticalGradient(
                            0f to Color.White.copy(alpha = 0.42f), 1f to Color.White.copy(alpha = 0f),
                            startY = center.y - r * 0.9f, endY = center.y - r * 0.3f,
                        ),
                        topLeft = Offset(center.x - r * 0.62f, center.y - r * 0.9f), size = Size(r * 1.24f, r * 0.56f),
                    )
                }
                drawCircle(look.paintA, r - u / 2, alpha = 0.5f * full, style = Stroke(u))
            }
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        BasicText("$reps", style = style.copy(color = EvolveBackground))
    }
}

/** How many pieces the water's surface is drawn in. */
private const val WAVE_STEPS = 16

/**
 * Whether [finished] has been so long enough to have seen the last set fill: a card waits for it
 * before it fades and folds away. True at once for one that comes on screen finished.
 */
@Composable
fun rememberSettled(finished: Boolean): Boolean {
    var settled by remember { mutableStateOf(finished) }
    LaunchedEffect(finished) {
        if (finished && !settled) delay(POUR_MS.toLong())
        settled = finished
    }
    return finished && settled
}
