package io.github.singularity098.evolve.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.github.singularity098.evolve.core.TrackPoint
import io.github.singularity098.evolve.core.TrackStop
import io.github.singularity098.evolve.core.findStopsSoFar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.singularity098.evolve.Store
import io.github.singularity098.evolve.core.BreathPhase
import io.github.singularity098.evolve.core.BreathSession
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import io.github.singularity098.evolve.core.Contrast
import io.github.singularity098.evolve.core.FlatStep
import io.github.singularity098.evolve.core.Session
import io.github.singularity098.evolve.core.TimerMode
import io.github.singularity098.evolve.core.WorkoutKind
import io.github.singularity098.evolve.core.flattenProgram
import io.github.singularity098.evolve.core.formatDistance
import io.github.singularity098.evolve.core.formatDuration
import io.github.singularity098.evolve.core.formatElevation
import io.github.singularity098.evolve.core.formatPaceNow
import io.github.singularity098.evolve.core.formatSpeedNow
import io.github.singularity098.evolve.core.speedStaleMs
import io.github.singularity098.evolve.core.kindLabel
import io.github.singularity098.evolve.core.kindUsesGps
import io.github.singularity098.evolve.core.kindUsesSpeed
import io.github.singularity098.evolve.core.kindCountsSteps
import io.github.singularity098.evolve.core.formatNumber
import io.github.singularity098.evolve.core.glideCatalogue
import io.github.singularity098.evolve.core.glideCaution
import io.github.singularity098.evolve.core.weightIn

@Composable
fun InProgressScreen(store: Store, session: Session) {
    var finishing by rememberSaveable { mutableStateOf(false) }
    when {
        session.lifting != null -> LiftingScreen(store, session) { finishing = true }
        kindUsesGps(session.kind) -> GpsScreen(store, session) { finishing = true }
        session.timer != null -> TimerScreen(store, session) { finishing = true }
        session.meditation != null -> MeditationScreen(store, session) { finishing = true }
        session.breath != null -> BreathScreen(store, session) { finishing = true }
        session.nerve != null -> NerveScreen(store, session) { finishing = true }
    }
    if (finishing) FinishDialog(store, session, onClose = { finishing = false })
}

fun elapsedMs(s: Session, now: Long): Long =
    (now - s.startedAtMs - s.pausedMs - (s.pausedAtMs?.let { now - it } ?: 0)).coerceAtLeast(0)

