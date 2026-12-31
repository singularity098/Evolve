package io.github.singularity098.evolve.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.singularity098.evolve.SleepSync
import io.github.singularity098.evolve.Store
import io.github.singularity098.evolve.WatchData
import io.github.singularity098.evolve.WatchLink
import io.github.singularity098.evolve.core.HeartDetail
import io.github.singularity098.evolve.core.Intensity
import io.github.singularity098.evolve.core.Metric
import io.github.singularity098.evolve.core.Workout
import io.github.singularity098.evolve.core.WorkoutKind
import io.github.singularity098.evolve.core.formatDuration
import io.github.singularity098.evolve.core.kindIsFitness
import java.time.LocalDate
import kotlin.math.roundToInt

/** For these the heart is meant to settle: that's said, rather than the zones. */
private val Calm = setOf(WorkoutKind.MEDITATION, WorkoutKind.BREATHING, WorkoutKind.NERVE_GLIDE)

/** The heart rate now, in the bar of an activity under way, or in a few words why there's none. */
@Composable
fun HeartLine(store: Store, now: Long) {
    val beat by store.watch.last.collectAsStateWithLifecycle()
    // Looked at again each second, as it may stop.
    val status = remember(beat, now / 1000) { store.watch.status() }
    val live = status == WatchLink.Status.LIVE
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.padding(start = 68.dp, end = 16.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (live) PaintedIcon(EvolveIcons.Heart, Modifier.size(16.dp))
        else Icon(EvolveIcons.Heart, null, Modifier.size(16.dp), tint = dim.copy(alpha = 0.5f))
        Text(
            when (status) {
                WatchLink.Status.LIVE -> beat?.let { b ->
                    val ago = (SystemClock.elapsedRealtime() - b.at) / 1000
                    // They come every couple of seconds: only a late one says how old it is.
                    "${b.bpm} bpm" + if (ago >= 5) " · ${ago}s ago" else ""
                } ?: ""
                WatchLink.Status.LOOKING -> "Looking for watch…"
                WatchLink.Status.NO_WATCH -> "No watch connected"
                WatchLink.Status.NO_APP -> "No Evolve on watch. Installed?"
                WatchLink.Status.STARTING -> "Finding pulse…"
                WatchLink.Status.SILENT -> "Watch app not answering"
                WatchLink.Status.NO_READINGS -> "No readings. Watch on wrist?"
                WatchLink.Status.NOT_ALLOWED -> "Allow heart rate in watch app"
                WatchLink.Status.NO_SENSOR -> "No heart sensor on watch"
                WatchLink.Status.REFUSED -> "Open Evolve on watch"
            },
            Modifier.padding(start = 6.dp),
            style = MaterialTheme.typography.bodySmall,
            color = if (live) MaterialTheme.colorScheme.onSurface else dim,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** An activity's heart rate, or, soon after it, that it's still to come from the watch. */
@Composable
fun HeartPanel(store: Store, w: Workout, detail: HeartDetail?) {
    val log = w.heart
    if (log == null || detail == null) {
        val allowed by store.sleep.heartAllowed.collectAsStateWithLifecycle()
        val recent = System.currentTimeMillis() - w.startedAtMs < WatchData.LATE_MS
        if (!allowed || !recent || !kindIsFitness(w.kind)) return
        LaunchedEffect(w.id) { store.sleep.checkHeart(w, tell = false) }
        Panel(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                PaintedIcon(EvolveIcons.Heart, Modifier.size(24.dp))
                Text(
                    "Heart rate shows here once your watch has synced with its app.",
                    Modifier.padding(start = 12.dp).weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { store.sleep.checkHeart(w, tell = true) }) { Text("Check") }
            }
        }
        return
    }
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PaintedIcon(EvolveIcons.Heart, Modifier.size(20.dp))
                Text("Heart rate", Modifier.padding(start = 8.dp), style = MaterialTheme.typography.titleMedium)
            }
            Row {
                Stat("${log.average.roundToInt()}", "average", Modifier.weight(1f))
                Stat("${log.highest}", "highest", Modifier.weight(1f))
                Stat("${log.lowest}", "lowest", Modifier.weight(1f))
            }
            if (detail.samples.size > 1) {
                val points = remember(detail) { detail.samples.map { TimePoint(it.tMs, it.bpm.toDouble()) } }
                val look = LocalLook.current
                val marks = remember(detail, look) {
                    detail.marks.map { m ->
                        // Exercises (and glides) next to each other take turns with the theme's colours.
                        val color = m.intensity?.let { look.intensity(it) } ?: if (m.group % 2u == 0u) look.paintA else look.paintC
                        // What the heart answers to stands out: the hard intervals, and the holds.
                        val shade = when (m.intensity) {
                            null, Intensity.HARD -> 0.2f
                            Intensity.MAX -> 0.3f
                            Intensity.MODERATE -> 0.08f
                            else -> 0f
                        }
                        TimeMark(m.fromMs, m.toMs, m.label, color, shade)
                    }
                }
                TimeChart(points, Modifier.fillMaxWidth().height(if (marks.isEmpty()) 180.dp else 200.dp), fromZero = false, marks = marks) { "${it.roundToInt()} bpm" }
                marksText(w, detail)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = dim) }
            }
            val first = detail.firstThird?.roundToInt()
            val last = detail.lastThird?.roundToInt()
            if (w.kind in Calm && first != null && last != null) {
                Text(
                    when {
                        last < first -> "Settled from $first to $last bpm between the first third and the last."
                        last > first -> "Rose from $first to $last bpm between the first third and the last."
                        else -> "Steady at $first bpm from the first third to the last."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (w.kind !in Calm && detail.samples.size > 1) Zones(detail)
            Text(readingsText(detail), style = MaterialTheme.typography.bodySmall, color = dim)
        }
    }
}

