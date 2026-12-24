package io.github.singularity098.evolve.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import io.github.singularity098.evolve.core.Contrast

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

/**
 * A set's button, with its reps on it: a thin, light grey ring while it's to do (the next set's a
 * little brighter, with a soft wash inside), and a disc filled with the theme's paint once it's
 * done. It changes at once, with no animation (owner, 2026-12-24). Sizes are for a 48 dp button,
 * scaled with it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SetButton(reps: UInt, done: Boolean, next: Boolean, size: Dp, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
    val look = LocalLook.current
    val greys = setGreys(next)
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .drawBehind {
                val r = this.size.minDimension / 2
                if (done) {
                    drawCircle(look.paint(), r)
                } else {
                    if (next) drawCircle(greys.wash, r)
                    val w = (if (next) 1.2f else 1f) * r / 24f
                    drawCircle(greys.ring, r - w / 2, style = Stroke(w))
                }
            }
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .semantics { stateDescription = if (done) "Done" else "To do" },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "$reps",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Normal,
            color = if (done) EvolveBackground else greys.number,
        )
    }
}
