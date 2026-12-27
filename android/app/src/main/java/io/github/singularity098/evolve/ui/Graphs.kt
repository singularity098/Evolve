package io.github.singularity098.evolve.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.singularity098.evolve.Store
import io.github.singularity098.evolve.core.GraphCard
import io.github.singularity098.evolve.core.GraphGroup
import io.github.singularity098.evolve.core.GraphPoint
import io.github.singularity098.evolve.core.GraphQuery
import io.github.singularity098.evolve.core.GraphSeries
import io.github.singularity098.evolve.core.Metric
import io.github.singularity098.evolve.core.ValueFormat
import io.github.singularity098.evolve.core.WorkoutKind
import io.github.singularity098.evolve.core.formatDuration
import io.github.singularity098.evolve.core.formatHoursMinutes
import io.github.singularity098.evolve.core.formatNumber
import io.github.singularity098.evolve.core.kindIsFitness
import io.github.singularity098.evolve.core.kindLabel
import java.util.TimeZone
import kotlin.math.abs

private class MetricOption(val label: String, val metric: Metric, val exercise: Boolean = false, val kinds: List<WorkoutKind> = emptyList())

/** What the Sleep chip offers, in a row of its own. */
private val SleepOptions = listOf(
    "Score" to Metric.SLEEP_SCORE,
    "Time asleep" to Metric.SLEEP_DURATION,
    "Deep" to Metric.SLEEP_DEEP,
    "REM" to Metric.SLEEP_REM,
    "Light" to Metric.SLEEP_LIGHT,
    "Awake" to Metric.SLEEP_AWAKE,
    "Times woken" to Metric.SLEEP_AWAKENINGS,
    "Efficiency" to Metric.SLEEP_EFFICIENCY,
    "Time in bed" to Metric.SLEEP_IN_BED,
    "Bedtime" to Metric.SLEEP_BEDTIME,
    "Wake time" to Metric.SLEEP_WAKE_TIME,
    "Heart rate" to Metric.SLEEP_HEART_RATE,
    "Lowest heart rate" to Metric.SLEEP_LOWEST_HEART_RATE,
    "Blood oxygen" to Metric.SLEEP_BLOOD_OXYGEN,
    "Breathing rate" to Metric.SLEEP_BREATHING_RATE,
)

private val FromWatch = setOf(Metric.DAILY_STEPS, Metric.HEART_RATE, Metric.HIGHEST_HEART_RATE)

private val OnFoot = listOf(WorkoutKind.WALK, WorkoutKind.RUN, WorkoutKind.HIKE)
private val OnBike = listOf(WorkoutKind.BIKE, WorkoutKind.STATIONARY_BIKE)

private fun groupLabel(g: GraphGroup) = when (g) {
    GraphGroup.BODY -> "Body"
    GraphGroup.STRENGTH -> "Strength"
    GraphGroup.ON_FOOT -> "On foot"
    GraphGroup.BIKE -> "Bike"
    GraphGroup.MIND -> "Mind"
    GraphGroup.EVERYTHING -> "Everything"
}