/** The title row every workout has: what it is, the time, screen-on, pause, finish. */
@Composable
private fun WorkoutBar(store: Store, session: Session, now: Long, onFinish: () -> Unit, canPause: Boolean = true, modifier: Modifier = Modifier) {
    val paused = session.pausedAtMs != null
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBadge(kindIcon(session.kind), 40.dp)
        Column(Modifier.padding(start = 12.dp).weight(1f)) {
            Text(kindLabel(session.kind), style = MaterialTheme.typography.titleMedium)
            Text(
                (if (paused) "Paused · " else "") + stopwatch(elapsedMs(session, now)),
                style = MaterialTheme.typography.bodyMedium,
                color = if (paused) LocalLook.current.accent else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconToggleButton(
            checked = session.keepScreenOn,
            onCheckedChange = { on ->
                store.live { setSessionScreenOn(on) }
                store.say(if (on) "The screen stays on" else "The screen may turn off")
            },
        ) {
            if (session.keepScreenOn) PaintedIcon(EvolveIcons.Sun, Modifier.size(24.dp), "Keep the screen on")
            else Icon(EvolveIcons.Sun, "Keep the screen on", Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
        }
        if (canPause) {
            IconButton(onClick = {
                val t = System.currentTimeMillis()
                store.live { if (paused) resume(t) else pause(t) }
            }) {
                Icon(if (paused) EvolveIcons.Play else EvolveIcons.Pause, if (paused) "Resume" else "Pause")
            }
        }
        FilledTonalButton(onClick = onFinish, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Finish") }
    }
}

// ----------------------------------------------------------------- weights

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun LiftingScreen(store: Store, session: Session, onFinish: () -> Unit) {
    val now by rememberNow(200)
    val l = session.lifting ?: return
    val s = store.settings
    val look = LocalLook.current
    var editSet by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var editWeight by remember { mutableStateOf<Int?>(null) }
    var adding by remember { mutableStateOf(false) }
    // The list stays where it is when an exercise is finished: no scrolling to the next.
    val list = rememberLazyListState()
    var weighIn by remember { mutableStateOf(false) }
    val version by store.historyVersion.collectAsStateWithLifecycle()
    val lastWeight = remember(version) { store.engine.bodyWeights().firstOrNull() }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        WorkoutBar(store, session, now, onFinish, canPause = false)
        val done = l.exercises.sumOf { e -> e.sets.count { it.done } }
        val all = l.exercises.sumOf { it.sets.size }
        LinearProgressIndicator(
            progress = { if (all == 0) 0f else done.toFloat() / all },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(4.dp).clip(CircleShape),
        )
        Box(Modifier.weight(1f)) {
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            // Room at the end for the rest panel, always, so nothing moves when it comes and goes.
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = REST_ROOM),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // A reminder to weigh in, until it's done today.
            item {
                val today = lastWeight?.takeIf { localDate(it.atMs) == java.time.LocalDate.now() }
                WeighInRow(today?.let { weight(it.weightKg, s) }, onClick = { weighIn = true })
            }
            if (l.exercises.isEmpty()) {
                item { EmptyMessage(EvolveIcons.Dumbbell, "No exercises yet", "Add the first one below.") }
            }
            itemsIndexed(l.exercises) { ei, e ->
                val current = ei == l.current.toInt()
                // Every set done: the exercise is marked off, its card darker and everything on it
                // faded out like a disabled control, until a set is added (or one undone).
                val finished = e.sets.isNotEmpty() && e.sets.all { it.done }
                // A finished exercise folds down to a thin row; a tap opens it again (to undo a set).
                var opened by remember { mutableStateOf(false) }
                LaunchedEffect(finished) { if (!finished) opened = false }
                val folded = finished && !opened
                val shape = RoundedCornerShape(if (folded) 14.dp else 20.dp)
                var menu by remember { mutableStateOf(false) }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .animateContentSize()
                        .clip(shape)
                        .background(if (finished) MaterialTheme.colorScheme.surfaceContainerLowest else MaterialTheme.colorScheme.surfaceContainer)
                        .border(if (current && !finished) 2.dp else 1.dp, if (current && !finished) look.paint() else Brush.linearGradient(listOf(MaterialTheme.colorScheme.outlineVariant, MaterialTheme.colorScheme.outlineVariant)), shape)
                        .clickable { if (finished) opened = !opened else store.live { selectExercise(ei.toUInt()) } },
                ) {
                    if (folded) {
                        Row(
                            Modifier.alpha(0.38f).padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PaintedIcon(EvolveIcons.Check, Modifier.padding(end = 10.dp).size(20.dp), "Done")
                            Text(e.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${e.sets.size} sets",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(EvolveIcons.More, "More") }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text("Add a set") }, onClick = { menu = false; store.live { addSet(ei.toUInt()) } })
                                    DropdownMenuItem(text = { Text("Remove exercise") }, onClick = { menu = false; store.live { removeSessionExercise(ei.toUInt()) } })
                                }
                            }
                        }
                    } else Column(Modifier.alpha(if (finished) 0.38f else 1f).padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (finished) PaintedIcon(EvolveIcons.Check, Modifier.padding(end = 10.dp).size(26.dp), "Done")
                            Column(Modifier.weight(1f)) {
                                Text(
                                    e.name,
                                    style = MaterialTheme.typography.titleLarge,
                                )
                                val doneSets = e.sets.count { it.done }
                                Text(
                                    if (finished) "Done · ${e.sets.size} sets"
                                    else "${e.equipment.name.lowercase().replaceFirstChar { it.uppercase() }} · $doneSets of ${e.sets.size} sets · rest ${formatDuration(e.restSecs.toDouble())}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Box {
                                IconButton(onClick = { menu = true }) { Icon(EvolveIcons.More, "More") }
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    DropdownMenuItem(text = { Text("Add a set") }, onClick = { menu = false; store.live { addSet(ei.toUInt()) } })
                                    DropdownMenuItem(text = { Text("Remove exercise") }, onClick = { menu = false; store.live { removeSessionExercise(ei.toUInt()) } })
                                }
                            }
                        }
                        // The weight for the sets still to do.
                        val pending = e.sets.firstOrNull { !it.done }
                        if (pending != null) {
                            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                FilledTonalIconButton(onClick = {
                                    val v = (weightIn(pending.weightKg, s.weightUnit) - weightStep(s)).coerceAtLeast(0.0)
                                    store.live { setWeight(ei.toUInt(), null, io.github.singularity098.evolve.core.weightToKg(v, s.weightUnit)) }
                                }) { Text("−", style = MaterialTheme.typography.titleLarge) }
                                Text(
                                    weight(pending.weightKg, s),
                                    Modifier
                                        .weight(1f)
                                        .clickable { editWeight = ei },
                                    style = MaterialTheme.typography.headlineMedium,
                                    textAlign = TextAlign.Center,
                                )
                                FilledTonalIconButton(onClick = {
                                    val v = weightIn(pending.weightKg, s.weightUnit) + weightStep(s)
                                    store.live { setWeight(ei.toUInt(), null, io.github.singularity098.evolve.core.weightToKg(v, s.weightUnit)) }
                                }) { Text("+", style = MaterialTheme.typography.titleLarge) }
                            }
                        }
                        // A button per set: its reps. A tap marks it done; hold to change it
                        // (the set's weight shows there). Sized so six fit on a row.
                        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = if (finished) 12.dp else 0.dp)) {
                            val gap = 8.dp
                            val circle = ((maxWidth - gap * 5) / 6).coerceAtMost(52.dp)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                                e.sets.forEachIndexed { si, set ->
                                    val next = !set.done && e.sets.take(si).all { it.done }
                                    val greys = setGreys(next)
                                    Box(
                                        Modifier
                                            .size(circle)
                                            .clip(CircleShape)
                                            .drawBehind { setRing(set.done, next, look, greys) }
                                            .combinedClickable(
                                                onClick = {
                                                    val t = System.currentTimeMillis()
                                                    store.live {
                                                        if (set.done) undoSet(ei.toUInt(), si.toUInt())
                                                        else completeSet(ei.toUInt(), si.toUInt(), set.targetReps, t)
                                                    }
                                                },
                                                onLongClick = { editSet = ei to si },
                                            ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            "${if (set.done) set.reps else set.targetReps}",
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Normal,
                                            textAlign = TextAlign.Center,
                                            color = if (set.done) EvolveBackground else greys.number,
                                        )
                                    }
                                }
                                Box(
                                    Modifier
                                        .size(circle)
                                        .clip(CircleShape)
                                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                                        .clickable { store.live { addSet(ei.toUInt()) } },
                                    contentAlignment = Alignment.Center,
                                ) { Icon(EvolveIcons.Plus, "Add a set", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                        }
                    }
                }
            }
            item {
                OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(EvolveIcons.Plus, null, Modifier.size(18.dp))
                    Text("Add exercise", Modifier.padding(start = 8.dp))
                }
            }
            if (l.exercises.isNotEmpty()) {
                item {
                    Text(
                        "Tap a set when it's done; hold it to change its reps or weight.",
                        Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        // The rest between sets, floating over the bottom of the list. Once it's over it stays,
        // counting up how far past the rest you've gone, until the next set or Done.
        val until = l.restUntilMs
        if (until != null) {
            RestPanel(store, until - now, l.restTotalSecs.toLong() * 1000, Modifier.align(Alignment.BottomCenter))
        }
        }
    }

    editSet?.let { (ei, si) ->
        val set = l.exercises.getOrNull(ei)?.sets?.getOrNull(si) ?: run { editSet = null; return }
        SetDialog(store, ei, si, set.done, set.targetReps.toInt(), set.reps.toInt(), set.weightKg, onClose = { editSet = null })
    }
    editWeight?.let { ei ->
        val pending = l.exercises.getOrNull(ei)?.sets?.firstOrNull { !it.done } ?: l.exercises.getOrNull(ei)?.sets?.lastOrNull()
        var text by remember { mutableStateOf(pending?.let { weightNumber(it.weightKg, s) } ?: "") }
        AlertDialog(
            onDismissRequest = { editWeight = null },
            title = { Text("Weight") },
            text = { NumberField(text, { text = it }, "Weight (${unitLabel(s)}) for the sets to do") },
            confirmButton = {
                TextButton(onClick = {
                    parseWeight(text, store)?.let { kg -> store.live { setWeight(ei.toUInt(), null, kg) } }
                    editWeight = null
                }) { Text("Set") }
            },
            dismissButton = { TextButton(onClick = { editWeight = null }) { Text("Cancel") } },
        )
    }
    if (weighIn) BodyWeightDialog(store, onClose = { weighIn = false })
    if (adding) {
        ExercisePicker(store, onPick = { id -> store.live { addSessionExercise(id) } }, onClose = { adding = false })
    }
}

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
 * A set's button: a thin, light grey ring while it's to do (the next set's a little
 * brighter, with a soft wash inside), and a disc filled with the theme's paint once it's
 * done. Sizes are in dp on a 48 dp button, scaled with it.
 */
