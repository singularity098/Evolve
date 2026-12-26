package io.github.singularity098.evolve.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.singularity098.evolve.Store
import io.github.singularity098.evolve.core.DistanceUnit
import io.github.singularity098.evolve.core.HistoryFilter
import io.github.singularity098.evolve.core.KindTotal
import io.github.singularity098.evolve.core.PeriodSummary
import io.github.singularity098.evolve.core.Settings
import io.github.singularity098.evolve.core.WorkoutKind
import io.github.singularity098.evolve.core.WorkoutSummary
import io.github.singularity098.evolve.core.distanceIn
import io.github.singularity098.evolve.core.formatDuration
import io.github.singularity098.evolve.core.formatElevation
import io.github.singularity098.evolve.core.formatNumber
import io.github.singularity098.evolve.core.formatWeight
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** How much of the calendar shows at once. */
private enum class Zoom(val label: String) { MONTH("Month"), YEAR("Year"), YEARS("All years") }

@Composable
fun CalendarScreen(store: Store) {
    val version by store.historyVersion.collectAsStateWithLifecycle()
    val library by store.library.collectAsStateWithLifecycle()
    val settings = library.settings
    var zoomName by rememberSaveable { mutableStateOf(Zoom.MONTH.name) }
    val zoom = Zoom.valueOf(zoomName)
    var monthText by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    val month = YearMonth.parse(monthText)
    // A day ("2026-12-02") in the month, a month ("2026-12") in the year, a year ("2026") in all years.
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val today = LocalDate.now()

    fun zoomTo(z: Zoom, at: YearMonth = month) {
        zoomName = z.name
        monthText = at.toString()
        selected = null
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
        Text("Calendar", Modifier.padding(start = 16.dp, top = 16.dp), style = MaterialTheme.typography.headlineMedium)
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Zoom.entries.forEach { z ->
                FilterChip(selected = zoom == z, onClick = { if (zoom != z) zoomTo(z) }, label = { Text(z.label) })
            }
        }
        when (zoom) {
            Zoom.MONTH -> MonthView(store, version, settings, month, selected, today, { monthText = it.toString(); selected = null }, { selected = it })
            Zoom.YEAR -> YearView(store, version, settings, month.year, selected, today, { monthText = YearMonth.of(it, month.monthValue).toString(); selected = null }, { selected = it }, { zoomTo(Zoom.MONTH, it) })
            Zoom.YEARS -> YearsView(store, version, settings, selected, today, { selected = it }, { zoomTo(Zoom.YEAR, YearMonth.of(it, if (it == today.year) today.monthValue else 1)) })
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ------------------------------------------------------------------ month

@Composable
private fun MonthView(
    store: Store,
    version: Int,
    settings: Settings,
    month: YearMonth,
    selected: String?,
    today: LocalDate,
    onMonth: (YearMonth) -> Unit,
    onSelect: (String?) -> Unit,
) {
    val look = LocalLook.current
    val start = WeekStart
    val first = month.atDay(1)
    val end = month.plusMonths(1).atDay(1)
    val workouts = remember(version, month) { store.engine.workoutsBetween(dayStartMs(first), dayStartMs(end)) }
    val summary = remember(version, month) { summarize(store, first, end) }
    val byDay = workouts.groupBy { localDate(it.startedAtMs) }
    // Weeks start on the day chosen in Settings.
    val lead = (first.dayOfWeek.value - start.value + 7) % 7
    val rows = (lead + month.lengthOfMonth() + 6) / 7

    PeriodStepper(
        DateTimeFormatter.ofPattern("MMMM yyyy").format(month),
        "month",
        onPrevious = { onMonth(month.minusMonths(1)) },
        onNext = { onMonth(month.plusMonths(1)) },
    )
    if (month != YearMonth.now()) {
        TextButton(onClick = { onMonth(YearMonth.now()) }, Modifier.fillMaxWidth()) { Text("Back to today") }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        (0L until 7L).map { start.plus(it) }.forEach { d ->
            Text(
                d.getDisplayName(TextStyle.SHORT, Locale.getDefault()),
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
    for (r in 0 until rows) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            for (c in 0 until 7) {
                val n = r * 7 + c - lead + 1
                Box(Modifier.weight(1f).aspectRatio(0.9f).padding(3.dp), contentAlignment = Alignment.Center) {
                    if (n in 1..month.lengthOfMonth()) {
                        val day = month.atDay(n)
                        val list = byDay[day].orEmpty()
                        val isSel = selected == day.toString()
                        Column(
                            Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (list.isNotEmpty()) look.paintC.copy(alpha = 0.25f) else Color.Transparent)
                                .border(
                                    if (isSel || day == today) 2.dp else 0.dp,
                                    if (isSel) look.paintA else if (day == today) look.paintB.copy(alpha = 0.6f) else Color.Transparent,
                                    RoundedCornerShape(12.dp),
                                )
                                // The day's activities show below; tapping it again puts the month back.
                                .clickable { onSelect(if (isSel) null else day.toString()) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                "$n",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (day == today) FontWeight.Medium else FontWeight.Normal,
                                color = if (day.isAfter(today)) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            )
                            if (list.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                                    list.map { it.kind }.distinct().take(3).forEach { k ->
                                        PaintedIcon(kindIcon(k), Modifier.size(12.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    selected?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { day ->
        val list = byDay[day].orEmpty().sortedBy { it.startedAtMs }
        SectionTitle(dateYearLabel(dayStartMs(day)))
        if (list.isEmpty()) Hint(if (day.isAfter(today)) "Still to come." else "A rest day.")
        list.forEach { WorkoutRow(store, it) }
    }
    SectionTitle(DateTimeFormatter.ofPattern("MMMM yyyy").format(month))
    PeriodStats(store, settings, summary, periodDays(first, end, today))
}

// ------------------------------------------------------------------ year

@Composable
private fun YearView(
    store: Store,
    version: Int,
    settings: Settings,
    year: Int,
    selected: String?,
    today: LocalDate,
    onYear: (Int) -> Unit,
    onSelect: (String?) -> Unit,
    onOpenMonth: (YearMonth) -> Unit,
) {
    val first = LocalDate.of(year, 1, 1)
    val end = first.plusYears(1)
    val workouts = remember(version, year) { store.engine.workoutsBetween(dayStartMs(first), dayStartMs(end)) }
    val days = remember(workouts) { workouts.map { localDate(it.startedAtMs) }.toSet() }
    val counts = remember(workouts) { workouts.groupingBy { YearMonth.from(localDate(it.startedAtMs)) }.eachCount() }
    val chosen = selected?.let { runCatching { YearMonth.parse(it) }.getOrNull() }?.takeIf { it.year == year }
    val (from, to) = if (chosen != null) chosen.atDay(1) to chosen.plusMonths(1).atDay(1) else first to end
    val summary = remember(version, from, to) { summarize(store, from, to) }

    PeriodStepper("$year", "year", onPrevious = { onYear(year - 1) }, onNext = { onYear(year + 1) })
    if (year != today.year) {
        TextButton(onClick = { onYear(today.year) }, Modifier.fillMaxWidth()) { Text("Back to this year") }
    }
    for (r in 0 until 4) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            for (c in 0 until 3) {
                val m = YearMonth.of(year, r * 3 + c + 1)
                MiniMonth(
                    m,
                    days,
                    counts[m] ?: 0,
                    selected = m == chosen,
                    today = today,
                    onClick = { onSelect(if (m == chosen) null else m.toString()) },
                    modifier = Modifier.weight(1f).padding(4.dp),
                )
            }
        }
    }

    Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(if (chosen != null) DateTimeFormatter.ofPattern("MMMM yyyy").format(chosen) else "$year", Modifier.weight(1f))
        if (chosen != null) TextButton(onClick = { onOpenMonth(chosen) }) { Text("Open month") }
    }
    if (chosen == null) Hint("Tap a month for its numbers.")
    PeriodStats(store, settings, summary, periodDays(from, to, today))
}

/** One month of the year: a dot for each day, lit on the days with an activity. */
@Composable
private fun MiniMonth(
    month: YearMonth,
    active: Set<LocalDate>,
    count: Int,
    selected: Boolean,
    today: LocalDate,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(14.dp)
    val lead = (month.atDay(1).dayOfWeek.value - WeekStart.value + 7) % 7
    val faint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    Column(
        modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(if (selected) 2.dp else 1.dp, if (selected) look.paintA else MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick)
            .padding(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                month.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                color = if (month == YearMonth.from(today)) look.paintB else MaterialTheme.colorScheme.onSurface,
            )
            if (count > 0) Text("$count", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        // Always six weeks, so every tile is the same height.
        for (r in 0 until 6) {
            Row {
                for (c in 0 until 7) {
                    val n = r * 7 + c - lead + 1
                    Box(Modifier.weight(1f).aspectRatio(1f).padding(1.dp)) {
                        if (n in 1..month.lengthOfMonth()) {
                            val d = month.atDay(n)
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(
                                        when {
                                            d in active -> look.paintC
                                            d == today -> look.paintB.copy(alpha = 0.5f)
                                            else -> faint
                                        }
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ all years

@Composable
private fun YearsView(
    store: Store,
    version: Int,
    settings: Settings,
    selected: String?,
    today: LocalDate,
    onSelect: (String?) -> Unit,
    onOpenYear: (Int) -> Unit,
) {
    val all = remember(version) { store.engine.history(HistoryFilter(emptyList(), "")) }
    val byMonth = remember(all) { all.groupingBy { YearMonth.from(localDate(it.startedAtMs)) }.eachCount() }
    val firstYear = all.minOfOrNull { localDate(it.startedAtMs).year } ?: today.year
    val years = (maxOf(today.year, all.maxOfOrNull { localDate(it.startedAtMs).year } ?: today.year) downTo minOf(firstYear, today.year)).toList()
    val busiest = (byMonth.values.maxOrNull() ?: 0).coerceAtLeast(1)
    val chosen = selected?.toIntOrNull()?.takeIf { it in years }
    val first = all.minOfOrNull { localDate(it.startedAtMs) } ?: today
    val (from, to) = if (chosen != null) LocalDate.of(chosen, 1, 1).let { it to it.plusYears(1) } else first to today.plusDays(1)
    val summary = remember(version, chosen) {
        if (chosen != null) summarize(store, from, to) else store.engine.periodSummary(Long.MIN_VALUE, Long.MAX_VALUE, offsetMin(today))
    }

    Spacer(Modifier.height(8.dp))
    for (row in years.chunked(2)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            row.forEach { y ->
                YearTile(
                    y,
                    (1..12).map { byMonth[YearMonth.of(y, it)] ?: 0 },
                    busiest,
                    selected = y == chosen,
                    onClick = { onSelect(if (y == chosen) null else "$y") },
                    modifier = Modifier.weight(1f).padding(4.dp),
                )
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }

    Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(if (chosen != null) "$chosen" else "All time", Modifier.weight(1f))
        if (chosen != null) TextButton(onClick = { onOpenYear(chosen) }) { Text("Open year") }
    }
    if (chosen == null) Hint("Tap a year for its numbers.")
    PeriodStats(store, settings, summary, periodDays(from, to, today))
}

/** A year: how many activities, and a bar for each month. */
@Composable
private fun YearTile(year: Int, months: List<Int>, busiest: Int, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val shape = RoundedCornerShape(16.dp)
    val faint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    Column(
        modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(if (selected) 2.dp else 1.dp, if (selected) look.paintA else MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("$year", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            val n = months.sum()
            Text(if (n == 1) "1 activity" else "$n activities", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            months.forEach { n ->
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .fillMaxHeight(if (n == 0) 0.06f else 0.15f + 0.85f * n / busiest)
                            .clip(RoundedCornerShape(2.dp))
                            .background(if (n == 0) faint else look.paintC),
                    )
                }
            }
        }
    }
}

// ------------------------------------------------------------------ the numbers

/** The period's numbers: totals, then each kind of activity, then the records. */
@Composable
private fun PeriodStats(store: Store, s: Settings, p: PeriodSummary, days: Long) {
    if (p.activities == 0u && p.byKind.isEmpty()) {
        Hint("Nothing logged.")
        return
    }
    Panel(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
        Column(Modifier.padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row {
                Stat("${p.activities}", "activities", Modifier.weight(1f))
                Stat("${p.activeDays}", "active days", Modifier.weight(1f))
                Stat(longTime(p.totalSecs), "total time", Modifier.weight(1f))
            }
            Row {
                val weeks = days / 7.0
                Stat(if (weeks >= 1) formatNumber(p.activities.toDouble() / weeks, 1u) else "–", "a week", Modifier.weight(1f))
                Stat("${p.longestStreakDays}", "best streak", Modifier.weight(1f))
                if (p.distanceM > 0) Stat(distance(p.distanceM, s.distanceUnit), "distance", Modifier.weight(1f))
                else Stat("${p.activeDays.toLong() * 100 / days.coerceAtLeast(1)}%", "of days", Modifier.weight(1f))
            }
        }
    }

    p.byKind.forEach { k ->
        Panel(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp)) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                IconBadge(kindIcon(k.kind), 38.dp)
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Text(kindHeadline(k, p, s), style = MaterialTheme.typography.titleSmall)
                    Text(kindDetail(k, p, s), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    val records = remember(p) { buildList {
        p.longestId?.let { id -> store.engine.workout(id)?.let { add(Triple("Longest", "${it.name} · ${longTime(p.longestSecs)}", id)) } }
        p.farthestId?.let { id -> store.engine.workout(id)?.let { add(Triple("Farthest", "${it.name} · ${distance(p.farthestM, s.distanceUnit)}", id)) } }
    } }
    val extras = buildList {
        if (p.elevationGainM > 0) add("Climbed ${formatElevation(p.elevationGainM, s.distanceUnit)}")
        if (p.steps > 0u) add("%,d steps".format(p.steps.toLong()))
        if (p.longestHoldSecs > 0) add("Longest breath hold ${formatDuration(p.longestHoldSecs)}")
    }
    if (records.isNotEmpty() || extras.isNotEmpty()) {
        SectionTitle("Records")
        records.forEach { (label, text, id) ->
            Panel(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp), onClick = { store.showWorkout.tryEmit(id) }) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(text, style = MaterialTheme.typography.titleSmall)
                    }
                    Icon(EvolveIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        extras.forEach { Hint(it) }
    }
}

/** "Walked 200 mi", "Meditated 12 h": what was done, in a few words. */
private fun kindHeadline(k: KindTotal, p: PeriodSummary, s: Settings): String {
    val d = distance(k.distanceM, s.distanceUnit)
    val far = k.distanceM > 0
    return when (k.kind) {
        WorkoutKind.WALK -> if (far) "Walked $d" else "Walks"
        WorkoutKind.RUN -> if (far) "Ran $d" else "Runs"
        WorkoutKind.HIKE -> if (far) "Hiked $d" else "Hikes"
        WorkoutKind.BIKE -> if (far) "Rode $d" else "Bike rides"
        WorkoutKind.STATIONARY_BIKE -> if (far) "Pedalled $d indoors" else "Stationary bike"
        WorkoutKind.BOAT -> if (far) "Boated $d" else "Boat rides"
        WorkoutKind.DRIVE -> if (far) "Drove $d" else "Car rides"
        WorkoutKind.PLANE -> if (far) "Flew $d" else "Plane rides"
        WorkoutKind.LIFTING -> if (p.liftingVolumeKg > 0) "Lifted ${formatWeight(p.liftingVolumeKg, s.weightUnit)}" else "Weights"
        WorkoutKind.MEDITATION -> "Meditated ${longTime(k.secs)}"
        WorkoutKind.NERVE_GLIDE -> "Nerve gliding"
        WorkoutKind.BREATHING -> "Breathing"
    }
}

/** "42 times · 31 h · 412,000 steps". */
private fun kindDetail(k: KindTotal, p: PeriodSummary, s: Settings): String = buildList {
    add(if (k.count == 1u) "once" else "${k.count} times")
    if (k.kind != WorkoutKind.MEDITATION) add(longTime(k.secs))
    if (k.kind == WorkoutKind.LIFTING && p.sets > 0u) add("${p.sets} sets, %,d reps".format(p.reps.toLong()))
    // Its own number, not the whole of the breathing: the paced kinds have no rounds.
    if (k.kind == WorkoutKind.BREATHING && p.breathRounds > 0u) add("${p.breathRounds} hold ${if (p.breathRounds == 1u) "round" else "rounds"}")
    if (k.elevationGainM > 0) add("${formatElevation(k.elevationGainM, s.distanceUnit)} up")
    if (k.steps > 0u) add("%,d steps".format(k.steps.toLong()))
    if (k.count > 1u && k.distanceM > 0) add("${distance(k.distanceM / k.count.toDouble(), s.distanceUnit)} each")
}.joinToString(" · ")

// ------------------------------------------------------------------ pieces

/** ‹ title › */
@Composable
private fun PeriodStepper(title: String, what: String, onPrevious: () -> Unit, onNext: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onPrevious) { Icon(EvolveIcons.ChevronLeft, "Previous $what") }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        IconButton(onClick = onNext) { Icon(EvolveIcons.ChevronRight, "Next $what") }
    }
}

@Composable
private fun WorkoutRow(store: Store, w: WorkoutSummary) {
    Panel(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 5.dp),
        onClick = { store.showWorkout.tryEmit(w.id) },
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            IconBadge(kindIcon(w.kind), 38.dp)
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(w.name, style = MaterialTheme.typography.titleSmall)
                Text("${timeLabel(w.startedAtMs)} · ${w.headline}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(EvolveIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Minutes east of UTC on that day, for where the engine's days begin. */
private fun offsetMin(d: LocalDate): Int =
    ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(dayStartMs(d))).totalSeconds / 60

private fun summarize(store: Store, from: LocalDate, to: LocalDate): PeriodSummary =
    store.engine.periodSummary(dayStartMs(from), dayStartMs(to), offsetMin(from))

/** Days in the period so far (a month under way counts up to today). */
private fun periodDays(from: LocalDate, to: LocalDate, today: LocalDate): Long {
    val end = if (to.isAfter(today)) today.plusDays(1) else to
    return ChronoUnit.DAYS.between(from, end).coerceAtLeast(1)
}

/** "45 min", "3 h 20 min", "312 h". */
private fun longTime(secs: Double): String {
    val m = (secs / 60).toLong()
    return when {
        m < 60 -> "$m min"
        m < 6000 && m % 60 != 0L -> "${m / 60} h ${m % 60} min"
        else -> "${m / 60} h"
    }
}

/** "3.2 mi", "48.5 km", "1,204 mi": a tenth until the hundreds. */
private fun distance(m: Double, unit: DistanceUnit): String {
    val v = distanceIn(m, unit)
    val n = if (v >= 100) "%,d".format(Math.round(v)) else formatNumber(v, 1u)
    return "$n ${if (unit == DistanceUnit.KM) "km" else "mi"}"
}
