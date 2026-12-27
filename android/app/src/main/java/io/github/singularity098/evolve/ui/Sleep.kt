package io.github.singularity098.evolve.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.singularity098.evolve.SleepSync
import io.github.singularity098.evolve.Store
import io.github.singularity098.evolve.core.SleepAverages
import io.github.singularity098.evolve.core.SleepNight
import io.github.singularity098.evolve.core.SleepPeriod
import io.github.singularity098.evolve.core.SleepScore
import io.github.singularity098.evolve.core.SleepSpan
import io.github.singularity098.evolve.core.SleepStageKind
import io.github.singularity098.evolve.core.formatHoursMinutes
import io.github.singularity098.evolve.core.formatNumber
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlinx.coroutines.launch

/** From awake down to deep: the order of the night's chart. */
private val StageOrder = listOf(SleepStageKind.AWAKE, SleepStageKind.REM, SleepStageKind.LIGHT, SleepStageKind.ASLEEP, SleepStageKind.DEEP)

private fun stageLabel(k: SleepStageKind) = when (k) {
    SleepStageKind.AWAKE -> "Awake"
    SleepStageKind.REM -> "REM"
    SleepStageKind.LIGHT -> "Light"
    SleepStageKind.DEEP -> "Deep"
    SleepStageKind.ASLEEP -> "Asleep"
}

/** The theme's paint, light to deep; being awake stands out in amber. */
private fun Look.stageColor(k: SleepStageKind): Color = when (k) {
    SleepStageKind.AWAKE -> Color(0xFFF2B86B)
    SleepStageKind.REM -> paintA
    SleepStageKind.LIGHT, SleepStageKind.ASLEEP -> paintB
    SleepStageKind.DEEP -> paintC
}

fun sleepStatusText(s: SleepSync.Status) = when (s) {
    SleepSync.Status.UNAVAILABLE -> "Not on this phone, so sleep can't be read"
    SleepSync.Status.NEEDS_INSTALL -> "Install or update it to read your watch's sleep"
    SleepSync.Status.NOT_CONNECTED -> "Tap to let Evolve read your watch's sleep, heart rate and steps"
    SleepSync.Status.CONNECTED -> "Connected. Tap to change what Evolve may read"
}

/** "Last night" if it ended today, else the day it was woken up from on. */
private fun nightTitle(n: SleepNight) = when {
    n.nap -> "Nap, ${dateLabel(n.endedAtMs)}"
    localDate(n.endedAtMs) == LocalDate.now() -> "Last night"
    else -> dateLabel(n.endedAtMs)
}

/** Bed and wake times by the clock where it was slept. */
private fun nightTimes(n: SleepNight) =
    "${clockLabel(n.startedAtMs / 60_000.0 + n.utcOffsetMin)} – ${clockLabel(n.endedAtMs / 60_000.0 + n.utcOffsetMin)}"