private fun DrawScope.setRing(done: Boolean, next: Boolean, look: Look, greys: SetGreys) {
    val r = size.minDimension / 2
    val u = r / 24f
    if (done) {
        drawCircle(look.paint(), radius = r)
    } else {
        if (next) drawCircle(greys.wash, radius = r)
        val w = (if (next) 1.2f else 1f) * u
        drawCircle(greys.ring, radius = r - w / 2, style = Stroke(w))
    }
}

/**
 * Body weight, at the top of a lifting workout: a reminder until today's is logged, then marked off
 * like a finished exercise (the same darker card, check on the left, faded contents).
 */
@Composable
private fun WeighInRow(todays: String?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val box = Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(if (todays == null) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerLowest)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
        .clickable(onClick = onClick)
    if (todays == null) {
        Row(box.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            PaintedIcon(EvolveIcons.Scale, Modifier.size(24.dp))
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text("Weigh in", style = MaterialTheme.typography.titleSmall)
                Text("Not logged today", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FilledTonalButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Log") }
        }
    } else Box(box) {
        // The same height and insets as a folded exercise (its row holds a 48 dp menu button).
        Row(
            Modifier.alpha(0.38f).heightIn(min = 52.dp).padding(start = 14.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PaintedIcon(EvolveIcons.Check, Modifier.padding(end = 10.dp).size(20.dp), "Done")
            Text("Weigh in", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(todays, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** What the lifting list keeps free at its end for the rest panel. */
private val REST_ROOM = 190.dp

@Composable
private fun RestPanel(store: Store, leftMs: Long, totalMs: Long, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val over = leftMs <= 0
    // A soft amber rather than the error red: running over rest is a nudge, not a fault.
    val tint = if (over) Color(0xFFF2B35E) else look.accent
    Panel(modifier.fillMaxWidth().padding(12.dp)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(if (over) "OVER" else "REST", style = MaterialTheme.typography.labelLarge, letterSpacing = 2.sp, color = tint)
                Text(
                    if (over) "+" + stopwatch(-leftMs) else countdown(leftMs),
                    Modifier.padding(start = 12.dp).weight(1f),
                    style = MaterialTheme.typography.headlineLarge,
                    color = if (over) tint else Color.Unspecified,
                )
                Button(onClick = { store.live { adjustRest(0, System.currentTimeMillis()) } }) { Text(if (over) "Done" else "Skip") }
            }
            LinearProgressIndicator(
                progress = { if (over) 1f else (leftMs.toFloat() / totalMs.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(6.dp).clip(CircleShape),
                color = if (over) tint else ProgressIndicatorDefaults.linearColor,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!over) {
                    OutlinedButton(onClick = { store.live { adjustRest(-15, System.currentTimeMillis()) } }, Modifier.weight(1f)) { Text("−15 s") }
                }
                OutlinedButton(onClick = { store.live { adjustRest(30, System.currentTimeMillis()) } }, Modifier.weight(1f)) { Text("+30 s") }
            }
        }
    }
}

/** One set: the reps done (or to do) and its weight. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SetDialog(store: Store, ei: Int, si: Int, done: Boolean, target: Int, reps: Int, weightKg: Double, onClose: () -> Unit) {
    val s = store.settings
    var r by remember { mutableIntStateOf(if (done) reps else target) }
    var w by remember { mutableStateOf(weightNumber(weightKg, s)) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Set ${si + 1}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(if (done) "Reps done" else "Reps", style = MaterialTheme.typography.labelLarge)
                Stepper("$r", { d -> r = (r + d).coerceIn(0, 100) }, "Reps")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (maxOf(0, target - 4)..target + 2).forEach { n ->
                        OutlinedButton(onClick = { r = n }, contentPadding = PaddingValues(horizontal = 10.dp)) { Text("$n") }
                    }
                }
                NumberField(w, { w = it }, "Weight (${unitLabel(s)})")
                TextButton(onClick = {
                    store.live { removeSet(ei.toUInt(), si.toUInt()) }
                    onClose()
                }) { Text("Remove this set", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val t = System.currentTimeMillis()
                parseWeight(w, store)?.let { kg -> store.live { setWeight(ei.toUInt(), si.toUInt(), kg) } }
                store.live {
                    if (done) completeSet(ei.toUInt(), si.toUInt(), r.toUInt(), t) else setTargetReps(ei.toUInt(), si.toUInt(), r.toUInt())
                }
                onClose()
            }) { Text("OK") }
        },
        dismissButton = {
            if (!done) {
                TextButton(onClick = {
                    val t = System.currentTimeMillis()
                    parseWeight(w, store)?.let { kg -> store.live { setWeight(ei.toUInt(), si.toUInt(), kg) } }
                    store.live { completeSet(ei.toUInt(), si.toUInt(), r.toUInt(), t) }
                    onClose()
                }) { Text("Done with $r") }
            } else {
                TextButton(onClick = onClose) { Text("Cancel") }
            }
        },
    )
}

@Composable
fun ExercisePicker(store: Store, onPick: (String) -> Unit, onClose: () -> Unit) {
    val lib = store.library.value
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Add exercise") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (lib.exercises.isEmpty()) Text("The library is empty: add exercises in Settings → Exercises.")
                lib.exercises.forEach { e ->
                    ListItem(
                        modifier = Modifier.clickable {
                            onPick(e.id)
                            onClose()
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        headlineContent = { Text(e.name) },
                        supportingContent = { Text(e.equipment.name.lowercase().replaceFirstChar { it.uppercase() }) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

// --------------------------------------------------------------------- GPS

@Composable
private fun GpsScreen(store: Store, session: Session, onFinish: () -> Unit) {
    val now by rememberNow(500)
    val gps by store.gps.collectAsStateWithLifecycle()
    val trail by store.trail.collectAsStateWithLifecycle()
    val here by store.location.collectAsStateWithLifecycle()
    val s = store.settings
    var follow by rememberSaveable { mutableStateOf(true) }
    var recenter by remember { mutableIntStateOf(0) }
    // Light or dark as Settings say (by the light sensor, at first), unless
    // the sun/moon button pins one for this workout.
    var pinned by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val mapStyle = rememberMapStyle(s, pinned)
    val g = gps ?: session.gps
    val paused = session.pausedAtMs != null
    // Where it has stood still for 10 minutes or more, a stop still going on
    // included. Standing still adds no fixes to the trail, so where it is now
    // goes on the end; found again every half minute (a stop takes ten minutes to count,
    // and going over a long trail with every fix kept the phone busy).
    var stopped by remember { mutableStateOf(emptyList<TrackStop>()) }
    val tick = now / 30_000
    val trailNow by rememberUpdatedState(trail)
    LaunchedEffect(tick, trail.isEmpty()) {
        val pts = trailNow
        val h = here
        val upToNow = if (h != null && pts.isNotEmpty()) {
            pts + TrackPoint(h.latitude, h.longitude, null, maxOf(System.currentTimeMillis(), pts.last().tMs), h.accuracy.toDouble(), pts.last().seg)
        } else pts
        stopped = if (upToNow.size > 2) withContext(Dispatchers.Default) { findStopsSoFar(upToNow) } else emptyList()
    }

    Box(Modifier.fillMaxSize()) {
        TrailMap(
            trail = trail,
            here = here,
            modifier = Modifier.fillMaxSize(),
            follow = follow,
            recenter = recenter,
            onUserMoved = { follow = false },
            style = mapStyle,
            stopped = stopped,
            marker = Marker.of(session.kind),
            moving = !paused && g?.speedAtMs?.let { now - it <= 10_000 } == true && (g.speedMps) >= 0.5,
        )
        Column(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(12.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f)),
        ) {
            WorkoutBar(store, session, now, onFinish)
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                val d = g?.distanceM ?: 0.0
                // The speed (or pace) now, not the average: unknown while paused or
                // when the GPS has given nothing for a while.
                val at = g?.speedAtMs
                val v = if (!paused && at != null && now - at <= speedStaleMs()) g.speedMps else 0.0
                Stat(formatDistance(d, s.distanceUnit), "distance", Modifier.weight(1f))
                if (kindUsesSpeed(session.kind)) Stat(formatSpeedNow(v, s.distanceUnit), "speed", Modifier.weight(1f))
                else Stat(formatPaceNow(v, s.distanceUnit), "pace", Modifier.weight(1f))
                // A plane's height above sea level, as the GPS has it last (it works in flight mode).
                if (session.kind == WorkoutKind.PLANE) {
                    val alt = here?.takeIf { it.hasAltitude() }?.altitude ?: trail.lastOrNull { it.alt != null }?.alt
                    Stat(alt?.let { formatElevation(it, s.distanceUnit) } ?: "–", "altitude", Modifier.weight(1f))
                } else if (session.kind != WorkoutKind.BOAT) {
                    Stat(formatElevation(g?.elevationGainM ?: 0.0, s.distanceUnit), "climb", Modifier.weight(1f))
                }
                // The pedometer's count, on foot (once it has counted something).
                if (kindCountsSteps(session.kind) && (g?.steps ?: 0u) > 0u) {
                    Stat(formatNumber(g!!.steps.toDouble(), 0u), "steps", Modifier.weight(1f))
                }
            }
            val place = g?.placeName.orEmpty()
            val tooFast = paused && session.gps?.autoPaused == true
            val backAtStart = paused && session.gps?.backAtStart == true
            if (here == null || place.isNotEmpty() || tooFast || backAtStart) {
                Text(
                    when {
                        tooFast -> "Paused: moving too fast (a car?). Resume to go on."
                        backAtStart -> "Paused: back where you started. Finish, or resume to go on."
                        here == null -> "Waiting for the GPS…"
                        else -> place
                    },
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (tooFast || backAtStart) LocalLook.current.accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        FilledTonalIconButton(
            onClick = { pinned = !mapStyle.dark },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 16.dp, bottom = 116.dp)
                .size(48.dp),
        ) {
            if (mapStyle.dark) Icon(EvolveIcons.Sun, "Light map")
            else Icon(EvolveIcons.Moon, "Dark map")
        }
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            FilledTonalIconButton(
                onClick = {
                    follow = true
                    recenter++
                },
                modifier = Modifier.size(52.dp),
            ) { Icon(EvolveIcons.Locate, "Back to where you are") }
            PaintedCircle(76.dp, onClick = {
                val t = System.currentTimeMillis()
                store.live { if (paused) resume(t) else pause(t) }
            }, onClickLabel = if (paused) "Resume" else "Pause") {
                Icon(if (paused) EvolveIcons.Play else EvolveIcons.Pause, null, Modifier.size(34.dp), tint = Color.Black)
            }
            FilledTonalIconButton(onClick = onFinish, modifier = Modifier.size(52.dp)) { Icon(EvolveIcons.Stop, "Finish") }
        }
    }
}

// ------------------------------------------------------------------- timer

/** A ring that empties as [progress] goes from 1 to 0, in the theme's paint, easing to each new value. */
@Composable
fun Ring(progress: Float, modifier: Modifier = Modifier, color: Color? = null, content: @Composable () -> Unit) {
    val p by animateFloatAsState(progress.coerceIn(0f, 1f), label = "ring")
    Ring({ p }, modifier, color, content)
}

/**
 * A ring that empties as [progress] goes from 1 to 0. [progress] is read while drawing, so a
 * value that changes every frame (see [rememberFrameNow]) redraws the ring without recomposing.
 */
@Composable
fun Ring(progress: () -> Float, modifier: Modifier = Modifier, color: Color? = null, content: @Composable () -> Unit) {
    val look = LocalLook.current
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 14.dp.toPx()
            val sz = Size(size.minDimension - w, size.minDimension - w)
            val tl = Offset((size.width - sz.width) / 2, (size.height - sz.height) / 2)
            drawArc(track, 0f, 360f, false, tl, sz, style = Stroke(w))
            val brush = color?.let { Brush.linearGradient(listOf(it, it)) } ?: look.paint(Offset.Zero, Offset(size.width, size.height))
            drawArc(brush, -90f, 360f * progress().coerceIn(0f, 1f), false, tl, sz, style = Stroke(w, cap = StrokeCap.Round))
        }
        content()
    }
}

@Composable
private fun TimerScreen(store: Store, session: Session, onFinish: () -> Unit) {
    val now by rememberNow(100)
    val t = session.timer ?: return
    val st = remember(now, session) { store.engine.timerStatus(now) } ?: return
    val steps = remember(t.program) { t.program?.let { flattenProgram(it) } ?: emptyList() }
    // The text above ticks ten times a second; the ring and the timeline move every frame,
    // carried on from the last status by the session's own clock (which knows about pauses).
    val running = session.pausedAtMs == null && !st.finished && t.mode != TimerMode.STOPWATCH
    val frame = rememberFrameNow(running)
    val since = { (elapsedMs(session, frame.value) - st.elapsedMs).coerceAtLeast(0) }

    Column(Modifier.fillMaxSize().statusBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        WorkoutBar(store, session, now, onFinish)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val side = minOf(maxWidth, maxHeight) * 0.85f
            val color = if (t.mode == TimerMode.PROGRAM) intensityColor(st.intensity) else null
            Ring(
                {
                    when {
                        t.mode == TimerMode.STOPWATCH -> 1f
                        st.finished -> 0f
                        else -> (st.stepRemainingMs - since()).toFloat() / st.stepTotalMs.coerceAtLeast(1)
                    }
                },
                Modifier.size(side),
                color,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    when {
                        st.finished -> {
                            Text("Done", style = MaterialTheme.typography.displayMedium)
                            Text("Great work: save it with Finish", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        t.mode == TimerMode.STOPWATCH -> {
                            Text("FREE RIDE", style = MaterialTheme.typography.labelLarge, letterSpacing = 2.sp)
                            Text(stopwatch(st.elapsedMs), style = MaterialTheme.typography.displayLarge)
                        }
                        else -> {
                            Text(
                                st.label.uppercase(),
                                style = MaterialTheme.typography.titleLarge,
                                letterSpacing = 2.sp,
                                color = color ?: LocalLook.current.accent,
                            )
                            Text(countdown(st.stepRemainingMs), style = MaterialTheme.typography.displayLarge, fontSize = 72.sp)
                            if (t.mode == TimerMode.PROGRAM && st.reps > 1u) {
                                Text("Round ${st.rep} of ${st.reps}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
        if (steps.isNotEmpty()) {
            ProgramTimeline(
                steps,
                st.index.toInt(),
                { st.totalMs - st.totalRemainingMs + if (st.finished) 0 else since() },
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            )
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
                Text(
                    if (st.finished) "All ${st.count} intervals done" else "Interval ${st.index + 1u} of ${st.count}",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!st.finished) {
                    Text(
                        "${countdown(st.totalRemainingMs)} left of ${formatDuration(st.totalMs / 1000.0)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (!st.finished) UpNext(steps.drop(st.index.toInt() + 1).take(3))
        } else if (t.mode != TimerMode.STOPWATCH && !st.finished) {
            Text(
                "${countdown(st.totalRemainingMs)} left of ${formatDuration(st.totalMs / 1000.0)}",
                Modifier.padding(8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(12.dp))
    }
}

/**
 * The whole program as one bar, each interval's length to scale in its intensity's colour:
 * the ones done faded, a marker where you are now. [elapsedMs] is read while drawing.
 */
@Composable
private fun ProgramTimeline(steps: List<FlatStep>, index: Int, elapsedMs: () -> Long, modifier: Modifier = Modifier) {
    val marker = MaterialTheme.colorScheme.onSurface
    val totalMs = remember(steps) { steps.sumOf { it.secs.toLong() * 1000 }.coerceAtLeast(1) }
    Canvas(modifier.height(24.dp)) {
        val barH = 10.dp.toPx()
        val top = (size.height - barH) / 2
        // Gaps between intervals, narrowing when there are many so the colour still shows.
        val gap = minOf(3.dp.toPx(), size.width / steps.size * 0.25f)
        val usable = size.width - gap * (steps.size - 1)
        var x = 0f
        steps.forEachIndexed { i, step ->
            val w = usable * (step.secs.toLong() * 1000f / totalMs)
            val alpha = when {
                i < index -> 0.25f
                i == index -> 1f
                else -> 0.6f
            }
            drawRoundRect(
                intensityColor(step.intensity).copy(alpha = alpha),
                Offset(x, top),
                Size(w.coerceAtLeast(1f), barH),
                CornerRadius(barH / 2),
            )
            x += w + gap
        }
        // Where you are: the share of time gone, laid on the bar with its gaps.
        var at = 0L
        var px = size.width
        val now = elapsedMs()
        x = 0f
        for (step in steps) {
            val len = step.secs.toLong() * 1000
            val w = usable * (len.toFloat() / totalMs)
            if (now < at + len) {
                px = x + w * ((now - at).toFloat() / len.coerceAtLeast(1))
                break
            }
            at += len
            x += w + gap
        }
        val mw = 4.dp.toPx()
        drawRoundRect(
            marker,
            Offset((px - mw / 2).coerceIn(0f, size.width - mw), 0f),
            Size(mw, size.height),
            CornerRadius(mw / 2),
        )
    }
}

/** The next few intervals, one to a row: what, how hard, how long. */
@Composable
private fun UpNext(next: List<FlatStep>) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Text(
            if (next.isEmpty()) "LAST INTERVAL" else "UP NEXT",
            Modifier.padding(top = 8.dp, bottom = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            letterSpacing = 2.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        next.forEachIndexed { i, step ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .alpha(if (i == 0) 1f else 0.7f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(width = 4.dp, height = 36.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(intensityColor(step.intensity)),
                )
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(step.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        intensityLabel(step.intensity) + if (step.reps > 1u) " · round ${step.rep} of ${step.reps}" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(countdown(step.secs.toLong() * 1000), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

// -------------------------------------------------------------- meditation

@Composable
private fun MeditationScreen(store: Store, session: Session, onFinish: () -> Unit) {
    val now by rememberNow(200)
    val m = session.meditation ?: return
    val el = elapsedMs(session, now)
    val target = m.targetSecs.toLong() * 1000
    val done = el >= target
    Column(Modifier.fillMaxSize().statusBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        WorkoutBar(store, session, now, onFinish)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val side = minOf(maxWidth, maxHeight) * 0.8f
            Ring(if (done) 1f else (target - el).toFloat() / target.coerceAtLeast(1), Modifier.size(side)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    PaintedIcon(EvolveIcons.Lotus, Modifier.size(48.dp))
                    if (done) {
                        Text("Complete", style = MaterialTheme.typography.displaySmall)
                        Text("+" + stopwatch(el - target), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Text(countdown(target - el), style = MaterialTheme.typography.displayLarge)
                        Text("of ${formatDuration(m.targetSecs.toDouble())}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        Text(
            if (done) "Rest here as long as you like, then Finish." else "Breathe, and let thoughts pass.",
            Modifier.padding(24.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------- breathing

/**
 * A round glass that fills on the in-breath and drains on the out-breath, with a moving
 * surface and a few rising bubbles. It reads the frame clock only while drawing, so it
 * redraws at the screen's own rate without recomposing, and it reuses its paths each frame.
 */
@Composable
private fun BreathVessel(b: BreathSession, look: Look, modifier: Modifier) {
    val frameNow by rememberFrameNow()
    val waves = remember { List(3) { Path() } }
    val glass = remember { Path() }
    val highlight = Color.White.copy(alpha = 0.18f)
    Canvas(modifier) {
        val elMs = (frameNow - b.phaseStartedMs).coerceAtLeast(0L)
        val t = elMs / 1000f
        val paceMs = (b.paceSecs * 1000).toLong()
        val k = if (paceMs > 0) {
            val p = (elMs % paceMs).toFloat() / paceMs
            0.5f - 0.5f * cos(2f * PI.toFloat() * p)
        } else 0.55f
        val w = size.width
        val r = size.minDimension / 2f
        val c = center
        val bottom = c.y + r
        val level = bottom - (0.08f + 0.84f * k) * 2f * r

        glass.reset()
        glass.addOval(androidx.compose.ui.geometry.Rect(c, r))
        drawCircle(Color.White.copy(alpha = 0.03f), r, c)
        clipPath(glass) {
            val step = 6.dp.toPx()
            for (layer in 0 until 3) {
                val amp = size.minDimension * (0.0175f - layer * 0.0035f)
                val phase = t * (0.9f + layer * 0.35f) + layer * 2f
                val freq = 2f * PI.toFloat() * (1.3f + layer * 0.4f) / w
                val y0 = level + layer * size.minDimension * 0.014f
                val path = waves[layer]
                path.reset()
                path.moveTo(0f, size.height)
                var x = 0f
                while (x <= w + step) {
                    path.lineTo(x, y0 + sin(x * freq + phase) * amp)
                    x += step
                }
                path.lineTo(w, size.height)
                path.close()
                drawPath(
                    path,
                    Brush.verticalGradient(
                        0f to (if (layer == 0) look.paintA else look.paintB).copy(alpha = 0.42f - layer * 0.1f),
                        1f to look.paintC.copy(alpha = 0.38f),
                        startY = level - amp,
                        endY = bottom,
                    ),
                )
            }
            for (i in 0 until 10) {
                val f = (t * (0.05f + seeded(i) * 0.06f) + seeded(i + 9)) % 1f
                val y = bottom - f * (bottom - level)
                val x = c.x + (seeded(i + 3) * 2f - 1f) * r * 0.7f + sin(t + i) * r * 0.025f
                drawCircle(look.text.copy(alpha = 0.3f * (1f - f)), size.minDimension * (0.004f + seeded(i + 5) * 0.006f), Offset(x, y))
            }
        }
        drawCircle(look.paintA.copy(alpha = 0.45f), r, c, style = Stroke(1.5.dp.toPx()))
        drawArc(
            highlight, startAngle = 194f, sweepAngle = 47f, useCenter = false,
            topLeft = Offset(c.x - r * 0.9f, c.y - r * 0.9f), size = Size(r * 1.8f, r * 1.8f),
            style = Stroke(size.minDimension * 0.009f, cap = StrokeCap.Round),
        )
    }
}

/** A fixed pseudo-random number in 0..1 for [i], so the bubbles keep their places. */
private fun seeded(i: Int): Float {
    val x = sin(i * 127.1 + 311.7) * 43758.5453
    return (x - floor(x)).toFloat()
}

@Composable
private fun BreathScreen(store: Store, session: Session, onFinish: () -> Unit) {
    val now by rememberNow(50)
    val b = session.breath ?: return
    val st = remember(now, session) { store.engine.breathStatus(now) } ?: return
    val look = LocalLook.current

    Column(Modifier.fillMaxSize().statusBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        WorkoutBar(store, session, now, onFinish, canPause = false)
        Text("ROUND ${st.round}", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge, letterSpacing = 2.sp, color = look.accent)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            val side = minOf(maxWidth, maxHeight) * 0.8f
            when (st.phase) {
                BreathPhase.BREATHING -> {
                    val p = st.breathProgress.toFloat()
                    BreathVessel(b, look, Modifier.size(side))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (b.paceSecs > 0) {
                            Text(if (p < 0.5f) "In" else "Out", style = MaterialTheme.typography.headlineMedium)
                            Text("${minOf(st.breathsGuided + 1u, b.targetBreaths)} / ${b.targetBreaths}", style = MaterialTheme.typography.displayMedium)
                        } else {
                            Text("${b.targetBreaths} deep breaths", style = MaterialTheme.typography.headlineMedium)
                        }
                    }
                }
                BreathPhase.HOLD -> Ring(1f, Modifier.size(side)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("HOLD", style = MaterialTheme.typography.titleLarge, letterSpacing = 3.sp, color = look.accent)
                        Text(stopwatchTenths(st.phaseElapsedMs), style = MaterialTheme.typography.displayLarge)
                        if (st.bestHoldSecs > 0) Text("Best today ${formatDuration(st.bestHoldSecs)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                BreathPhase.RECOVERY -> Ring(st.recoveryRemainingMs.toFloat() / (b.recoverySecs.toFloat() * 1000).coerceAtLeast(1f), Modifier.size(side)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("RECOVERY HOLD", style = MaterialTheme.typography.titleMedium, letterSpacing = 2.sp, color = look.accent)
                        Text(countdown(st.recoveryRemainingMs), style = MaterialTheme.typography.displayLarge)
                        st.lastHoldSecs?.let { Text("You held ${formatDuration(it)}", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        }
        val (label, hint) = when (st.phase) {
            BreathPhase.BREATHING -> "Done: breathe out and hold" to "Breathe deeply ${b.targetBreaths} times, then tap and breathe all the way out."
            BreathPhase.HOLD -> "Breathe in" to "Hold as long as you comfortably can. Tap when you need to breathe."
            BreathPhase.RECOVERY -> "Skip" to "A full breath in, held. The next round starts by itself."
        }
        Text(hint, Modifier.padding(horizontal = 32.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(
            onClick = { store.live { breathAdvance(System.currentTimeMillis()) } },
            modifier = Modifier.fillMaxWidth().padding(24.dp).height(64.dp),
        ) { Text(label, style = MaterialTheme.typography.titleMedium) }
        if (b.rounds.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                b.rounds.takeLast(6).forEachIndexed { i, r ->
                    Stat(formatDuration(r.holdSecs), "round ${b.rounds.size - minOf(6, b.rounds.size) + i + 1}")
                }
            }
        } else {
            Text(
                "Never practise in water, or while driving. Change the counts in Settings.",
                Modifier.padding(start = 32.dp, end = 32.dp, bottom = 16.dp),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ------------------------------------------------------------ nerve gliding

/**
 * Nerve gliding: a card a glide, each with its moving figure, where to start and what to do,
 * and a row of set buttons for each side. A glide with both sides done folds down to a thin
 * row, as a finished exercise does; a tap opens it again.
 */
@Composable
private fun NerveScreen(store: Store, session: Session, onFinish: () -> Unit) {
    val now by rememberNow(500)
    val n = session.nerve ?: return
    val look = LocalLook.current
    val info = remember { glideCatalogue().associateBy { it.id } }
    val caution = remember { glideCaution() }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        WorkoutBar(store, session, now, onFinish, canPause = false)
        val done = n.glides.sumOf { (it.leftSets + it.rightSets).toInt() }
        val all = n.glides.sumOf { it.targetSets.toInt() * 2 }
        LinearProgressIndicator(
            progress = { if (all == 0) 0f else done.toFloat() / all },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(4.dp).clip(CircleShape),
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                val g = n.glides.firstOrNull()
                Text(
                    (if (g != null) "${g.targetSets} ${if (g.targetSets == 1u) "set" else "sets"} of ${g.reps} slow reps on each side. " else "") + caution +
                        " Choose the glides and change the sets and reps in Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            itemsIndexed(n.glides) { gi, g ->
                val about = info[g.glide]
                val finished = g.leftSets >= g.targetSets && g.rightSets >= g.targetSets
                var opened by remember { mutableStateOf(false) }
                LaunchedEffect(finished) { if (!finished) opened = false }
                val folded = finished && !opened
                val shape = RoundedCornerShape(if (folded) 14.dp else 20.dp)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .animateContentSize()
                        .clip(shape)
                        .background(if (finished) MaterialTheme.colorScheme.surfaceContainerLowest else MaterialTheme.colorScheme.surfaceContainer)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                        .clickable(enabled = finished) { opened = !opened },
                ) {
                    if (folded) {
                        Row(
                            Modifier.alpha(0.38f).padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PaintedIcon(EvolveIcons.Check, Modifier.padding(end = 10.dp).size(20.dp), "Done")
                            Text(g.name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${g.targetSets} a side", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else Column(Modifier.alpha(if (finished) 0.38f else 1f).padding(16.dp)) {
                        Text(g.name, style = MaterialTheme.typography.titleLarge)
                        about?.let {
                            Text(it.area, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        GlideFigure(g.glide, look, Modifier.fillMaxWidth().height(190.dp).padding(vertical = 8.dp))
                        about?.let {
                            Text(it.start, style = MaterialTheme.typography.bodyMedium)
                            it.moves.forEachIndexed { i, m ->
                                Row(Modifier.padding(top = 4.dp)) {
                                    Text("${i + 1}", Modifier.width(20.dp), color = look.accent, style = MaterialTheme.typography.bodyMedium)
                                    Text(m, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        listOf(true to g.leftSets, false to g.rightSets).forEach { (left, sets) ->
                            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(if (left) "Left" else "Right", Modifier.width(56.dp), style = MaterialTheme.typography.titleMedium)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (si in 0 until g.targetSets.toInt()) {
                                        val isDone = si < sets.toInt()
                                        val next = si == sets.toInt()
                                        val greys = setGreys(next)
                                        Box(
                                            Modifier
                                                .size(48.dp)
                                                .clip(CircleShape)
                                                .drawBehind { setRing(isDone, next, look, greys) }
                                                // A set done undoes it (and any after it); one to do marks it (and any before it) done.
                                                .clickable { store.live { setGlideSets(gi.toUInt(), left, if (isDone) si.toUInt() else (si + 1).toUInt()) } },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                "${g.reps}",
                                                style = MaterialTheme.typography.titleLarge,
                                                fontWeight = FontWeight.Normal,
                                                color = if (isDone) EvolveBackground else greys.number,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                Text(
                    "Tap a set when it's done, on each side. The number is its reps.",
                    Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
