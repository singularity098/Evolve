package io.github.singularity098.evolve.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.singularity098.evolve.FoundPlace
import io.github.singularity098.evolve.Places
import io.github.singularity098.evolve.Routing
import io.github.singularity098.evolve.Store
import io.github.singularity098.evolve.core.LatLon
import io.github.singularity098.evolve.core.TrackPoint
import io.github.singularity098.evolve.core.WorkoutKind
import io.github.singularity098.evolve.core.formatDistance
import io.github.singularity098.evolve.core.formatDuration
import io.github.singularity098.evolve.core.haversineMeters
import io.github.singularity098.evolve.core.kindLabel
import io.github.singularity098.evolve.core.kindUsesGps
import io.github.singularity098.evolve.core.routeLengthM
import io.github.singularity098.evolve.core.routeWay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToLong

/** A place the trip went through; [byRoad]: the way to it follows roads (or paths). */
private data class Stop(val at: LatLon, val byRoad: Boolean)

/** A rough speed for a leg drawn straight, in m/s, for guessing how long the trip took. */
private fun straightSpeed(k: WorkoutKind): Double = when (k) {
    WorkoutKind.PLANE -> 220.0
    WorkoutKind.DRIVE -> 11.0
    WorkoutKind.BOAT -> 8.0
    WorkoutKind.BIKE -> 5.0
    WorkoutKind.RUN -> 2.8
    WorkoutKind.HIKE -> 1.1
    else -> 1.3
}

/** The way through the stops (along roads where asked), its time, and whether some road leg couldn't be found. */
private data class Way(val points: List<LatLon>, val secs: Double, val roadsFailed: Boolean)

/** Blocking: asks for directions, a request for each run of legs by road. */
private fun findWay(stops: List<Stop>, kind: WorkoutKind): Way {
    if (stops.size < 2) return Way(stops.map { it.at }, 0.0, false)
    val profile = Routing.profile(kind)
    val points = mutableListOf(stops[0].at)
    var secs = 0.0
    var failed = false
    var i = 1
    while (i < stops.size) {
        if (profile != null && stops[i].byRoad) {
            // As many legs by road in a row as there are, in one request.
            var j = i
            while (j + 1 < stops.size && stops[j + 1].byRoad) j++
            val through = stops.subList(i - 1, j + 1).map { it.at }
            val road = Routing.route(profile, through)
            if (road != null && road.points.size >= 2) {
                points += road.points.drop(1)
                // The road starts and ends at the nearest road: join it to the stops themselves.
                if (points.last() != through.last()) points += through.last()
                secs += road.secs
            } else {
                failed = true
                for (p in through.drop(1)) {
                    secs += haversineMeters(points.last().lat, points.last().lon, p.lat, p.lon) / straightSpeed(kind)
                    points += p
                }
            }
            i = j + 1
        } else {
            val a = points.last()
            val b = stops[i].at
            secs += haversineMeters(a.lat, a.lon, b.lat, b.lon) / straightSpeed(kind)
            points += b
            i++
        }
    }
    return Way(points, secs, failed)
}

/** Where the phone last was, if it's known: where the map starts. */
private fun lastKnown(context: Context, store: Store): LatLon? {
    store.location.value?.let { return LatLon(it.latitude, it.longitude) }
    if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
        context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED
    ) return null
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    return try {
        lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }?.let { LatLon(it.latitude, it.longitude) }
    } catch (_: SecurityException) {
        null
    }
}

/**
 * A trip that wasn't recorded, drawn after the fact: tap the map (or find
 * an address) for each place it went through, in order. Legs follow the
 * roads (or paths) when asked, otherwise they're straight (a flight, a
 * boat, a track no map knows); then the date, time and how long it took.
 */