/** Home's way in: last night at a glance, or connecting the watch. */
@Composable
fun SleepCard(store: Store, version: Int, goalMin: UInt, onOpen: () -> Unit) {
    val status by store.sleep.status.collectAsStateWithLifecycle()
    val night = remember(version, goalMin) { store.engine.latestNight() }
    if (night == null && status == SleepSync.Status.UNAVAILABLE) return
    Panel(Modifier.fillMaxWidth(), onClick = onOpen) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            val score = night?.score
            if (score != null) ScoreRing(score, 52.dp) else IconBadge(EvolveIcons.Moon, 42.dp)
            Column(Modifier.padding(start = 14.dp).weight(1f)) {
                Text(night?.let(::nightTitle) ?: "Sleep", style = MaterialTheme.typography.titleMedium)
                Text(
                    when {
                        night != null -> "${formatHoursMinutes(night.asleepSecs)} asleep · ${nightTimes(night)}"
                        status == SleepSync.Status.CONNECTED -> "No nights yet"
                        else -> "Connect your watch"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (night?.score != null) PaintedIcon(EvolveIcons.Moon, Modifier.size(22.dp))
        }
    }
}

/** The nights side by side, the latest (or the one picked) in full, the averages, and every night below. */
@Composable
fun SleepScreen(store: Store, host: Host, onClose: () -> Unit) {
    val version by store.historyVersion.collectAsStateWithLifecycle()
    val library by store.library.collectAsStateWithLifecycle()
    val status by store.sleep.status.collectAsStateWithLifecycle()
    val syncing by store.sleep.syncing.collectAsStateWithLifecycle()
    val goal = library.settings.sleepGoalMin
    val nights by produceState<List<SleepNight>?>(null, version, goal) { value = store.ask { sleepNights() } }
    val averages by produceState<SleepAverages?>(null, version, goal, LocalDate.now()) {
        val now = System.currentTimeMillis()
        value = store.ask { sleepAverages(now, TimeZone.getDefault().getOffset(now) / 60_000) }
    }
    val periods by produceState<Map<SleepZoom, List<SleepPeriod>>>(emptyMap(), version, goal) {
        value = store.ask { SleepZoom.entries.mapNotNull { z -> z.span?.let { z to sleepPeriods(it) } }.toMap() } ?: emptyMap()
    }
    // The night shown. The week, month or year shown is the one it's in, so a tab zooms in or out around it.
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    var zoom by rememberSaveable { mutableStateOf(SleepZoom.NIGHTS) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        BackBar("Sleep", onClose) {
            if (status == SleepSync.Status.CONNECTED) {
                TextButton(onClick = { store.sleep.sync(force = true) }, enabled = !syncing) { Text(if (syncing) "Reading…" else "Refresh") }
            }
        }
        val all = nights ?: return@Column
        val shown = all.find { it.id == picked } ?: all.firstOrNull { !it.nap } ?: all.firstOrNull()
        LazyColumn(state = list, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (status != SleepSync.Status.CONNECTED) item(key = "connect") { Connect(status, host) }
            if (shown == null) {
                if (status == SleepSync.Status.CONNECTED) {
                    item(key = "none") {
                        EmptyMessage(
                            EvolveIcons.Moon, "No nights yet",
                            "In Health Connect, allow your watch's app (OHealth for a OnePlus Watch) to write sleep. Nights show here once the watch has synced to it.",
                        ) { Button(onClick = host::openHealthConnect) { Text("Open Health Connect") } }
                    }
                }
                return@LazyColumn
            }
            val bars = barsAround(zoom, all.filter { !it.nap }, periods[zoom].orEmpty(), wakeDay(shown))
            if (bars.known.isNotEmpty()) {
                item(key = "zoom") { RangePicker(zoom.label, { l -> zoom = SleepZoom.entries.first { it.label == l } }, options = SleepZoom.entries.map { it.label }) }
                item(key = "nights") { BarsPanel(bars, goal.toInt()) { picked = it } }
            }
            val period = if (zoom == SleepZoom.NIGHTS) null else bars.known.find { it.start == bars.shown }?.period
            if (period != null) {
                item(key = "period") { PeriodPanel(period, periodTitle(zoom, bars.shown), bars.average.takeIf { bars.known.size > 1 }) }
            } else {
                item(key = "night") { NightPanel(shown, bars.average.takeIf { zoom == SleepZoom.NIGHTS && bars.known.size > 1 && !shown.nap }) }
            }
            averages?.takeIf { it.year.nights > 0u }?.let { a -> item(key = "averages") { Averages(a) } }
            if (period == null) item(key = "numbers") { NumbersPanel(shown) }
            if (period == null) shown.score?.let { s -> item(key = "score") { ScorePanel(s) } }
            item(key = "history") { SectionTitle("History", Modifier.padding(start = 0.dp)) }
            items(all, key = { it.id }) { n ->
                NightRow(n, period == null && n.id == shown.id) {
                    picked = n.id
                    zoom = SleepZoom.NIGHTS
                    scope.launch { list.animateScrollToItem(0) }
                }
            }
        }
    }
}

@Composable
private fun Connect(status: SleepSync.Status, host: Host) {
    Panel(Modifier.fillMaxWidth()) {
        when (status) {
            SleepSync.Status.UNAVAILABLE ->
                EmptyMessage(EvolveIcons.Moon, "No Health Connect here", "Sleep comes through Android's Health Connect, which this phone doesn't have.")
            SleepSync.Status.NEEDS_INSTALL ->
                EmptyMessage(EvolveIcons.Moon, "Health Connect is needed", "Your watch's app shares sleep through Health Connect. Install or update it, then come back.") {
                    Button(onClick = host::connectSleep) { Text("Get Health Connect") }
                }
            else ->
                EmptyMessage(
                    EvolveIcons.Moon, "Connect your watch",
                    "Evolve reads the sleep, heart rate and steps your watch's app (OHealth for a OnePlus Watch) shares with Health Connect. " +
                        "It only reads, and it stays on this phone and in your exports.",
                ) {
                    Button(onClick = host::connectSleep) { Text("Connect") }
                    TextButton(onClick = host::openHealthConnect) { Text("Open Health Connect") }
                }
        }
    }
}

/** What a bar stands for: a night, or the average night of a week, month or year. */
private enum class SleepZoom(val label: String, val span: SleepSpan?, val shown: Int) {
    NIGHTS("Nights", null, 14),
    WEEKS("Weeks", SleepSpan.WEEK, 12),
    MONTHS("Months", SleepSpan.MONTH, 12),
    YEARS("Years", SleepSpan.YEAR, 6);

    /** The first day of the bar that [d] is in. */
    fun startOf(d: LocalDate): LocalDate = when (this) {
        NIGHTS -> d
        WEEKS -> d.with(TemporalAdjusters.previousOrSame(WeekStart))
        MONTHS -> d.withDayOfMonth(1)
        YEARS -> d.withDayOfYear(1)
    }

    fun back(d: LocalDate, bars: Int): LocalDate = d.minus(
        bars.toLong(),
        when (this) {
            NIGHTS -> ChronoUnit.DAYS
            WEEKS -> ChronoUnit.WEEKS
            MONTHS -> ChronoUnit.MONTHS
            YEARS -> ChronoUnit.YEARS
        },
    )
}

/** The day a night belongs to: the one it was woken up from on, where it was slept. */
private fun wakeDay(n: SleepNight): LocalDate =
    LocalDate.ofEpochDay(Math.floorDiv(n.endedAtMs + n.utcOffsetMin * 60_000L, 86_400_000L))

/** One bar; [nightId] is what a tap picks: the night, or the latest one in the [period]. */
private class SleepBar(
    val start: LocalDate,
    val nightId: String,
    val nights: Int,
    val asleep: Double,
    val deep: Double?,
    val rem: Double?,
    /** The time asleep of the nights that [deep] and [rem] are from. */
    val stagedAsleep: Double,
    val period: SleepPeriod?,
)

/** A row of bars, by their first days: one without nights keeps its place. */
private class Bars(val zoom: SleepZoom, val starts: List<LocalDate>, val latest: Boolean, val shown: LocalDate, val known: List<SleepBar>) {
    /** A night's average over all of them. */
    val average = if (known.isEmpty()) 0.0 else known.sumOf { it.asleep * it.nights } / known.sumOf { it.nights }
}

/** The latest bars if [day] is in them, or else the ones that end with it. */
private fun barsAround(zoom: SleepZoom, nights: List<SleepNight>, periods: List<SleepPeriod>, day: LocalDate): Bars {
    val all = if (zoom == SleepZoom.NIGHTS) {
        nights.map { SleepBar(wakeDay(it), it.id, 1, it.asleepSecs, it.deepSecs, it.remSecs, it.asleepSecs, null) }
    } else {
        periods.map {
            val staged = (it.deepSecs ?: 0.0) + (it.lightSecs ?: 0.0) + (it.remSecs ?: 0.0)
            SleepBar(LocalDate.ofEpochDay(it.firstDay), it.lastNightId, it.nights.toInt(), it.asleepSecs, it.deepSecs, it.remSecs, staged, it)
        }
    }
    val shown = zoom.startOf(day)
    val newest = all.maxOfOrNull { it.start } ?: shown
    val latest = shown > zoom.back(newest, zoom.shown)
    val last = if (latest) newest else shown
    val starts = (zoom.shown - 1 downTo 0).map { zoom.back(last, it) }
    return Bars(zoom, starts, latest, shown, all.filter { it.start in starts.first()..last })
}

private val DayMonth = DateTimeFormatter.ofPattern("MMM d")
private val ShortMonth = DateTimeFormatter.ofPattern("MMM")
private val MonthYear = DateTimeFormatter.ofPattern("MMMM yyyy")
private val ShortMonthYear = DateTimeFormatter.ofPattern("MMM yyyy")

/** "Dec 20 – Dec 26", "December 2026" or "2026". */
private fun periodTitle(zoom: SleepZoom, start: LocalDate): String = when (zoom) {
    SleepZoom.NIGHTS -> DayMonth.format(start)
    SleepZoom.WEEKS -> "${DayMonth.format(start)} – ${DayMonth.format(start.plusDays(6))}"
    SleepZoom.MONTHS -> MonthYear.format(start)
    SleepZoom.YEARS -> "${start.year}"
}

private fun barsTitle(b: Bars): String {
    val (first, last) = b.starts.first() to b.starts.last()
    return when {
        b.latest -> "Last ${b.zoom.shown} ${b.zoom.label.lowercase()}"
        b.zoom == SleepZoom.NIGHTS -> "${DayMonth.format(first)} – ${DayMonth.format(last)}"
        b.zoom == SleepZoom.WEEKS -> "${DayMonth.format(first)} – ${DayMonth.format(last.plusDays(6))}"
        b.zoom == SleepZoom.MONTHS && first.year == last.year -> "${first.year}"
        b.zoom == SleepZoom.MONTHS -> "${ShortMonthYear.format(first)} – ${ShortMonthYear.format(last)}"
        else -> "${first.year} – ${last.year}"
    }
}

/** The two lines under a bar; a month or year only where it changes from the bar [before]. */
private fun barLabels(zoom: SleepZoom, d: LocalDate, before: LocalDate?): Pair<String, String> = when (zoom) {
    SleepZoom.NIGHTS -> d.dayOfWeek.getDisplayName(java.time.format.TextStyle.NARROW, Locale.getDefault()) to "${d.dayOfMonth}"
    SleepZoom.WEEKS -> "${d.dayOfMonth}" to (if (before?.month != d.month) ShortMonth.format(d) else "")
    SleepZoom.MONTHS -> d.month.getDisplayName(java.time.format.TextStyle.NARROW_STANDALONE, Locale.getDefault()) to
        (if (before?.year != d.year) "’%02d".format(d.year % 100) else "")
    SleepZoom.YEARS -> "${d.year}" to ""
}

/** A bar a night (or a week, month or year of them), in its stages, against the goal: tap one to open it. */
@Composable
private fun BarsPanel(b: Bars, goalMin: Int, onPick: (String) -> Unit) {
    val look = LocalLook.current
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val tall = 150.dp
    val top = maxOf(goalMin * 60.0 * 1.08, b.known.maxOf { it.asleep })
    val staged = b.known.any { it.deep != null }
    val byStart = b.known.associateBy { it.start }
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row {
                Text(barsTitle(b), Modifier.alignByBaseline(), style = MaterialTheme.typography.titleMedium)
                Text(
                    "average ${formatHoursMinutes(b.average)}, goal ${formatHoursMinutes(goalMin * 60.0)}",
                    Modifier.weight(1f).padding(start = 8.dp).alignByBaseline(),
                    style = MaterialTheme.typography.bodySmall,
                    color = dim,
                    textAlign = TextAlign.End,
                )
            }
            Box {
                Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    b.starts.forEachIndexed { i, d ->
                        val bar = byStart[d]
                        val on = bar != null && d == b.shown
                        Column(
                            Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (on) look.paintC.copy(alpha = 0.25f) else Color.Transparent)
                                .then(
                                    if (bar == null) Modifier
                                    else Modifier
                                        .selectable(on, role = Role.RadioButton) { onPick(bar.nightId) }
                                        .semantics(mergeDescendants = true) {
                                            contentDescription = "${periodTitle(b.zoom, d)}, " +
                                                (if (b.zoom == SleepZoom.NIGHTS) "" else "average ") + "${formatHoursMinutes(bar.asleep)} asleep"
                                        }
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.padding(start = 2.dp, top = 8.dp, end = 2.dp).fillMaxWidth().height(tall), contentAlignment = Alignment.BottomCenter) {
                                if (bar != null) {
                                    StageBar(bar, Modifier.widthIn(max = 32.dp).fillMaxWidth().height(tall * (bar.asleep / top).toFloat()).alpha(if (on) 1f else 0.72f))
                                }
                            }
                            val ink = if (on) MaterialTheme.colorScheme.onSurface else dim
                            val (upper, lower) = barLabels(b.zoom, d, b.starts.getOrNull(i - 1))
                            listOf(upper to Modifier.padding(top = 4.dp), lower to Modifier.padding(bottom = 4.dp)).forEach { (text, room) ->
                                Text(
                                    text,
                                    room.clearAndSetSemantics {},
                                    style = MaterialTheme.typography.labelSmall, letterSpacing = 0.sp, color = ink, maxLines = 1, softWrap = false,
                                )
                            }
                        }
                    }
                }
                val line = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                Canvas(Modifier.padding(top = 8.dp).fillMaxWidth().height(tall)) {
                    val y = size.height * (1f - (goalMin * 60.0 / top).toFloat())
                    drawLine(line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
                }
            }
            if (staged) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    listOf(SleepStageKind.REM, SleepStageKind.LIGHT, SleepStageKind.DEEP).forEach { k ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(look.stageColor(k)))
                            Text(stageLabel(k), Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium, color = dim)
                        }
                    }
                }
            }
            Text(
                when (b.zoom) {
                    SleepZoom.NIGHTS -> "Dashed line: your goal. Tap a bar for that night."
                    SleepZoom.WEEKS -> "Each bar is a week's average night, from Sunday. Dashed line: your goal."
                    SleepZoom.MONTHS -> "Each bar is a month's average night. Dashed line: your goal."
                    SleepZoom.YEARS -> "Each bar is a year's average night. Dashed line: your goal."
                },
                style = MaterialTheme.typography.bodySmall,
                color = dim,
            )
        }
    }
}

