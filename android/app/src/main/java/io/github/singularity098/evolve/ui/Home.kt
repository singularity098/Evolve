package io.github.singularity098.evolve.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import io.github.singularity098.evolve.core.KindGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import io.github.singularity098.evolve.R
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.singularity098.evolve.Store
import io.github.singularity098.evolve.core.ActivitySort
import io.github.singularity098.evolve.core.HistoryFilter
import io.github.singularity098.evolve.core.WorkoutKind
import io.github.singularity098.evolve.core.kindCountsSteps
import io.github.singularity098.evolve.core.kindIsFitness
import io.github.singularity098.evolve.core.kindLabel
import io.github.singularity098.evolve.core.kindUsesGps
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

private fun tileLabel(k: WorkoutKind) = when (k) {
    WorkoutKind.MEDITATION -> "Meditate"
    WorkoutKind.BREATHING -> "Breathe"
    WorkoutKind.NERVE_GLIDE -> "Nerve glides"
    else -> kindLabel(k)
}

private fun tileDetail(k: WorkoutKind) = when (k) {
    WorkoutKind.LIFTING -> "Routines, sets and rest"
    WorkoutKind.WALK, WorkoutKind.RUN, WorkoutKind.HIKE, WorkoutKind.BIKE -> "GPS and map"
    WorkoutKind.STATIONARY_BIKE -> "Timers and intervals"
    WorkoutKind.MEDITATION -> "A quiet timer"
    WorkoutKind.BREATHING -> "Four ways to breathe"
    WorkoutKind.NERVE_GLIDE -> "Gentle nerve flossing"
    WorkoutKind.BOAT, WorkoutKind.DRIVE, WorkoutKind.PLANE -> "A trip, kept out of trends"
}

private val SortChoices = listOf(
    ActivitySort.STANDARD to "Standard order",
    ActivitySort.MOST_USED to "Most used first",
    ActivitySort.RECENT to "Most recent first",
    ActivitySort.ALPHABETICAL to "A to Z",
)

