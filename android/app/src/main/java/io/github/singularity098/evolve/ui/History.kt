package io.github.singularity098.evolve.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.singularity098.evolve.Store
import io.github.singularity098.evolve.core.HistoryFilter
import io.github.singularity098.evolve.core.TimerMode
import io.github.singularity098.evolve.core.ThinPreview
import io.github.singularity098.evolve.core.LateStart
import io.github.singularity098.evolve.core.TrackPoint
import io.github.singularity098.evolve.core.findStops
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt
import io.github.singularity098.evolve.core.Workout
import androidx.compose.material3.Slider
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import io.github.singularity098.evolve.core.WorkoutKind
import io.github.singularity098.evolve.core.formatDistance
import io.github.singularity098.evolve.core.formatDuration
import io.github.singularity098.evolve.core.BreathMode
import io.github.singularity098.evolve.core.breathModeLabel
import io.github.singularity098.evolve.core.formatElevation
import io.github.singularity098.evolve.core.formatNumber
import io.github.singularity098.evolve.core.kindIsFitness
import io.github.singularity098.evolve.core.kindUsesSpeed
import io.github.singularity098.evolve.core.formatPace
import io.github.singularity098.evolve.core.formatSpeed
import io.github.singularity098.evolve.core.kindLabel
import io.github.singularity098.evolve.core.weightIn
import java.time.format.DateTimeFormatter