/** Time asleep as a bar, deep at the bottom, then light, then REM. */
@Composable
private fun StageBar(b: SleepBar, modifier: Modifier) {
    val look = LocalLook.current
    val deep = b.deep ?: 0.0
    val rem = b.rem ?: 0.0
    // Whatever the watch didn't tell the depth of goes with the light.
    val light = if (b.deep == null) b.asleep else (b.stagedAsleep - deep - rem).coerceAtLeast(0.0)
    val parts = listOf(SleepStageKind.DEEP to deep, SleepStageKind.LIGHT to light, SleepStageKind.REM to rem).filter { it.second > 0 }
    Canvas(modifier.clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))) {
        val total = parts.sumOf { it.second }
        val gap = 2.dp.toPx()
        var y = size.height
        parts.forEachIndexed { i, (k, secs) ->
            val h = (secs / total).toFloat() * size.height
            val above = if (i == parts.lastIndex) 0f else gap
            drawRect(look.stageColor(k), Offset(0f, y - h + above), Size(size.width, (h - above).coerceAtLeast(1f)))
            y -= h
        }
    }
}

/** A week, month or year's average night; [usual] is the average of the bars around it. */
@Composable
private fun PeriodPanel(p: SleepPeriod, title: String, usual: Double?) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(formatHoursMinutes(p.asleepSecs), style = MaterialTheme.typography.displaySmall)
                    Text(
                        if (p.nights == 1u) "from 1 night" else "average of ${p.nights} nights",
                        style = MaterialTheme.typography.bodyMedium, color = dim,
                    )
                    usual?.let { AgainstAverage(p.asleepSecs - it) }
                }
                p.score?.let { Stat(formatNumber(it, 0u), "average score") }
            }
            if (p.deepSecs == null) NoStages("these nights")
            StageTotals(p.deepSecs, p.lightSecs, p.remSecs, p.awakeSecs, (p.deepSecs ?: 0.0) + (p.lightSecs ?: 0.0) + (p.remSecs ?: 0.0))
        }
    }
}