@Composable
fun HomeScreen(store: Store, host: Host, sleepOpen: Boolean, onSleepOpen: (Boolean) -> Unit) {
    val library by store.library.collectAsStateWithLifecycle()
    val session by store.session.collectAsStateWithLifecycle()
    val version by store.historyVersion.collectAsStateWithLifecycle()
    val s = library.settings
    var picking by rememberSaveable { mutableStateOf<WorkoutKind?>(null) }
    var busy by remember { mutableStateOf(false) }
    var weighIn by remember { mutableStateOf(false) }
    var manual by remember { mutableStateOf<WorkoutKind?>(null) }
    var sortMenu by remember { mutableStateOf(false) }
    var arranging by remember { mutableStateOf(false) }
    var pastMenu by remember { mutableStateOf(false) }

    val today = LocalDate.now()
    val everything = remember(version) { store.engine.history(HistoryFilter(emptyList(), "")) }
    // Car, plane and boat rides are trips, not exercise: they don't count towards the week or the streak.
    val history = remember(everything) { everything.filter { kindIsFitness(it.kind) } }
    val groups = remember(version, s.activitySort, s.activityOrder) { store.engine.homeGroups(s.activitySort, s.activityOrder) }
    val drawing by store.drawingRoute.collectAsStateWithLifecycle()
    val openGroups by store.openGroups.collectAsStateWithLifecycle()
    val weights = remember(version) { store.engine.bodyWeights() }
    val weekStart = today.with(TemporalAdjusters.previousOrSame(WeekStart))
    val thisWeek = history.count { !localDate(it.startedAtMs).isBefore(weekStart) }
    val days = history.map { localDate(it.startedAtMs) }.toSet()
    // Days in a row with a workout, ending today (or yesterday, if not yet today).
    var streak = 0
    var d = if (today in days) today else today.minusDays(1)
    while (d in days) {
        streak++
        d = d.minusDays(1)
    }
    val todays = everything.filter { localDate(it.startedAtMs) == today }

    fun pick(k: WorkoutKind) {
        if (session != null) {
            busy = true
            return
        }
        val now = System.currentTimeMillis()
        when {
            kindUsesGps(k) -> host.withLocation(kindCountsSteps(k)) { store.start { startGps(k, now) } }
            k == WorkoutKind.NERVE_GLIDE -> store.start { startNerveGlide(now) }
            k == WorkoutKind.MEDITATION || k == WorkoutKind.BREATHING || k == WorkoutKind.LIFTING || k == WorkoutKind.STATIONARY_BIKE -> picking = k
        }
    }

    // Asked for by a reminder's notification.
    val pendingStart by store.pendingStart.collectAsStateWithLifecycle()
    LaunchedEffect(pendingStart) {
        val k = pendingStart ?: return@LaunchedEffect
        store.pendingStart.value = null
        onSleepOpen(false)
        pick(k)
    }

    if (sleepOpen) {
        SleepScreen(store, host, onClose = { onSleepOpen(false) })
        return
    }

    if (drawing) {
        BackHandler { store.drawingRoute.value = false }
        RoutePlanner(store, onClose = { store.drawingRoute.value = false })
        return
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(2) }) {
            Row(Modifier.padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val hour = LocalTime.now().hour
                    Text(
                        when {
                            hour < 5 -> "Good night"
                            hour < 12 -> "Good morning"
                            hour < 18 -> "Good afternoon"
                            else -> "Good evening"
                        },
                        style = MaterialTheme.typography.headlineLarge,
                    )
                    Text(
                        dateYearLabel(System.currentTimeMillis()),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Image(painterResource(R.drawable.evolve_logo), null, Modifier.size(52.dp))
            }
        }
        item(span = { GridItemSpan(2) }) {
            Panel(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    Stat("$thisWeek", "this week", Modifier.weight(1f))
                    Stat("$streak", if (streak == 1) "day streak" else "days streak", Modifier.weight(1f))
                    Stat(weights.firstOrNull()?.let { weightNumber(it.weightKg, s) } ?: "–", "weight (${unitLabel(s)})", Modifier.weight(1f))
                }
            }
        }
        item(span = { GridItemSpan(2) }) { SleepCard(store, version, s.sleepGoalMin) { onSleepOpen(true) } }
        item(span = { GridItemSpan(2) }) { StepsCard(store, host, version) }
        session?.let { live ->
            item(span = { GridItemSpan(2) }) {
                Panel(Modifier.fillMaxWidth(), onClick = { store.say("Swipe or tap In progress below") }) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(kindIcon(live.kind))
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text("Activity in progress", style = MaterialTheme.typography.titleMedium)
                            Text(kindLabel(live.kind), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        PaintedIcon(EvolveIcons.Pulse, Modifier.size(28.dp))
                    }
                }
            }
        }
        item(span = { GridItemSpan(2) }) {
            Row(verticalAlignment = Alignment.Bottom) {
                SectionTitle(
                    if (todays.isEmpty()) "Choose today's activity" else "Something more today?",
                    Modifier.padding(start = 0.dp).weight(1f),
                )
                Box {
                    IconButton(onClick = { sortMenu = true }) {
                        Icon(EvolveIcons.Sort, "Order of activities", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                        SortChoices.forEach { (sort, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                trailingIcon = { if (s.activitySort == sort) Icon(EvolveIcons.Check, null) },
                                onClick = {
                                    sortMenu = false
                                    store.updateSettings { it.copy(activitySort = sort) }
                                },
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Arrange by hand…") },
                            trailingIcon = { if (s.activitySort == ActivitySort.MANUAL) Icon(EvolveIcons.Check, null) },
                            onClick = { sortMenu = false; arranging = true },
                        )
                    }
                }
            }
        }
        groups.forEach { g ->
            val open = g.group in openGroups
            item(key = "group:${g.group.name}", span = { GridItemSpan(2) }) {
                GroupHeader(g, open) {
                    store.openGroups.value = if (open) openGroups - g.group else openGroups + g.group
                }
            }
            if (open) {
                items(g.kinds, key = { it.name }) { k ->
                    Panel(Modifier.fillMaxWidth().height(118.dp), onClick = { pick(k) }) {
                        Column(Modifier.padding(14.dp)) {
                            IconBadge(kindIcon(k), 42.dp)
                            Spacer(Modifier.weight(1f))
                            Text(tileLabel(k), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            Text(
                                tileDetail(k),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        item(span = { GridItemSpan(2) }) { SectionTitle("Log", Modifier.padding(start = 0.dp)) }
        item {
            Panel(Modifier.fillMaxWidth(), onClick = { weighIn = true }) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    PaintedIcon(EvolveIcons.Scale, Modifier.size(26.dp))
                    Column(Modifier.padding(start = 10.dp)) {
                        Text("Body weight", style = MaterialTheme.typography.titleSmall)
                        Text(
                            weights.firstOrNull()?.let { shortDate(it.atMs) } ?: "Not yet",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        item {
            // By hand or drawn on a map: the tap asks which.
            Box {
                Panel(Modifier.fillMaxWidth(), onClick = { pastMenu = true }) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        PaintedIcon(EvolveIcons.Edit, Modifier.size(26.dp))
                        Column(Modifier.padding(start = 10.dp)) {
                            Text("Past activity", style = MaterialTheme.typography.titleSmall)
                            Text("By hand or on a map", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                DropdownMenu(expanded = pastMenu, onDismissRequest = { pastMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Enter it by hand") },
                        leadingIcon = { Icon(EvolveIcons.Edit, null) },
                        onClick = { pastMenu = false; manual = WorkoutKind.MEDITATION },
                    )
                    DropdownMenuItem(
                        text = { Text("Draw a trip on a map") },
                        leadingIcon = { Icon(EvolveIcons.Route, null) },
                        onClick = { pastMenu = false; store.drawingRoute.value = true },
                    )
                }
            }
        }
        if (todays.isNotEmpty()) {
            item(span = { GridItemSpan(2) }) { SectionTitle("Today", Modifier.padding(start = 0.dp)) }
            items(todays, span = { GridItemSpan(2) }) { w ->
                Panel(Modifier.fillMaxWidth(), onClick = { store.showWorkout.tryEmit(w.id) }) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(kindIcon(w.kind), 38.dp)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(w.name, style = MaterialTheme.typography.titleSmall)
                            Text(w.headline, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        item(span = { GridItemSpan(2) }) { Spacer(Modifier.height(16.dp)) }
    }

    picking?.let { k -> StartSheet(store, k, onManual = { picking = null; manual = k }, onClose = { picking = null }) }
    if (busy) {
        AlertDialog(
            onDismissRequest = { busy = false },
            icon = { PaintedIcon(EvolveIcons.Pulse) },
            title = { Text("An activity is under way") },
            text = { Text("Finish or discard it on the In progress tab before starting another.") },
            confirmButton = { TextButton(onClick = { busy = false }) { Text("OK") } },
        )
    }
    if (arranging) {
        ArrangeActivitiesDialog(groups, onClose = { arranging = false }) { order ->
            arranging = false
            store.updateSettings { it.copy(activitySort = ActivitySort.MANUAL, activityOrder = order) }
        }
    }
    if (weighIn) BodyWeightDialog(store, onClose = { weighIn = false })
    manual?.let { k -> ManualWorkoutDialog(store, k, onClose = { manual = null }) }
}

/**
 * A group's heading on Home: its name, and when folded away its activities'
 * icons; a tap folds it away or opens it.
 */
@Composable
private fun GroupHeader(g: KindGroup, open: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClickLabel = if (open) "Fold away" else "Open", onClick = onToggle)
            .padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            g.label,
            Modifier.weight(1f),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (!open) {
            g.kinds.forEach { k ->
                Icon(kindIcon(k), null, Modifier.padding(end = 8.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(
            if (open) EvolveIcons.ChevronUp else EvolveIcons.ChevronDown,
            null,
            Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * The groups in a list, each moved up or down with its arrows, and within
 * each its activities; Save keeps that order.
 */
@Composable
private fun ArrangeActivitiesDialog(current: List<KindGroup>, onClose: () -> Unit, onSave: (List<WorkoutKind>) -> Unit) {
    val order = remember { mutableStateListOf(*current.map { it.copy() }.toTypedArray()) }
    fun moveKind(gi: Int, i: Int, by: Int) {
        val ks = order[gi].kinds.toMutableList()
        ks.add(i + by, ks.removeAt(i))
        order[gi] = order[gi].copy(kinds = ks)
    }
    AlertDialog(
        onDismissRequest = onClose,
        icon = { PaintedIcon(EvolveIcons.Sort) },
        title = { Text("Arrange activities") },
        text = {
            LazyColumn(Modifier.height(460.dp)) {
                order.forEachIndexed { gi, g ->
                    item(key = "g:${g.group.name}") {
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(g.label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            IconButton(onClick = { order.add(gi - 1, order.removeAt(gi)) }, enabled = gi > 0) {
                                Icon(EvolveIcons.ChevronUp, "Move ${g.label} up")
                            }
                            IconButton(onClick = { order.add(gi + 1, order.removeAt(gi)) }, enabled = gi < order.size - 1) {
                                Icon(EvolveIcons.ChevronDown, "Move ${g.label} down")
                            }
                        }
                    }
                    itemsIndexed(g.kinds, key = { _, k -> k.name }) { i, k ->
                        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(kindIcon(k), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(tileLabel(k), Modifier.padding(start = 12.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = { moveKind(gi, i, -1) }, enabled = i > 0) {
                                Icon(EvolveIcons.ChevronUp, "Move up")
                            }
                            IconButton(onClick = { moveKind(gi, i, 1) }, enabled = i < g.kinds.size - 1) {
                                Icon(EvolveIcons.ChevronDown, "Move down")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(order.flatMap { it.kinds }) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
