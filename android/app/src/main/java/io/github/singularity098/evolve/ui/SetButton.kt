package io.github.singularity098.evolve.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import io.github.singularity098.evolve.core.Contrast
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.PI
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

/** How long the ink takes to spread, to draw back, and for the splash round it to go. */
private const val INK_MS = 550
private const val UNDO_MS = 280
private const val SPLASH_MS = 900

/**
 * A set's button, with its reps on it: a thin, light grey ring while it's to do (the next set's a
 * little brighter, with a soft wash inside). Marked done, the theme's paint spreads through it like
 * ink from where the finger was (from the middle if it was done some other way, as from the
 * notification) with a small splash round it; undone, it draws back.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SetButton(reps: UInt, done: Boolean, next: Boolean, size: Dp, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    val look = LocalLook.current
    val greys = setGreys(next)
    val ink = remember { Animatable(if (done) 1f else 0f) }
    val splash = remember { Animatable(1f) }
    var shown by remember { mutableStateOf(done) }
    LaunchedEffect(done) {
        // Nothing moves when the button first comes on screen.
        if (done == shown) return@LaunchedEffect
        shown = done
        if (done) {
            launch {
                splash.snapTo(0f)
                splash.animateTo(1f, tween(SPLASH_MS, easing = LinearEasing))
            }
            ink.animateTo(1f, tween((INK_MS * (1 - ink.value)).toInt(), easing = LinearEasing))
        } else {
            splash.snapTo(1f)
            ink.animateTo(0f, tween((UNDO_MS * ink.value).toInt(), easing = LinearEasing))
        }
    }
    // Where the finger went down, from the middle, for as long as that's what is being shown.
    val touches = remember { MutableInteractionSource() }
    var finger by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(touches) {
        touches.interactions.collectLatest {
            if (it is PressInteraction.Press) finger = it.pressPosition
            if (it is PressInteraction.Release || it is PressInteraction.Cancel) {
                delay(SPLASH_MS.toLong())
                finger = null
            }
        }
    }
    val circle = remember { Path() }
    Box(
        Modifier
            .size(size)
            .drawBehind { drawSet(ink.value, splash.value, done, finger, look, greys, next, circle) }
            .clip(CircleShape)
            .combinedClickable(
                interactionSource = touches,
                indication = LocalIndication.current,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .semantics { stateDescription = if (done) "Done" else "To do" },
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            "$reps",
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Normal),
            color = {
                // Over the ink it turns dark, as the ink reaches it.
                val p = ink.value
                if (p <= 0f) greys.number
                else lerp(lerp(EvolveBackground, Color.White, 0.85f), EvolveBackground, smoothStep(0.2f, 0.5f, p))
            },
        )
    }
}

/**
 * Whether [finished] has been so long enough to have seen the last set's ink spread: a card waits
 * for it before it fades and folds away. True at once for one that comes on screen finished.
 */
@Composable
fun rememberSettled(finished: Boolean): Boolean {
    var settled by remember { mutableStateOf(finished) }
    LaunchedEffect(finished) {
        if (finished && !settled) delay(INK_MS + 150L)
        settled = finished
    }
    return finished && settled
}

/** Sizes are in dp on a 48 dp button, scaled with it. [ink] is how far it has spread, [splash] how far that has gone. */
private fun DrawScope.drawSet(
    ink: Float, splash: Float, done: Boolean, finger: Offset?, look: Look, greys: SetGreys, next: Boolean, circle: Path,
) {
    val full = size.minDimension / 2
    val u = full / 24f
    if (ink < 1f) {
        if (next) drawCircle(greys.wash, full)
        val w = (if (next) 1.2f else 1f) * u
        drawCircle(greys.ring, full - w / 2, style = Stroke(w))
    }
    if (ink <= 0f) return
    val spread = settle(ink)
    if (done && splash < 1f) {
        val out = settle(splash)
        drawCircle(look.paintA, full + 15 * u * out, alpha = 0.75f * (1 - splash), style = Stroke(2.4f * u * (1 - splash)))
        for (i in 0 until 8) {
            drawCircle(look.paintA, 1.7f * u * (1 - splash), around(center, full + (4 + 14 * out) * u, i * 45f + 11.5f), alpha = 1 - splash)
        }
    }
    // It swells a little as it fills.
    val swell = (splash * SPLASH_MS / 420f).coerceAtMost(1f)
    val r = full * if (done) 1 + 0.1f * sin(swell * PI.toFloat()) * (1 - swell * 0.4f) else 1f
    val under = Offset(center.x, center.y + 2.5f * u)
    val reach = r + 4 * u
    drawCircle(
        Brush.radialGradient(
            r * 0.7f / reach to look.paintB.copy(alpha = 0.45f * spread), 1f to look.paintB.copy(alpha = 0f),
            center = under, radius = reach,
        ),
        reach, under,
    )
    val corner = Offset(full, full)
    circle.rewind()
    circle.addOval(Rect(center, r))
    clipPath(circle) {
        val from = finger ?: center
        drawCircle(look.paint(center - corner, center + corner), full * 2.05f * spread, center + (from - center) * (1 - spread))
        if (spread > 0.5f) {
            // Light from the top left, a little shade at the bottom right.
            drawCircle(
                Brush.radialGradient(
                    0f to Color.White.copy(alpha = 0.34f * spread), 0.5f to Color.White.copy(alpha = 0f), 1f to Color(6, 10, 30).copy(alpha = 0.22f * spread),
                    center = Offset(center.x - 8 * u, center.y - 11 * u), radius = full * 1.7f,
                ),
                r,
            )
        }
    }
}