@Composable
private fun AgainstAverage(by: Double) {
    Text(
        if (abs(by) < 5 * 60) "About your average" else "${formatHoursMinutes(abs(by))} ${if (by > 0) "more" else "less"} than average",
        Modifier.padding(top = 2.dp),
        style = MaterialTheme.typography.bodySmall,
        color = LocalLook.current.accent,
    )
}

/** Why there's no deep, light and REM: they weren't in Health Connect. */
@Composable
private fun NoStages(what: String) {
    Text(
        "No deep, light or REM for $what: your watch's app shared only the times with Health Connect.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** This week, month and year, side by side. */
@Composable
private fun Averages(a: SleepAverages) {
    val today = LocalDate.now()
    Column {
        SectionTitle("Averages", Modifier.padding(start = 0.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(
                "This week" to a.week,
                today.month.getDisplayName(java.time.format.TextStyle.FULL_STANDALONE, Locale.getDefault()) to a.month,
                "${today.year}" to a.year,
            ).forEach { (label, v) ->
                Panel(Modifier.weight(1f)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        val dim = MaterialTheme.colorScheme.onSurfaceVariant
                        Text(label, style = MaterialTheme.typography.labelMedium, color = dim, maxLines = 1)
                        Text(v.asleepSecs?.let { formatHoursMinutes(it) } ?: "–", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Light, maxLines = 1)
                        Text(
                            v.score?.let { "score ${formatNumber(it, 0u)}" } ?: "no nights yet",
                            style = MaterialTheme.typography.labelMedium, color = dim, maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** A night in full; [usual] is the average night to set it against. */
@Composable
private fun NightPanel(n: SleepNight, usual: Double?) {
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(nightTitle(n), style = MaterialTheme.typography.titleMedium)
                    Text(formatHoursMinutes(n.asleepSecs), style = MaterialTheme.typography.displaySmall)
                    Text(nightTimes(n), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    usual?.let { AgainstAverage(n.asleepSecs - it) }
                }
                n.score?.let { s ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        ScoreRing(s, 88.dp)
                        Text(s.label, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelLarge, color = LocalLook.current.accent)
                    }
                }
            }
            if (n.stages.isNotEmpty()) NightChart(n, Modifier.fillMaxWidth().height((chartLevels(n).size * 32 + 20).dp))
            if (n.deepSecs == null) NoStages("this night")
            StageTotals(n.deepSecs, n.lightSecs, n.remSecs, n.awakeSecs, n.asleepSecs)
        }
    }
}

/** The rest of what's known about a night. */
@Composable
private fun NumbersPanel(n: SleepNight) {
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Stat(formatHoursMinutes(n.inBedSecs), "in bed", Modifier.weight(1f))
                Stat(n.efficiency?.let { "${formatNumber(it, 0u)}%" } ?: "–", "efficiency", Modifier.weight(1f))
                Stat(n.awakenings?.toString() ?: "–", "times woken", Modifier.weight(1f))
            }
            val measures = listOfNotNull(
                n.averageHeartRate?.let { formatNumber(it, 0u) to "avg bpm" },
                n.lowestHeartRate?.let { formatNumber(it, 0u) to "low bpm" },
                n.bloodOxygen?.let { "${formatNumber(it, 0u)}%" to "oxygen" },
                n.breathingRate?.let { formatNumber(it, 1u) to "breathing" },
            )
            if (measures.isNotEmpty()) {
                Row(Modifier.fillMaxWidth()) { measures.forEach { (v, label) -> Stat(v, label, Modifier.weight(1f)) } }
            }
        }
    }
}

/** The levels of a night's chart: all the depths if the watch told any apart, so a night without deep sleep shows it. */
private fun chartLevels(n: SleepNight): List<SleepStageKind> {
    val kinds = n.stages.map { it.kind }.toSet()
    val staged = kinds.any { it != SleepStageKind.AWAKE && it != SleepStageKind.ASLEEP }
    return StageOrder.filter { it == SleepStageKind.AWAKE || it in kinds || (staged && it != SleepStageKind.ASLEEP) }
}

/** The night from left to right, a row a stage: the deeper the sleep, the lower it is. */
@Composable
private fun NightChart(n: SleepNight, modifier: Modifier) {
    val look = LocalLook.current
    val measurer = rememberTextMeasurer()
    val style = TextStyle(fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val levels = remember(n) { chartLevels(n) }
    Canvas(modifier.semantics { contentDescription = "The night's sleep stages, ${nightTimes(n)}" }) {
        val names = levels.map { measurer.measure(stageLabel(it), style) }
        val left = names.maxOf { it.size.width } + 10.dp.toPx()
        val foot = 20.dp.toPx()
        val row = (size.height - foot) / levels.size
        val span = (n.endedAtMs - n.startedAtMs).coerceAtLeast(1).toFloat()
        fun xOf(t: Long) = left + (t - n.startedAtMs) / span * (size.width - left)
        fun yOf(k: SleepStageKind) = row * (levels.indexOf(k) + 0.5f)
        levels.forEachIndexed { i, k ->
            drawText(names[i], topLeft = Offset(0f, yOf(k) - names[i].size.height / 2f))
        }
        val block = 20.dp.toPx()
        val round = CornerRadius(4.dp.toPx(), 4.dp.toPx())
        n.stages.forEach { s ->
            val x = xOf(s.fromMs)
            val w = (xOf(s.toMs) - x - 1.dp.toPx()).coerceAtLeast(2.dp.toPx())
            // Times without stages are asleep, on their own row if there is one.
            if (s.kind in levels) drawRoundRect(look.stageColor(s.kind), Offset(x, yOf(s.kind) - block / 2), Size(w, block), round)
        }
        val from = measurer.measure(clockLabel(n.startedAtMs / 60_000.0 + n.utcOffsetMin), style)
        val to = measurer.measure(clockLabel(n.endedAtMs / 60_000.0 + n.utcOffsetMin), style)
        drawText(from, topLeft = Offset(left, size.height - from.size.height))
        drawText(to, topLeft = Offset(size.width - to.size.width, size.height - to.size.height))
    }
}

@Composable
private fun StageTotals(deep: Double?, light: Double?, rem: Double?, awake: Double?, asleep: Double) {
    val look = LocalLook.current
    val rows = listOfNotNull(
        deep?.let { SleepStageKind.DEEP to it },
        light?.let { SleepStageKind.LIGHT to it },
        rem?.let { SleepStageKind.REM to it },
        awake?.let { SleepStageKind.AWAKE to it },
    )
    if (rows.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { (k, secs) ->
            Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth().height(3.dp).background(look.stageColor(k)))
                Text(formatHoursMinutes(secs), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                val share = if (k != SleepStageKind.AWAKE && asleep > 0) " ${formatNumber(100 * secs / asleep, 0u)}%" else ""
                Text(
                    stageLabel(k) + share,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** The score in a ring that fills with it. */
@Composable
private fun ScoreRing(score: SleepScore, size: Dp) {
    val look = LocalLook.current
    val track = MaterialTheme.colorScheme.outlineVariant
    Box(
        Modifier.size(size).semantics(mergeDescendants = true) { contentDescription = "Sleep score, ${score.label}" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val width = this.size.minDimension * 0.08f
            val inset = Offset(width / 2, width / 2)
            val arc = Size(this.size.width - width, this.size.height - width)
            drawArc(track, 0f, 360f, false, inset, arc, style = Stroke(width))
            drawArc(look.paint(), -90f, 3.6f * score.total.toFloat(), false, inset, arc, style = Stroke(width, cap = StrokeCap.Round))
        }
        Text("${score.total}", style = if (size > 60.dp) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleMedium)
    }
}

/** What the score is made of. */
@Composable
private fun ScorePanel(score: SleepScore) {
    val look = LocalLook.current
    val track = MaterialTheme.colorScheme.outlineVariant
    Panel(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("What made the score", style = MaterialTheme.typography.titleMedium)
            score.parts.forEach { p ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row {
                        Text(p.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text("${formatNumber(p.points, 0u)} of ${formatNumber(p.maxPoints, 0u)}", style = MaterialTheme.typography.bodyMedium)
                    }
                    Canvas(Modifier.fillMaxWidth().height(5.dp)) {
                        val round = CornerRadius(size.height / 2, size.height / 2)
                        drawRoundRect(track, cornerRadius = round)
                        if (p.fraction > 0) drawRoundRect(look.paintHorizontal, size = Size((size.width * p.fraction.toFloat()).coerceAtLeast(size.height), size.height), cornerRadius = round)
                    }
                    Text(p.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text(
                "Evolve's own score, so it won't match your watch's app exactly. A guide, not medical advice.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A night in the history: its day, how long, its stages' shares as a bar, and its score. */
@Composable
private fun NightRow(n: SleepNight, open: Boolean, onOpen: () -> Unit) {
    val look = LocalLook.current
    Panel(Modifier.fillMaxWidth(), onClick = onOpen) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(nightTitle(n), style = MaterialTheme.typography.titleSmall, color = if (open) look.accent else MaterialTheme.colorScheme.onSurface)
                Text(
                    "${formatHoursMinutes(n.asleepSecs)} · ${nightTimes(n)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val shares = listOfNotNull(
                    n.deepSecs?.let { SleepStageKind.DEEP to it },
                    n.lightSecs?.let { SleepStageKind.LIGHT to it },
                    n.remSecs?.let { SleepStageKind.REM to it },
                    n.awakeSecs?.let { SleepStageKind.AWAKE to it },
                )
                val total = shares.sumOf { it.second }
                if (n.deepSecs != null && total > 0) {
                    Canvas(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)) {
                        var x = 0f
                        shares.forEach { (k, secs) ->
                            val w = (secs / total).toFloat() * size.width
                            drawRect(look.stageColor(k), Offset(x, 0f), Size(w, size.height))
                            x += w
                        }
                    }
                }
            }
            n.score?.let { s -> Box(Modifier.padding(start = 14.dp)) { ScoreRing(s, 44.dp) } }
        }
    }
}

/** What the data from Health Connect is for: shown when Health Connect's own screens ask. */
@Composable
fun SleepReasons(onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        icon = { PaintedIcon(EvolveIcons.Moon) },
        title = { Text("Your health data in Evolve") },
        text = {
            Text(
                "Evolve reads your sleep, and the heart rate, blood oxygen and breathing rate during it, " +
                    "to show your nights, score them and graph them; your heart rate during activities, to show " +
                    "it with them; and your daily steps. It never writes to Health Connect, and " +
                    "sends none of this anywhere: it stays on this phone, and in the exports you make."
            )
        },
        confirmButton = { TextButton(onClick = onClose) { Text("OK") } },
    )
}
