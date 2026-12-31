package io.github.singularity098.evolve.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import io.github.singularity098.evolve.Store
import io.github.singularity098.evolve.core.Intensity
import io.github.singularity098.evolve.core.RideEstimate
import io.github.singularity098.evolve.core.Workout
import io.github.singularity098.evolve.core.formatDistance
import io.github.singularity098.evolve.core.formatDuration
import kotlin.math.roundToInt

/** "~160 kcal", and never more exact than it can be. */
fun kcalText(kcal: Double): String = "~${"%,d".format(if (kcal < 20) kcal.roundToInt() else (kcal / 5).roundToInt() * 5)} kcal"

/** About what a stationary bike ride burned and how far it went, beside the same time ridden other ways. */
@Composable
fun RidePanel(store: Store, w: Workout) {
    val version = store.library.value
    val r = remember(w, version) { store.engine.rideEstimate(w.id) } ?: return
    val s = store.settings
    val look = LocalLook.current
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PaintedIcon(EvolveIcons.Pulse, Modifier.size(20.dp))
                Text("Estimated burn", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
            }
            Row {
                Stat(kcalText(r.kcal), "burned", Modifier.weight(1f))
                // A distance typed in from the bike itself is above, with the time.
                if (w.distanceM == null) Stat("~${formatDistance(r.distanceM, s.distanceUnit)}", "distance", Modifier.weight(1f))
            }
            if (!r.byInterval) {
                Text("How hard was it?", style = MaterialTheme.typography.bodySmall, color = dim)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Intensity.EASY, Intensity.MODERATE, Intensity.HARD).forEach { i ->
                        FilterChip(selected = r.effort == i, onClick = { store.act { setRideEffort(w.id, i) } }, label = { Text(intensityLabel(i)) })
                    }
                }
            }
            Text("The same ${formatDuration(w.durationSecs)}, ridden another way", style = MaterialTheme.typography.titleSmall)
            val most = maxOf(r.kcal, r.others.maxOfOrNull { it.kcal } ?: 0.0).coerceAtLeast(1.0)
            (listOf("This ride" to r.kcal) + r.others.map { it.label to it.kcal }).forEachIndexed { n, (label, kcal) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.width(104.dp), style = MaterialTheme.typography.bodySmall)
                    Box(Modifier.weight(1f).height(16.dp)) {
                        val bar = Modifier.fillMaxHeight().fillMaxWidth((kcal / most).toFloat().coerceIn(0.02f, 1f)).clip(RoundedCornerShape(8.dp))
                        Box(if (n == 0) bar.background(look.paint()) else bar.background(look.paintB.copy(alpha = 0.4f)))
                    }
                    Text(kcalText(kcal), Modifier.padding(start = 10.dp).width(76.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (r.byInterval && r.hardSecs > 0) Text(hardText(r, w.durationSecs), style = MaterialTheme.typography.bodySmall)
            Text(
                "A rough guide, from " + (if (r.byInterval) "how hard each interval was" else "how hard the ride was") +
                    " and " + (if (r.weighed) "your weight then (${weight(r.weightKg, s)})" else "a weight of ${weight(r.weightKg, s)}: log yours to use it instead") +
                    ". The distance is what that effort does on a flat road. Neither is in the totals or graphs.",
                style = MaterialTheme.typography.bodySmall,
                color = dim,
            )
        }
    }
}

private fun hardText(r: RideEstimate, secs: Double): String {
    val time = (r.hardSecs / secs.coerceAtLeast(1.0) * 100).roundToInt()
    val burn = (r.hardKcal / r.kcal.coerceAtLeast(1.0) * 100).roundToInt()
    return "The hard intervals were $time% of the time and $burn% of the burn. Hard efforts also burn a little more for a while afterwards, which isn't counted."
}