@Composable
fun RoutePlanner(store: Store, onClose: () -> Unit) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val s = store.settings
    var kind by rememberSaveable { mutableStateOf(WorkoutKind.DRIVE) }
    val stops = remember { mutableStateListOf<Stop>() }
    var byRoad by rememberSaveable { mutableStateOf(true) }
    var way by remember { mutableStateOf(Way(emptyList(), 0.0, false)) }
    // What the way was found for: anything else, and it's out of date.
    var wayFor by remember { mutableStateOf<Pair<List<Stop>, WorkoutKind>?>(null) }
    var routing by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var results by remember { mutableStateOf<List<FoundPlace>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var refit by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var pinned by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val mapStyle = rememberMapStyle(s, pinned)
    val center = remember { lastKnown(context, store) }
    val roads = Routing.profile(kind) != null

    // The way, found again whenever a stop or the kind changes (after a moment, for taps in a row).
    val stopsNow = stops.toList()
    LaunchedEffect(stopsNow, kind) {
        if (stopsNow.size < 2 || stopsNow.none { it.byRoad } || !roads) {
            way = findWay(stopsNow, kind)
            wayFor = stopsNow to kind
            routing = false
            return@LaunchedEffect
        }
        routing = true
        delay(400)
        way = withContext(Dispatchers.IO) { findWay(stopsNow, kind) }
        wayFor = stopsNow to kind
        routing = false
    }
    // Long straight legs (a flight's) are drawn as they'll be saved: along great circles.
    val shown = remember(way) {
        (if (way.points.size >= 2) routeWay(way.points) else way.points).map { TrackPoint(it.lat, it.lon, null, 0L, 0.0, 0u) }
    }
    val metres = remember(shown) { routeLengthM(shown.map { LatLon(it.lat, it.lon) }) }

    fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        focus.clearFocus()
        searching = true
        val near = stops.lastOrNull()?.at ?: center
        scope.launch {
            results = withContext(Dispatchers.IO) { Places.search(context, q, near) }
            searching = false
        }
    }

    Box(Modifier.fillMaxSize()) {
        TrailMap(
            shown,
            null,
            Modifier.fillMaxSize(),
            recenter = refit,
            style = mapStyle,
            stops = stops.map { it.at },
            onTap = { at ->
                results = null
                focus.clearFocus()
                stops.add(Stop(at, byRoad && roads))
            },
            center = center,
            autoFit = false,
        )

        // The top: back, and finding a place by its address or name.
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledTonalIconButton(onClick = onClose, modifier = Modifier.size(48.dp)) { Icon(EvolveIcons.Back, "Back") }
                OutlinedTextField(
                    query, { query = it },
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .weight(1f)
                        .clip(RoundedCornerShape(28.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)),
                    placeholder = { Text("Find an address or place") },
                    leadingIcon = { Icon(EvolveIcons.Search, null) },
                    trailingIcon = {
                        when {
                            searching -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            query.isNotEmpty() -> Icon(
                                EvolveIcons.Close, "Clear",
                                Modifier.clickable { query = ""; results = null },
                            )
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(28.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }),
                )
            }
            results?.let { found ->
                Panel(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    if (found.isEmpty()) {
                        Text(
                            "Nothing found (or no connection). Try another spelling, or tap the map.",
                            Modifier.padding(14.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        LazyColumn(Modifier.heightIn(max = 280.dp)) {
                            items(found) { p ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            stops.add(Stop(p.at, byRoad && roads))
                                            results = null
                                            query = ""
                                            refit++
                                        }
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(EvolveIcons.Pin, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(p.name, Modifier.padding(start = 10.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }

        // The bottom: what kind of trip, roads or straight, the numbers, and on to saving it.
        Panel(Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
            Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(WorkoutKind.entries.filter { kindUsesGps(it) }) { k ->
                        FilterChip(
                            selected = kind == k,
                            onClick = {
                                kind = k
                                // Planes and boats don't take roads; the rest do by default.
                                byRoad = Routing.profile(k) != null
                            },
                            label = { Text(kindLabel(k)) },
                            leadingIcon = { Icon(kindIcon(k), null, Modifier.size(18.dp)) },
                        )
                    }
                }
                if (roads) {
                    Row(
                        Modifier.fillMaxWidth().clickable { byRoad = !byRoad }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Follow the roads", style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (byRoad) "To the next place you add" else "Straight to the next place you add (off-road, a game drive's tracks)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(byRoad, { byRoad = it })
                    }
                }
                Text(
                    when {
                        stops.isEmpty() -> "Tap the map, or find an address, for each place you went through, in order."
                        stops.size == 1 -> "Now the next place."
                        else -> buildString {
                            append("${stops.size} places · ${formatDistance(metres, s.distanceUnit)}")
                            if (way.secs > 0) append(" · about ${formatDuration(way.secs)}")
                        }
                    },
                    Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (routing) Text("Finding the roads…", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
                else if (way.roadsFailed) Text(
                    "No road was found for some of it (or there's no connection): drawn straight there.",
                    Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { stops.removeAt(stops.lastIndex) }, enabled = stops.isNotEmpty()) { Text("Undo") }
                    TextButton(onClick = { stops.clear() }, enabled = stops.isNotEmpty()) { Text("Clear") }
                    Box(Modifier.weight(1f))
                    FilledTonalIconButton(onClick = { pinned = !mapStyle.dark }, modifier = Modifier.size(40.dp)) {
                        if (mapStyle.dark) Icon(EvolveIcons.Sun, "Light map") else Icon(EvolveIcons.Moon, "Dark map")
                    }
                    FilledTonalIconButton(onClick = { refit++ }, enabled = stops.isNotEmpty(), modifier = Modifier.size(40.dp)) {
                        Icon(EvolveIcons.Fit, "Show the whole route")
                    }
                    OutlinedButton(onClick = { saving = true }, enabled = stopsNow.size >= 2 && wayFor == stopsNow to kind) { Text("Next") }
                }
            }
        }
    }

    if (saving) {
        SaveRouteDialog(
            store, kind, way.points, way.secs,
            onSaved = { id ->
                saving = false
                onClose()
                store.showWorkout.tryEmit(id)
            },
            onClose = { saving = false },
        )
    }
}

/** When the drawn trip was, how long it took, and what to call it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SaveRouteDialog(
    store: Store,
    kind: WorkoutKind,
    points: List<LatLon>,
    estimateSecs: Double,
    onSaved: (String) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Rounded to five minutes, at least five.
    val estimate = ((estimateSecs / 300.0).roundToLong() * 5).coerceAtLeast(5)
    var hours by remember { mutableStateOf((estimate / 60).toString()) }
    var minutes by remember { mutableStateOf((estimate % 60).toString()) }
    // As if it ended about now, so a long one may have begun the day before.
    val begun = remember { LocalDateTime.now().minusMinutes(estimate).withSecond(0).withNano(0).let { it.withMinute(it.minute / 5 * 5) } }
    var date by remember { mutableStateOf(begun.toLocalDate()) }
    var time by remember { mutableStateOf(begun.toLocalTime()) }
    var name by remember { mutableStateOf("") }
    var named by remember { mutableStateOf(false) }
    var notes by remember { mutableStateOf("") }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    // A name from where it started and ended ("Skukuza to Lower Sabie"), unless one's typed first.
    LaunchedEffect(Unit) {
        val a = points.first()
        val b = points.last()
        val (from, to) = withContext(Dispatchers.IO) {
            val from = Places.nameFor(context, a.lat, a.lon)
            val far = haversineMeters(a.lat, a.lon, b.lat, b.lon) > 500
            from to (if (far) Places.nameFor(context, b.lat, b.lon) else null)
        }
        if (!named && from != null) name = if (to != null && to != from) "$from to $to" else from
    }

    val total = ((hours.toDoubleOrNull() ?: 0.0) * 60 + (minutes.toDoubleOrNull() ?: 0.0)) * 60
    AlertDialog(
        onDismissRequest = onClose,
        icon = { PaintedIcon(kindIcon(kind)) },
        title = { Text("Save the ${kindLabel(kind).lowercase()}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it; named = true }, label = { Text("Name") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickDate = true }, Modifier.weight(1f)) {
                        Text(DateTimeFormatter.ofPattern("EEE, MMM d").format(date), maxLines = 1)
                    }
                    OutlinedButton(onClick = { pickTime = true }, Modifier.weight(1f)) {
                        Text(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(time), maxLines = 1)
                    }
                }
                Text("How long it took", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(hours, { hours = it }, "Hours", Modifier.weight(1f), decimal = false)
                    NumberField(minutes, { minutes = it }, "Minutes", Modifier.weight(1f), decimal = false)
                }
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes (optional)") })
            }
        },
        confirmButton = {
            TextButton(
                enabled = total > 0 && !busy,
                onClick = {
                    busy = true
                    val start = LocalDateTime.of(date, time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    scope.launch {
                        val id = store.ask { logRoute(kind, name.trim(), start, total, points, notes.trim()) }
                        busy = false
                        if (id != null) {
                            store.refresh()
                            store.say("Saved")
                            onSaved(id)
                        }
                    }
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Back") } },
    )

    if (pickDate) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { pickDate = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }
                    pickDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickDate = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
    if (pickTime) {
        val state = rememberTimePickerState(time.hour, time.minute, DateFormat.is24HourFormat(context))
        AlertDialog(
            onDismissRequest = { pickTime = false },
            title = { Text("When it started") },
            text = { TimePicker(state) },
            confirmButton = {
                TextButton(onClick = {
                    time = LocalTime.of(state.hour, state.minute)
                    pickTime = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { pickTime = false }) { Text("Cancel") } },
        )
    }
}