@Composable
fun HistoryScreen(
    store: Store,
    host: Host,
    open: String?,
    onOpen: (String?) -> Unit,
    mapOpen: Boolean = false,
    onMapOpen: (Boolean) -> Unit = {},
) {
    // Up here, outside the branch, so they're kept while a workout is open.
    var kinds by rememberSaveable { mutableStateOf(setOf<WorkoutKind>()) }
    var query by rememberSaveable { mutableStateOf("") }
    if (open != null) {
        val version by store.historyVersion.collectAsStateWithLifecycle()
        val w = remember(open, version) { store.engine.workout(open) }
        if (w == null) {
            onOpen(null)
            return
        }
        BackHandler { onOpen(null) }
        WorkoutDetail(store, host, w, onClose = { onOpen(null) }, mapOpen = mapOpen, onMapOpen = onMapOpen)
        return
    }
    val version by store.historyVersion.collectAsStateWithLifecycle()
    val list = remember(version, kinds, query) { store.engine.history(HistoryFilter(kinds.toList(), query)) }
    val months = DateTimeFormatter.ofPattern("MMMM yyyy")

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text("History", Modifier.padding(start = 16.dp, top = 16.dp), style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(
            query, { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text("Search names and notes") },
            leadingIcon = { Icon(EvolveIcons.Search, null) },
            trailingIcon = if (query.isNotEmpty()) {
                { IconButton(onClick = { query = "" }) { Icon(EvolveIcons.Close, "Clear") } }
            } else null,
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FilterChip(selected = kinds.isEmpty(), onClick = { kinds = emptySet() }, label = { Text("All") })
            }
            items(WorkoutKind.entries) { k ->
                FilterChip(
                    selected = k in kinds,
                    onClick = { kinds = if (k in kinds) kinds - k else kinds + k },
                    label = { Text(kindLabel(k)) },
                    leadingIcon = { Icon(kindIcon(k), null, Modifier.size(18.dp)) },
                )
            }
        }
        if (list.isEmpty()) {
            EmptyMessage(
                EvolveIcons.History,
                if (kinds.isEmpty() && query.isEmpty()) "No activities yet" else "Nothing matches",
                if (kinds.isEmpty() && query.isEmpty()) "Your finished activities gather here, newest first." else "Try other filters.",
            )
            return@Column
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            var lastMonth = ""
            list.forEach { w ->
                val m = months.format(localDate(w.startedAtMs))
                if (m != lastMonth) {
                    lastMonth = m
                    item(key = "m:$m") { SectionTitle(m, Modifier.padding(start = 0.dp)) }
                }
                item(key = w.id) {
                    Panel(Modifier.fillMaxWidth(), onClick = { onOpen(w.id) }) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(kindIcon(w.kind))
                            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                                Text(w.name, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                Text(
                                    "${dateLabel(w.startedAtMs)} · ${timeLabel(w.startedAtMs)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(w.headline, style = MaterialTheme.typography.bodyMedium)
                            }
                            Icon(EvolveIcons.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkoutDetail(
    store: Store,
    host: Host,
    w: Workout,
    onClose: () -> Unit,
    mapOpen: Boolean,
    onMapOpen: (Boolean) -> Unit,
) {
    val s = store.settings
    var editing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    // Read again when the workout changes (its track thinned, say).
    val track = remember(w) { if (w.gps != null) store.engine.track(w.id) else emptyList() }
    val heart = remember(w) { if (w.heart != null) store.engine.heartDetail(w.id) else null }
    var thinning by rememberSaveable(w.id) { mutableStateOf(false) }
    // Where a trip stood still for a while, and whether it looks like its recording began late.
    val stopped = remember(track) { if (track.size > 2) findStops(track) else emptyList() }
    val late = remember(w) { if (w.gps != null) store.engine.lateStart(w.id) else null }
    var filling by rememberSaveable(w.id) { mutableStateOf(false) }
    var unfilling by remember { mutableStateOf(false) }
    // As Settings say unless the sun/moon button pins light or dark; kept between the small and the full-screen map.
    var pinned by rememberSaveable(w.id) { mutableStateOf<Boolean?>(null) }
    val mapStyle = rememberMapStyle(s, pinned)

    if (mapOpen && thinning && track.size > 2) {
        val close = { thinning = false; onMapOpen(false) }
        BackHandler { close() }
        ThinTrack(store, w, mapStyle, onClose = close)
        return
    }
    if (mapOpen && filling && late != null) {
        val close = { filling = false; onMapOpen(false) }
        BackHandler { close() }
        FillStart(store, w, late, mapStyle, onClose = close)
        return
    }
    if (mapOpen && track.isNotEmpty()) {
        BackHandler { onMapOpen(false) }
        FullMap(track, stopped, mapStyle, onDark = { pinned = it }, onClose = { onMapOpen(false) })
        return
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(EvolveIcons.Back, "Back") }
            Spacer(Modifier.weight(1f))
            if (track.isNotEmpty()) IconButton(onClick = { host.saveGpx(w.id, w.name) }) { Icon(EvolveIcons.Export, "Save as GPX") }
            IconButton(onClick = { editing = true }) { Icon(EvolveIcons.Edit, "Rename") }
            IconButton(onClick = { deleting = true }) { Icon(EvolveIcons.Trash, "Delete") }
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(kindIcon(w.kind), 52.dp)
                Column(Modifier.padding(start = 14.dp)) {
                    Text(w.name, style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "${kindLabel(w.kind)} · ${dateYearLabel(w.startedAtMs)} · ${timeLabel(w.startedAtMs)}" + if (w.manual) " · entered by hand" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (w.notes.isNotBlank()) Text(w.notes, style = MaterialTheme.typography.bodyLarge)

            w.gps?.let { g ->
                if (track.isNotEmpty()) {
                    // A preview: a tap opens the map full screen, to pan and zoom.
                    Box(Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(20.dp))) {
                        TrailMap(track, null, Modifier.fillMaxSize(), interactive = false, style = mapStyle, stopped = stopped)
                        Box(Modifier.matchParentSize().clickable(onClickLabel = "Open the map") { onMapOpen(true) })
                        FilledTonalIconButton(
                            onClick = { onMapOpen(true) },
                            modifier = Modifier.align(Alignment.BottomEnd).padding(10.dp).size(44.dp),
                        ) { Icon(EvolveIcons.Expand, "Open the map") }
                    }
                }
                Panel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row {
                            Stat(formatDistance(g.distanceM, s.distanceUnit), "distance", Modifier.weight(1f))
                            Stat(formatDuration(w.durationSecs), "time", Modifier.weight(1f))
                        }
                        Row {
                            if (kindUsesSpeed(w.kind)) Stat(formatSpeed(g.distanceM, g.movingSecs, s.distanceUnit), "avg speed", Modifier.weight(1f))
                            else Stat(formatPace(g.distanceM, g.movingSecs, s.distanceUnit), "pace", Modifier.weight(1f))
                            Stat(formatDuration(g.movingSecs), "moving", Modifier.weight(1f))
                            if (w.kind == WorkoutKind.PLANE) {
                                // How high a recorded flight went (a drawn one has no altitudes).
                                track.mapNotNull { it.alt }.maxOrNull()?.let { Stat(formatElevation(it, s.distanceUnit), "highest", Modifier.weight(1f)) }
                            } else if (w.kind != WorkoutKind.BOAT) {
                                Stat(formatElevation(g.elevationGainM, s.distanceUnit), "climb", Modifier.weight(1f))
                            }
                        }
                        g.steps?.takeIf { it > 0u }?.let { n ->
                            Row {
                                Stat(formatNumber(n.toDouble(), 0u), "steps", Modifier.weight(1f))
                                // Steps a minute while moving.
                                Stat(
                                    if (g.movingSecs > 0) formatNumber(n.toDouble() / (g.movingSecs / 60.0), 0u) else "–",
                                    "steps/min",
                                    Modifier.weight(1f),
                                )
                            }
                        }
                        if (w.kind == WorkoutKind.PLANE && track.count { it.alt != null } > 1) {
                            Column(Modifier.padding(horizontal = 14.dp)) {
                                Text("Altitude", style = MaterialTheme.typography.titleSmall)
                                AltitudeChart(track, s.distanceUnit, Modifier.fillMaxWidth().height(180.dp).padding(top = 8.dp))
                            }
                        }
                        if (track.size > 2) {
                            Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${formatNumber(track.size.toDouble(), 0u)} points on the map",
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                TextButton(onClick = { thinning = true; onMapOpen(true) }) { Text("Fewer points…") }
                            }
                        }
                        if (stopped.isNotEmpty()) {
                            Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(if (stopped.size == 1) "One stop" else "${stopped.size} stops", style = MaterialTheme.typography.titleSmall)
                                stopped.forEach { st ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(12.dp).clip(CircleShape).background(StopAmber))
                                        Text(
                                            "${timeLabel(st.fromMs)} – ${timeLabel(st.toMs)}",
                                            Modifier.padding(start = 10.dp).weight(1f),
                                            style = MaterialTheme.typography.bodyMedium,
                                        )
                                        Text(
                                            spanLabel((st.toMs - st.fromMs) / 1000.0),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Text(
                                    "Where it stood still for 10 minutes or more: out of the car, or off the boat.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        late?.let { l ->
                            Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                val f = l.filled
                                Text(
                                    if (f != null) "Start filled in: ${formatDistance(f.distanceM, s.distanceUnit)} and ${spanLabel(f.secs)} added"
                                    else "Ended ${formatDistance(l.gapM, s.distanceUnit)} from where the recording began",
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (f == null) {
                                    TextButton(onClick = { filling = true; onMapOpen(true) }) { Text("Late start…") }
                                } else {
                                    TextButton(onClick = { filling = true; onMapOpen(true) }) { Text("Change") }
                                    TextButton(onClick = { unfilling = true }) { Text("Undo") }
                                }
                            }
                        }
                        if (!kindIsFitness(w.kind)) {
                            Text(
                                "A trip: kept out of the trends and graphs.",
                                Modifier.fillMaxWidth(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
            if (w.gps == null) {
                Panel(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(vertical = 14.dp)) {
                        Stat(formatDuration(w.durationSecs), "time", Modifier.weight(1f))
                        w.distanceM?.let { d ->
                            Stat(formatDistance(d, s.distanceUnit), "distance", Modifier.weight(1f))
                            Stat(
                                if (kindUsesSpeed(w.kind)) formatSpeed(d, w.durationSecs, s.distanceUnit)
                                else formatPace(d, w.durationSecs, s.distanceUnit),
                                if (kindUsesSpeed(w.kind)) "speed" else "pace",
                                Modifier.weight(1f),
                            )
                        }
                        w.lifting?.let { l ->
                            val sets = l.exercises.sumOf { e -> e.sets.count { it.done } }
                            Stat("$sets", "sets", Modifier.weight(1f))
                            val vol = l.exercises.sumOf { e -> e.sets.filter { it.done }.sumOf { it.weightKg * it.reps.toDouble() } }
                            Stat(formatNumber(weightIn(vol, s.weightUnit), 0u), "volume (${unitLabel(s)})", Modifier.weight(1f))
                        }
                        w.nerve?.let { n ->
                            Stat("${n.glides.count { it.leftSets + it.rightSets > 0u }}", "glides", Modifier.weight(1f))
                            Stat("${n.glides.sumOf { (it.leftSets + it.rightSets).toInt() }}", "sets", Modifier.weight(1f))
                        }
                        w.breath?.let { b ->
                            if (b.mode == BreathMode.HOLDS) {
                                Stat("${b.rounds.size}", "rounds", Modifier.weight(1f))
                                Stat(formatDuration(b.rounds.maxOfOrNull { it.holdSecs } ?: 0.0), "best hold", Modifier.weight(1f))
                            } else {
                                Stat("${b.cycles}", if (b.cycles == 1u) "cycle" else "cycles", Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            HeartPanel(store, w, heart)
            if (w.kind == WorkoutKind.STATIONARY_BIKE) RidePanel(store, w)
            w.lifting?.let { l ->
                l.exercises.forEachIndexed { ei, e ->
                    Panel(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Text(e.name, style = MaterialTheme.typography.titleMedium)
                            e.sets.forEachIndexed { i, set ->
                                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Set ${i + 1}", Modifier.width(64.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(
                                        if (set.done) "${set.reps} × ${weight(set.weightKg, s)}" else "skipped (${set.targetReps} × ${weight(set.weightKg, s)})",
                                        Modifier.weight(1f),
                                        color = if (set.done) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (set.done && set.reps < set.targetReps) {
                                        Text("of ${set.targetReps}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    heart?.setPeaks?.getOrNull(ei)?.getOrNull(i)?.let { bpm ->
                                        Text(
                                            "$bpm bpm",
                                            Modifier.padding(start = 8.dp),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (set.done) PaintedIcon(EvolveIcons.Check, Modifier.padding(start = 8.dp).size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
            w.nerve?.let { n ->
                Panel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        n.glides.forEach { g ->
                            Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(g.name, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Left ${g.leftSets} of ${g.targetSets} · right ${g.rightSets} of ${g.targetSets} · ${g.reps} reps a set",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (g.leftSets >= g.targetSets && g.rightSets >= g.targetSets) PaintedIcon(EvolveIcons.Check, Modifier.padding(start = 8.dp).size(18.dp))
                            }
                        }
                    }
                }
            }
            w.timer?.let { t ->
                Panel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            when (t.mode) {
                                TimerMode.STOPWATCH -> "Free ride"
                                TimerMode.COUNTDOWN -> "Countdown"
                                TimerMode.PROGRAM -> "Program: ${t.programName}"
                            },
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (t.mode == TimerMode.PROGRAM) {
                            Text(
                                "${t.intervalsDone} of ${t.intervalsTotal} intervals",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            w.breath?.takeIf { it.mode != BreathMode.HOLDS }?.let { b ->
                Panel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text(breathModeLabel(b.mode), style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${breathPattern(b.steps)}\n${b.cycles} of ${b.cyclesTotal} cycles",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            w.breath?.takeIf { it.mode == BreathMode.HOLDS }?.let { b ->
                val best = b.rounds.maxOfOrNull { it.holdSecs }?.coerceAtLeast(1.0) ?: 1.0
                val look = LocalLook.current
                Panel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Breath holds", style = MaterialTheme.typography.titleMedium)
                        b.rounds.forEachIndexed { i, r ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${i + 1}", Modifier.width(28.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Box(Modifier.weight(1f).height(18.dp)) {
                                    Box(
                                        Modifier
                                            .fillMaxHeight()
                                            .fillMaxWidth((r.holdSecs / best).toFloat().coerceIn(0.02f, 1f))
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(look.paint()),
                                    )
                                }
                                Text(formatDuration(r.holdSecs), Modifier.padding(start = 10.dp).width(52.dp))
                            }
                        }
                        if (b.rounds.isEmpty()) Text("No rounds were finished.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (editing) {
        var name by remember { mutableStateOf(w.name) }
        var notes by remember { mutableStateOf(w.notes) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Edit activity") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                    OutlinedTextField(notes, { notes = it }, label = { Text("Notes") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    store.act { updateWorkout(w.id, name.trim().ifEmpty { w.name }, notes.trim()) }
                    editing = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } },
        )
    }
    if (unfilling) {
        ConfirmDialog(
            "Take the filled-in start off?",
            "The activity goes back to how it was recorded.",
            "Take off",
            onConfirm = {
                unfilling = false
                store.act { unfillLateStart(w.id) }
                store.say("Start taken off")
            },
            onClose = { unfilling = false },
        )
    }
    if (deleting) {
        ConfirmDialog(
            "Delete “${w.name}”?",
            "It's removed from your history for good (an export you made keeps it).",
            "Delete",
            onConfirm = {
                store.act { deleteWorkout(w.id) }
                onClose()
            },
            onClose = { deleting = false },
        )
    }
}

/** A saved workout's trail, full screen: drag to pan, pinch to zoom. */
@Composable
private fun FullMap(
    track: List<TrackPoint>,
    stopped: List<io.github.singularity098.evolve.core.TrackStop>,
    style: MapStyle,
    onDark: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    var refit by remember { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize()) {
        TrailMap(track, null, Modifier.fillMaxSize(), recenter = refit, style = style, stopped = stopped)
        FilledTonalIconButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp).size(48.dp),
        ) { Icon(EvolveIcons.Back, "Back") }
        Column(
            Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilledTonalIconButton(onClick = { onDark(!style.dark) }, modifier = Modifier.size(48.dp)) {
                if (style.dark) Icon(EvolveIcons.Sun, "Light map") else Icon(EvolveIcons.Moon, "Dark map")
            }
            FilledTonalIconButton(onClick = { refit++ }, modifier = Modifier.size(48.dp)) {
                Icon(EvolveIcons.Fit, "Show the whole trail")
            }
        }
    }
}

/** The stops' marker colour (as on the map). */
private val StopAmber = Color(0xFFFFA726)

/** A stretch of time in minutes: "40 min", "1 h 5 min". */
private fun spanLabel(secs: Double): String {
    val m = (secs / 60).roundToInt().coerceAtLeast(1)
    return if (m < 60) "$m min" else if (m % 60 == 0) "${m / 60} h" else "${m / 60} h ${m % 60} min"
}

/**
 * Recording began late, so the start of the trip is missing: it's filled in
 * from where the trip ended (taken as where it began) straight to where the
 * recording began, dashed on the map. The slider sets how long the missed
 * part took; the distance, time and start time grow to match. It can be
 * changed or taken off later.
 */
@Composable
private fun FillStart(store: Store, w: Workout, late: LateStart, style: MapStyle, onClose: () -> Unit) {
    val s = store.settings
    val first = ((late.filled?.secs ?: late.suggestedSecs) / 60).roundToInt().coerceAtLeast(1)
    var minutes by rememberSaveable { mutableStateOf(first) }
    val most = maxOf(60, (late.suggestedSecs / 60 * 3).roundToInt(), first)
    var preview by remember { mutableStateOf<List<TrackPoint>?>(null) }
    LaunchedEffect(minutes) {
        if (preview != null) delay(120)
        preview = store.ask { lateStartPreview(w.id, minutes * 60.0) }
    }
    val stopped = remember(preview) { preview?.takeIf { it.size > 2 }?.let { findStops(it) } ?: emptyList() }
    Box(Modifier.fillMaxSize()) {
        preview?.let { TrailMap(it, null, Modifier.fillMaxSize(), style = style, stopped = stopped) }
        FilledTonalIconButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp).size(48.dp),
        ) { Icon(EvolveIcons.Back, "Back") }
        Panel(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Started recording late?", style = MaterialTheme.typography.titleMedium)
                Text(
                    "It ended ${formatDistance(late.gapM, s.distanceUnit)} from where the recording began. " +
                        "The missed start is drawn in (dashed) from where it ended, straight to where the recording began.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Missed ${spanLabel(minutes * 60.0)}" + (preview?.firstOrNull()?.let { " · began at ${timeLabel(it.tMs)}" } ?: ""),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Slider(minutes.toFloat(), { minutes = it.roundToInt().coerceIn(1, most) }, valueRange = 1f..most.toFloat())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "The distance and time grow to match. It can be taken off again.",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = {
                        store.act { fillLateStart(w.id, minutes * 60.0) }
                        store.say("Start filled in")
                        onClose()
                    }, enabled = preview != null) { Text("Fill in") }
                }
            }
        }
    }
}

/** Bytes as "820 KB" or "3.4 MB". */
private fun sizeLabel(bytes: Long): String = when {
    bytes < 1_000 -> "$bytes bytes"
    bytes < 1_000_000 -> "${formatNumber(bytes / 1_000.0, 0u)} KB"
    else -> "${formatNumber(bytes / 1_000_000.0, 1u)} MB"
}

/** How closely the thinned track keeps to the way it went, from the slider (0 to 1): none, then 1 m to 1 km. */
private fun toleranceAt(p: Float): Double = if (p <= 0f) 0.0 else Math.pow(1000.0, p.toDouble())

/**
 * A saved track with fewer points, to take less room (on the phone and in
 * exports): the slider sets how closely it must keep to the way it went,
 * and the map shows the result before it's kept. The distance, times and
 * climb stay as they were measured.
 */
@Composable
private fun ThinTrack(store: Store, w: Workout, style: MapStyle, onClose: () -> Unit) {
    val s = store.settings
    var p by rememberSaveable { mutableStateOf(0f) }
    var preview by remember { mutableStateOf<ThinPreview?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val tolerance = toleranceAt(p)
    LaunchedEffect(p) {
        if (preview != null) delay(120)
        preview = store.ask { thinPreview(w.id, tolerance) }
    }
    Box(Modifier.fillMaxSize()) {
        preview?.let { TrailMap(it.points, null, Modifier.fillMaxSize(), style = style) }
        FilledTonalIconButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp).size(48.dp),
        ) { Icon(EvolveIcons.Back, "Back") }
        Panel(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Fewer points", style = MaterialTheme.typography.titleMedium)
                val v = preview
                Text(
                    if (v == null) "…" else "${formatNumber(v.kept.toDouble(), 0u)} of ${formatNumber(v.total.toDouble(), 0u)} points · " +
                        "${sizeLabel(v.bytes.toLong())} of ${sizeLabel(v.totalBytes.toLong())}",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    if (tolerance == 0.0) "Every point, as recorded."
                    else "Kept within ${formatElevation(tolerance, s.distanceUnit)} of the way it went: straight stretches lose their points, bends keep them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Slider(p, { p = it })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "The distance and times stay as recorded.",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { confirm = true }, enabled = v != null && v.kept < v.total) { Text("Keep this") }
                }
            }
        }
    }
    if (confirm) {
        val v = preview
        ConfirmDialog(
            "Keep ${formatNumber((v?.kept ?: 0u).toDouble(), 0u)} points?",
            "The others are gone for good (an export you made keeps them).",
            "Keep",
            onConfirm = {
                confirm = false
                store.act { thinTrack(w.id, tolerance) }
                store.say("Thinned")
                onClose()
            },
            onClose = { confirm = false },
        )
    }
}