/** Every graph there is in a group: its cards open the first of these, and the rest are beside it. */
private fun optionsOf(g: GraphGroup): List<MetricOption> = when (g) {
    GraphGroup.BODY -> listOf(
        MetricOption("Body weight", Metric.BODY_WEIGHT),
        MetricOption("Sleep", Metric.SLEEP_DURATION),
        MetricOption("Daily steps", Metric.DAILY_STEPS),
    )
    GraphGroup.STRENGTH -> listOf(
        MetricOption("Estimated 1RM", Metric.EXERCISE_ONE_REP_MAX, exercise = true),
        MetricOption("Heaviest set", Metric.EXERCISE_MAX_WEIGHT, exercise = true),
        MetricOption("Exercise volume", Metric.EXERCISE_VOLUME, exercise = true),
        MetricOption("Exercise reps", Metric.EXERCISE_REPS, exercise = true),
        MetricOption("Lifting volume", Metric.LIFTING_VOLUME),
    )
    GraphGroup.ON_FOOT -> listOf(
        MetricOption("Distance", Metric.DISTANCE, kinds = OnFoot),
        MetricOption("Pace", Metric.PACE, kinds = OnFoot),
        MetricOption("Climb", Metric.ELEVATION_GAIN, kinds = OnFoot),
        MetricOption("Steps", Metric.STEPS, kinds = OnFoot),
    )
    GraphGroup.BIKE -> listOf(
        MetricOption("Distance", Metric.DISTANCE, kinds = OnBike),
        MetricOption("Speed", Metric.SPEED, kinds = OnBike),
        MetricOption("Climb", Metric.ELEVATION_GAIN, kinds = listOf(WorkoutKind.BIKE)),
    )
    GraphGroup.MIND -> listOf(
        MetricOption("Longest breath hold", Metric.BREATH_MAX_HOLD),
        MetricOption("Average breath hold", Metric.BREATH_AVERAGE_HOLD),
        MetricOption("Meditation", Metric.MEDITATION_MINUTES),
    )
    GraphGroup.EVERYTHING -> listOf(
        MetricOption("Activities per week", Metric.WORKOUTS_PER_WEEK),
        MetricOption("Minutes per week", Metric.MINUTES_PER_WEEK),
        // Car, plane and boat rides are trips, not exercise: never in the graphs.
        MetricOption("Duration", Metric.DURATION, kinds = WorkoutKind.entries.filter { kindIsFitness(it) }),
        MetricOption("Average heart rate", Metric.HEART_RATE, kinds = WorkoutKind.entries.filter { kindIsFitness(it) }),
        MetricOption("Highest heart rate", Metric.HIGHEST_HEART_RATE, kinds = WorkoutKind.entries.filter { kindIsFitness(it) }),
    )
}

private val Ranges = listOf("1M" to 30L, "3M" to 91L, "6M" to 182L, "1Y" to 365L, "All" to 0L)

/** A card a measure, in groups; a tap opens its graph in full. */
@Composable
fun GraphsScreen(store: Store) {
    var range by rememberSaveable { mutableStateOf("3M") }
    var group by rememberSaveable { mutableStateOf<GraphGroup?>(null) }
    var metric by rememberSaveable { mutableStateOf(Metric.BODY_WEIGHT) }
    var exerciseId by rememberSaveable { mutableStateOf<String?>(null) }
    // Asked for from Home.
    val asked by store.showGraph.collectAsStateWithLifecycle()
    LaunchedEffect(asked) {
        metric = asked ?: return@LaunchedEffect
        group = GraphGroup.entries.first { g -> optionsOf(g).any { it.metric == metric } }
        store.showGraph.value = null
    }
    // Kept here, so coming back from a graph finds the cards where they were.
    val scroll = rememberScrollState()
    when (val g = group) {
        null -> Overview(store, range, { range = it }, scroll) { card ->
            metric = card.metric
            card.exerciseId?.let { exerciseId = it }
            group = card.group
        }
        // Another graph asked for starts the page afresh.
        else -> key(g, metric) { GraphPage(store, g, metric, exerciseId, range, { range = it }) { group = null } }
    }
}