/** What the marks under the chart are. */
private fun marksText(w: Workout, d: HeartDetail): String? = when {
    d.marks.isEmpty() -> null
    w.lifting != null -> "Each dot is a set done, a new colour for each exercise. Tap the chart to see which."
    w.nerve != null -> "Each dot is a set done, a new colour for each glide. Tap the chart to see which."
    w.breath != null -> "The shaded stretches are the breath holds" +
        (if (d.marksAbout) ", about where they were: this was saved before their exact times were kept." else ".") + " Tap the chart to see which."
    else -> "The hard intervals are shaded, and the bars are all of them by how hard they were. Tap the chart to see which."
}

private fun readingsText(d: HeartDetail): String {
    val every = d.everySecs ?: return "Just one reading from the watch."
    val often = when {
        every < 1.5 -> "about one a second"
        every < 90 -> "about one every ${every.roundToInt()} seconds"
        else -> "about one every ${(every / 60).roundToInt().coerceAtLeast(2)} minutes"
    }
    return "${"%,d".format(d.samples.size)} readings, $often." +
        if (every >= 90) " A watch usually takes more while it's recording an activity of its own." else ""
}

@Composable
private fun Zones(d: HeartDetail) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    if (d.zones.isEmpty()) {
        Text("Set your highest heart rate in Settings to see the time in each zone.", style = MaterialTheme.typography.bodySmall, color = dim)
        return
    }
    val look = LocalLook.current
    val longest = d.zones.maxOf { it.secs }.coerceAtLeast(1.0)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Time in each zone", style = MaterialTheme.typography.titleSmall)
        // Hardest at the top, as in the chart.
        d.zones.asReversed().filter { it.secs > 0 }.forEach { z ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(92.dp)) {
                    Text(z.name, style = MaterialTheme.typography.bodySmall)
                    Text(if (z.fromBpm > 0u) "${z.fromBpm}+ bpm" else "below that", style = MaterialTheme.typography.labelSmall, color = dim)
                }
                Box(Modifier.weight(1f).height(16.dp)) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth((z.secs / longest).toFloat().coerceIn(0.02f, 1f))
                            .clip(RoundedCornerShape(8.dp))
                            .background(look.paint()),
                    )
                }
                Text(formatDuration(z.secs), Modifier.padding(start = 10.dp).width(60.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Home's steps: today's so far beside the last week's bars, or the way to allow them once the watch is connected. */
@Composable
fun StepsCard(store: Store, host: Host, version: Int, modifier: Modifier = Modifier) {
    val status by store.sleep.status.collectAsStateWithLifecycle()
    val allowed by store.sleep.stepsAllowed.collectAsStateWithLifecycle()
    val days = remember(version) { store.engine.dailySteps().takeLast(7) }
    if (!allowed) {
        // Not connected at all, the sleep card asks for everything.
        if (status != SleepSync.Status.CONNECTED) return
        StepsTile("Daily steps", "Tap to allow", emptyList(), modifier, host::connectSleep)
        return
    }
    val today = LocalDate.now().toEpochDay()
    val byDay = days.associate { it.day to it.steps.toInt() }
    StepsTile(
        "%,d".format(byDay[today] ?: 0),
        "steps today",
        (6 downTo 0).map { byDay[today - it] ?: 0 },
        modifier,
    ) { store.showGraph.value = Metric.DAILY_STEPS }
}

@Composable
private fun StepsTile(title: String, detail: String, week: List<Int>, modifier: Modifier, onClick: () -> Unit) {
    val look = LocalLook.current
    HomeCard(title, detail, modifier, onClick) {
        val top = week.maxOrNull() ?: 0
        if (top == 0) {
            IconBadge(EvolveIcons.Walk, 40.dp)
        } else {
            // The last seven days, today bright.
            Canvas(Modifier.width(44.dp).height(34.dp)) {
                val step = size.width / week.size
                val gap = 2.dp.toPx()
                week.forEachIndexed { i, n ->
                    val tall = (n.toFloat() / top * size.height).coerceAtLeast(1.5.dp.toPx())
                    drawRoundRect(
                        if (i == week.lastIndex) look.paintA else look.paintB.copy(alpha = 0.6f),
                        Offset(i * step + gap / 2, size.height - tall),
                        Size(step - gap, tall),
                        CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                    )
                }
            }
        }
    }
}