/** One of a few, picked from a row in one frame: how far back the graphs go, unless given other [options]. */
@Composable
internal fun RangePicker(range: String, onRange: (String) -> Unit, modifier: Modifier = Modifier, options: List<String> = Ranges.map { it.first }) {
    val look = LocalLook.current
    Row(
        modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
            .padding(3.dp)
            .selectableGroup(),
    ) {
        options.forEach { label ->
            val on = label == range
            Box(
                Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(if (on) look.paintC.copy(alpha = 0.45f) else Color.Transparent)
                    .selectable(on, role = Role.RadioButton) { onRange(label) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Overview(store: Store, range: String, onRange: (String) -> Unit, scroll: ScrollState, onOpen: (GraphCard) -> Unit) {
    val version by store.historyVersion.collectAsStateWithLifecycle()
    val library by store.library.collectAsStateWithLifecycle()
    val cards by produceState<List<GraphCard>?>(null, version, library, range) {
        val days = Ranges.first { it.first == range }.second
        value = store.ask { graphCards(days.takeIf { it > 0 }?.toUInt(), System.currentTimeMillis()) }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(scroll).padding(horizontal = 16.dp)) {
        Text("Graphs", Modifier.padding(top = 16.dp, bottom = 12.dp), style = MaterialTheme.typography.headlineMedium)
        val all = cards ?: return@Column
        if (all.isEmpty()) {
            EmptyMessage(EvolveIcons.Chart, "Nothing to show yet", "Activities, weigh-ins and sleep show here as they're saved.")
            return@Column
        }
        RangePicker(range, onRange)
        all.groupBy { it.group }.forEach { (g, those) ->
            SectionTitle(groupLabel(g), Modifier.padding(start = 0.dp))
            those.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { c -> MeasureCard(c, Modifier.weight(1f).fillMaxHeight()) { onOpen(c) } }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** A card's number: whole once it's large (thousands apart) and in minutes, but not a body weight. */
private fun cardNumber(c: GraphCard, v: Double): String = when (c.format) {
    ValueFormat.NUMBER -> when {
        c.metric != Metric.BODY_WEIGHT && (abs(v) >= 100 || c.unit == "min") -> "%,.0f".format(v)
        else -> formatNumber(v, 1u)
    }
    ValueFormat.DURATION -> formatDuration(v)
    ValueFormat.HOURS_MINUTES -> formatHoursMinutes(v)
    ValueFormat.CLOCK -> clockLabel(v)
}

/** How it's changed, in words where a plus or minus wouldn't say enough. */
private fun changeText(c: GraphCard): String {
    if (c.points.isEmpty()) return "Nothing in this time"
    val by = c.change ?: return if (c.weekly) "The first week" else "Just one so far"
    // "lb 1RM" changes by so many lb.
    val unit = if (c.format == ValueFormat.NUMBER) c.unit.substringBefore(' ') else ""
    val size = cardNumber(c, abs(by)) + if (unit.isEmpty()) "" else " $unit"
    val none = size == cardNumber(c, 0.0) + if (unit.isEmpty()) "" else " $unit"
    return when {
        c.weekly -> if (none) "Your average" else "$size ${if (by > 0) "above" else "below"} average"
        none -> "No change"
        c.unit.startsWith("/") -> "$size ${if (by < 0) "faster" else "slower"}"
        else -> (if (by > 0) "+" else "−") + size
    }
}

@Composable
private fun MeasureCard(c: GraphCard, modifier: Modifier, onOpen: () -> Unit) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Panel(modifier, onClick = onOpen) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(c.title, style = MaterialTheme.typography.bodySmall, color = dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row {
                Text(
                    c.latest?.let { cardNumber(c, it) } ?: "–",
                    Modifier.alignByBaseline(),
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1,
                )
                if (c.latest != null && c.format != ValueFormat.HOURS_MINUTES && c.unit.isNotEmpty()) {
                    Text(
                        c.unit,
                        Modifier.alignByBaseline().padding(start = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = dim,
                        maxLines = 1,
                    )
                }
            }
            Sparkline(c, Modifier.fillMaxWidth().height(44.dp))
            Text(
                changeText(c),
                style = MaterialTheme.typography.labelMedium,
                color = if (c.points.isEmpty()) dim else LocalLook.current.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** A card's small graph: bars for weeks added up (the last seven days bright), a line for the rest. */
@Composable
private fun Sparkline(c: GraphCard, modifier: Modifier) {
    val look = LocalLook.current
    val pts = c.points
    Canvas(modifier) {
        if (pts.isEmpty()) return@Canvas
        val w = size.width
        val h = size.height
        if (c.weekly) {
            val top = pts.maxOf { it.value }.takeIf { it > 0 } ?: 1.0
            // The first few weeks leave room at the left: the newest is always at the right.
            val step = w / pts.size.coerceAtLeast(4)
            val gap = (step * 0.22f).coerceAtMost(3.dp.toPx())
            val round = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            pts.forEachIndexed { i, p ->
                val tall = (p.value / top).toFloat() * h
                // A week of nothing keeps its place, as a line along the bottom.
                val bar = tall.coerceAtLeast(1.5.dp.toPx())
                val last = i == pts.lastIndex
                drawRoundRect(
                    if (last) look.paintA else look.paintB.copy(alpha = 0.6f),
                    Offset(w - (pts.size - i) * step + gap / 2, h - bar),
                    Size(step - gap, bar),
                    round,
                )
            }
            return@Canvas
        }
        val dot = 4.dp.toPx()
        val t0 = pts.first().tMs
        val span = (pts.last().tMs - t0).coerceAtLeast(1).toFloat()
        val lo = pts.minOf { it.value }
        val spread = (pts.maxOf { it.value } - lo).takeIf { it > 1e-9 }
        fun at(p: GraphPoint) = Offset(
            if (pts.size == 1) w - dot else dot + (p.tMs - t0) / span * (w - 2 * dot),
            if (spread == null) h / 2 else h - dot - ((p.value - lo) / spread).toFloat() * (h - 2 * dot),
        )
        val line = Path()
        pts.forEachIndexed { i, p -> at(p).let { if (i == 0) line.moveTo(it.x, it.y) else line.lineTo(it.x, it.y) } }
        if (pts.size > 1) {
            val area = Path().apply {
                addPath(line)
                lineTo(w - dot, h)
                lineTo(dot, h)
                close()
            }
            drawPath(area, look.paintB.copy(alpha = 0.14f))
            drawPath(line, look.paintB, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        drawCircle(look.paintA, dot, at(pts.last()))
    }
}

/** One graph in full, with the others of its group to hand. */
@Composable
private fun GraphPage(
    store: Store,
    group: GraphGroup,
    metric: Metric,
    exercise: String?,
    range: String,
    onRange: (String) -> Unit,
    onClose: () -> Unit,
) {
    val version by store.historyVersion.collectAsStateWithLifecycle()
    val library by store.library.collectAsStateWithLifecycle()
    val options = remember(group) { optionsOf(group) }
    var optionIndex by rememberSaveable { mutableStateOf(options.indexOfFirst { it.metric == metric }.coerceAtLeast(0)) }
    var exerciseId by rememberSaveable { mutableStateOf(exercise ?: library.exercises.firstOrNull()?.id) }
    var kind by rememberSaveable { mutableStateOf<WorkoutKind?>(null) }
    var sleepIndex by rememberSaveable { mutableStateOf(SleepOptions.indexOfFirst { it.second == Metric.SLEEP_DURATION }) }
    val option = options[optionIndex]
    val sleep = option.metric == Metric.SLEEP_DURATION
    val days = Ranges.first { it.first == range }.second
    val series = remember(version, library, optionIndex, sleepIndex, exerciseId, kind, range) {
        val now = System.currentTimeMillis()
        store.engine.graph(
            GraphQuery(
                metric = if (sleep) SleepOptions[sleepIndex].second else option.metric,
                exerciseId = exerciseId,
                // All of a group is only its own kinds: on foot leaves the bike's distances out.
                kinds = kind?.takeIf { it in option.kinds }?.let { listOf(it) } ?: option.kinds,
                sinceMs = if (days == 0L) null else now - days * 86_400_000,
                utcOffsetMin = TimeZone.getDefault().getOffset(now) / 60_000,
            )
        )
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
        BackBar(groupLabel(group), onClose)
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(options.size) { i ->
                FilterChip(selected = i == optionIndex, onClick = { optionIndex = i }, label = { Text(options[i].label) })
            }
        }
        if (option.exercise) {
            var open by remember { mutableStateOf(false) }
            Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                OutlinedButton(onClick = { open = true }) {
                    Icon(EvolveIcons.Dumbbell, null, Modifier.size(18.dp))
                    Text(
                        library.exercises.find { it.id == exerciseId }?.name ?: "Choose an exercise",
                        Modifier.padding(horizontal = 8.dp),
                    )
                    Icon(EvolveIcons.ChevronDown, null, Modifier.size(18.dp))
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    library.exercises.forEach { e ->
                        DropdownMenuItem(text = { Text(e.name) }, onClick = { exerciseId = e.id; open = false })
                    }
                }
            }
        }
        if (sleep) {
            LazyRow(
                Modifier.padding(top = 8.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(SleepOptions.size) { i ->
                    FilterChip(selected = i == sleepIndex, onClick = { sleepIndex = i }, label = { Text(SleepOptions[i].first) })
                }
            }
        }
        if (option.kinds.size > 1) {
            LazyRow(
                Modifier.padding(top = 8.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { FilterChip(selected = kind == null || kind !in option.kinds, onClick = { kind = null }, label = { Text("All") }) }
                items(option.kinds) { k ->
                    FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(kindLabel(k)) })
                }
            }
        }
        RangePicker(range, onRange, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        Panel(Modifier.fillMaxWidth().padding(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(series.title, style = MaterialTheme.typography.titleMedium)
                if (series.points.isEmpty()) {
                    if (sleep) EmptyMessage(EvolveIcons.Moon, "Nothing to show yet", "Nights in this time show here, if your watch records this. Connect it from Home.")
                    else if (option.metric in FromWatch) EmptyMessage(EvolveIcons.Heart, "Nothing to show yet", "This comes from your watch, through Health Connect. Connect it from Home.")
                    else EmptyMessage(EvolveIcons.Chart, "Nothing to show yet", "Activities and weigh-ins in this time show here as they're saved.")
                } else {
                    LineChart(series, Modifier.fillMaxWidth().height(260.dp).padding(top = 12.dp))
                }
            }
        }
        if (series.points.size >= 2) Summary(series)
    }
}

private fun valueText(s: GraphSeries, v: Double): String = when (s.format) {
    ValueFormat.NUMBER -> if (s.unit == "steps") "%,.0f".format(v) else formatNumber(v, if (abs(v) >= 100) 0u else 1u)
    ValueFormat.DURATION -> formatDuration(v)
    ValueFormat.HOURS_MINUTES -> formatHoursMinutes(v)
    ValueFormat.CLOCK -> clockLabel(v)
}

/** With its unit, where it has one. */
private fun fullText(s: GraphSeries, v: Double): String =
    valueText(s, v) + if (s.format == ValueFormat.NUMBER && s.unit.isNotEmpty()) " ${s.unit}" else ""

@Composable
private fun Summary(series: GraphSeries) {
    val pts = series.points
    // Lower is better for pace.
    val lowerBetter = series.unit.startsWith("/")
    val best = if (lowerBetter) pts.minOf { it.value } else pts.maxOf { it.value }
    val change = pts.last().value - pts.first().value
    val changeText = if (series.format == ValueFormat.CLOCK) formatHoursMinutes(abs(change) * 60) else valueText(series, abs(change))
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Stat(fullText(series, pts.last().value), "latest", Modifier.weight(1f))
        if (series.averaged) Stat(fullText(series, pts.map { it.value }.average()), "average", Modifier.weight(1f))
        else Stat(fullText(series, best), "best", Modifier.weight(1f))
        Stat((if (change >= 0) "+" else "−") + changeText, "change", Modifier.weight(1f))
    }
}

@Composable
private fun LineChart(series: GraphSeries, modifier: Modifier) {
    val look = LocalLook.current
    val measurer = rememberTextMeasurer()
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val textColor = MaterialTheme.colorScheme.onSurface
    var selected by remember(series) { mutableStateOf<Int?>(null) }
    val pts = series.points
    val t0 = pts.first().tMs
    val t1 = pts.last().tMs.coerceAtLeast(t0 + 1)
    var lo = pts.minOf { it.value }
    var hi = pts.maxOf { it.value }
    if (hi - lo < 1e-9) {
        lo -= 1
        hi += 1
    }
    val pad = (hi - lo) * 0.1
    lo -= pad
    hi += pad
    // Times of day and hours are wider than numbers: the chart starts clear of them.
    val left = if (series.format == ValueFormat.NUMBER || series.format == ValueFormat.DURATION) 52f
    else remember(series) {
        (0..3).maxOf { measurer.measure(valueText(series, lo + (hi - lo) * it / 3), TextStyle(fontSize = 10.sp)).size.width } + 12f
    }
    fun xOf(t: Long, w: Float) = left + (if (pts.size == 1) 0.5f else (t - t0).toFloat() / (t1 - t0)) * (w - left - 8f)
    fun yOf(v: Double, h: Float) = (h - 24f) - ((v - lo) / (hi - lo)).toFloat() * (h - 36f)
    fun nearest(x: Float, w: Float): Int = pts.indices.minBy { abs(xOf(pts[it].tMs, w) - x) }

    Canvas(
        modifier
            .pointerInput(series) { detectTapGestures { o -> selected = nearest(o.x, size.width.toFloat()) } }
            .pointerInput(series) {
                detectDragGesturesAfterLongPress { change, _ -> selected = nearest(change.position.x, size.width.toFloat()) }
            },
    ) {
        val w = size.width
        val h = size.height
        val style = TextStyle(fontSize = 10.sp, color = labelColor)
        for (i in 0..3) {
            val v = lo + (hi - lo) * i / 3
            val y = yOf(v, h)
            drawLine(grid, Offset(left, y), Offset(w, y), 1f)
            drawText(measurer, valueText(series, v), Offset(0f, y - 14f), style)
        }
        // Measured first: drawn straight off, it's cut to what's left of the canvas below it.
        drawText(measurer.measure(shortDate(t0), style), topLeft = Offset(left, h - 14f))
        if (pts.size > 1) {
            val end = measurer.measure(shortDate(t1), style)
            drawText(end, topLeft = Offset(w - end.size.width, h - 14f))
        }
        val line = Path()
        val area = Path()
        pts.forEachIndexed { i, p ->
            val x = xOf(p.tMs, w)
            val y = yOf(p.value, h)
            if (i == 0) {
                line.moveTo(x, y)
                area.moveTo(x, h - 24f)
                area.lineTo(x, y)
            } else {
                line.lineTo(x, y)
                area.lineTo(x, y)
            }
        }
        area.lineTo(xOf(pts.last().tMs, w), h - 24f)
        area.close()
        drawPath(area, Brush.verticalGradient(listOf(look.paintB.copy(alpha = 0.30f), Color.Transparent), startY = 0f, endY = h))
        drawPath(line, look.paintHorizontal, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (pts.size <= 60) {
            pts.forEach { p -> drawCircle(look.paintA, 3.5.dp.toPx(), Offset(xOf(p.tMs, w), yOf(p.value, h))) }
        }
        selected?.let { i ->
            val p = pts[i]
            val x = xOf(p.tMs, w)
            val y = yOf(p.value, h)
            drawLine(textColor.copy(alpha = 0.4f), Offset(x, 0f), Offset(x, h - 24f), 1.5f)
            drawCircle(Color.White, 6.dp.toPx(), Offset(x, y))
            drawCircle(look.paintB, 4.dp.toPx(), Offset(x, y))
            val label = measurer.measure(
                "${fullText(series, p.value)} · ${shortDate(p.tMs)}",
                TextStyle(fontSize = 12.sp, color = textColor),
            )
            val lx = (x - label.size.width / 2).coerceIn(left, w - label.size.width)
            drawText(label, topLeft = Offset(lx, 0f))
        }
    }
}
