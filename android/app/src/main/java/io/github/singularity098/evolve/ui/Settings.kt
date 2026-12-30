package io.github.singularity098.evolve.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.singularity098.evolve.Store
import io.github.singularity098.evolve.core.Contrast
import io.github.singularity098.evolve.core.DistanceUnit
import io.github.singularity098.evolve.core.MapMode
import io.github.singularity098.evolve.core.OtherAudio
import io.github.singularity098.evolve.core.WeightUnit
import io.github.singularity098.evolve.SleepSync
import io.github.singularity098.evolve.wire.WatchState
import io.github.singularity098.evolve.core.formatDuration
import io.github.singularity098.evolve.core.formatHoursMinutes
import io.github.singularity098.evolve.core.formatNumber
import io.github.singularity098.evolve.core.glideCatalogue

/** Settings' own pages, opened from its list. */
private enum class SettingsPage { Main, Exercises, Routines, Programs, BodyWeights, Reminders }

@Composable
fun SettingsScreen(store: Store, host: Host) {
    var page by rememberSaveable { mutableStateOf(SettingsPage.Main) }
    var editRoutine by rememberSaveable { mutableStateOf<String?>(null) }
    var editProgram by rememberSaveable { mutableStateOf<String?>(null) }
    when {
        editRoutine != null -> RoutineEditor(store, editRoutine!!, onClose = { editRoutine = null })
        editProgram != null -> ProgramEditor(store, editProgram!!, onClose = { editProgram = null })
        page == SettingsPage.Exercises -> ExercisesPage(store, onClose = { page = SettingsPage.Main })
        page == SettingsPage.Routines -> RoutinesPage(store, onEdit = { editRoutine = it }, onClose = { page = SettingsPage.Main })
        page == SettingsPage.Programs -> ProgramsPage(store, onEdit = { editProgram = it }, onClose = { page = SettingsPage.Main })
        page == SettingsPage.BodyWeights -> BodyWeightsPage(store, onClose = { page = SettingsPage.Main })
        page == SettingsPage.Reminders -> RemindersPage(store, onClose = { page = SettingsPage.Main })
        else -> MainSettings(store, host) { page = it }
    }
}

private fun watchText(watches: List<String>?, state: WatchState?): String = when {
    watches == null -> "Looking…"
    watches.isEmpty() -> "Not found. It's a small app of its own for a Wear OS watch, which sends your heart rate here during activities"
    state == WatchState.NOT_ALLOWED -> "On ${watches.first()}, but not allowed the heart rate: open it there once"
    state == WatchState.NO_SENSOR -> "On ${watches.first()}, but it found no heart rate sensor there"
    state == WatchState.REFUSED -> "On ${watches.first()}, but the watch wouldn't let it start in the background"
    else -> "On ${watches.first()}: your heart rate comes by itself during activities"
}

@Composable
private fun NavRow(icon: ImageVector, title: String, detail: String, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { PaintedIcon(icon) },
        headlineContent = { Text(title) },
        supportingContent = { Text(detail) },
        trailingContent = { Icon(EvolveIcons.ChevronRight, null) },
    )
}

@Composable
private fun MainSettings(store: Store, host: Host, open: (SettingsPage) -> Unit) {
    val library by store.library.collectAsStateWithLifecycle()
    val s = library.settings
    var importing by remember { mutableStateOf(false) }
    var about by remember { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item { Text("Settings", Modifier.padding(start = 16.dp, top = 16.dp), style = MaterialTheme.typography.headlineMedium) }

        item { SectionTitle("Design your activities") }
        item { NavRow(EvolveIcons.Dumbbell, "Routines", "${counted(library.routines.size, "weight-lifting routine")}: exercises, sets, reps, weights, rest") { open(SettingsPage.Routines) } }
        item { NavRow(EvolveIcons.Timer, "Interval programs", "${counted(library.programs.size, "timer program")} for the stationary bike") { open(SettingsPage.Programs) } }
        item { NavRow(EvolveIcons.Edit, "Exercises", "${library.exercises.size} in the library") { open(SettingsPage.Exercises) } }
        item { NavRow(EvolveIcons.Scale, "Body weight", "Every weigh-in") { open(SettingsPage.BodyWeights) } }
        item {
            val on = s.reminders.count { it.enabled }
            NavRow(
                EvolveIcons.Calendar, "Reminders",
                if (s.reminders.isEmpty()) "A notification at set times; tap it to start the activity"
                else "$on of ${s.reminders.size} on; tap one to start its activity",
            ) { open(SettingsPage.Reminders) }
        }

        item { SectionTitle("During an activity") }
        item {
            SwitchRow("Keep the screen on", "While an activity is under way. Each one can change it with the sun button.", s.keepScreenOn) { on ->
                store.updateSettings { it.copy(keepScreenOn = on) }
            }
        }
        item { SwitchRow("Sounds", "Rest over, each interval, each breathing step, the meditation and breathing bowl.", s.sounds) { on -> store.updateSettings { it.copy(sounds = on) } } }
        if (s.sounds) {
            item {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                    Text("Other apps' sound", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        when (s.otherAudio) {
                            OtherAudio.LEAVE -> "Music and podcasts play on as they are under the sounds"
                            OtherAudio.LOWER -> "Turned down while a sound plays, then back up"
                            OtherAudio.PAUSE -> "Paused while a sound plays, then resumed"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(OtherAudio.LEAVE to "Leave", OtherAudio.LOWER to "Lower", OtherAudio.PAUSE to "Pause").forEach { (m, label) ->
                            FilterChip(s.otherAudio == m, { store.updateSettings { it.copy(otherAudio = m) } }, { Text(label) })
                        }
                    }
                }
            }
        }
        item { SwitchRow("Vibrate", "", s.vibrate) { on -> store.updateSettings { it.copy(vibrate = on) } } }
        item {
            StepRow("Rest between sets", formatDuration(s.defaultRestSecs.toDouble()), "For exercises added to a routine or an activity") { d ->
                store.updateSettings { it.copy(defaultRestSecs = (it.defaultRestSecs.toInt() + d * 15).coerceIn(15, 600).toUInt()) }
            }
        }

        item { SectionTitle("Breath holds") }
        item {
            StepRow("Breaths per round", "${s.breathCount}") { d ->
                store.updateSettings { it.copy(breathCount = (it.breathCount.toInt() + d * 5).coerceIn(5, 100).toUInt()) }
            }
        }
        item {
            StepRow("Recovery hold", "${s.breathRecoverySecs} s", "The breath in after each hold") { d ->
                store.updateSettings { it.copy(breathRecoverySecs = (it.breathRecoverySecs.toInt() + d * 5).coerceIn(5, 60).toUInt()) }
            }
        }
        item {
            StepRow("Pacing guide", if (s.breathPaceSecs <= 0) "Off" else "${formatNumber(s.breathPaceSecs, 2u)} s", "Seconds per breath for the filling vessel") { d ->
                // A tenth of a second a step, so the pace can match your own breathing closely.
                store.updateSettings { it.copy(breathPaceSecs = (Math.round((it.breathPaceSecs + d * 0.1) * 100) / 100.0).coerceIn(0.0, 10.0)) }
            }
        }

        item { SectionTitle("Paced breathing") }
        item {
            StepRow("Equal breathing", "${s.breathEqualSecs} s", "In, then out") { d ->
                store.updateSettings { it.copy(breathEqualSecs = (it.breathEqualSecs.toInt() + d).coerceIn(2, 15).toUInt()) }
            }
        }
        item {
            StepRow("Equal breathing cycles", "${s.breathEqualCycles}") { d ->
                store.updateSettings { it.copy(breathEqualCycles = (it.breathEqualCycles.toInt() + d).coerceIn(1, 60).toUInt()) }
            }
        }
        item {
            StepRow("Box breathing", "${s.breathBoxSecs} s", "In, hold, out, hold") { d ->
                store.updateSettings { it.copy(breathBoxSecs = (it.breathBoxSecs.toInt() + d).coerceIn(2, 15).toUInt()) }
            }
        }
        item {
            StepRow("Box breathing cycles", "${s.breathBoxCycles}") { d ->
                store.updateSettings { it.copy(breathBoxCycles = (it.breathBoxCycles.toInt() + d).coerceIn(1, 60).toUInt()) }
            }
        }
        item {
            StepRow("4-7-8 breathing cycles", "${s.breathFourSevenEightCycles}", "In 4 s, hold 7 s, out 8 s") { d ->
                store.updateSettings { it.copy(breathFourSevenEightCycles = (it.breathFourSevenEightCycles.toInt() + d).coerceIn(1, 60).toUInt()) }
            }
        }

        item { SectionTitle("Nerve gliding") }
        item {
            StepRow("Sets", "${s.glideSets} a side", "Of each glide") { d ->
                store.updateSettings { it.copy(glideSets = (it.glideSets.toInt() + d).coerceIn(1, 5).toUInt()) }
            }
        }
        item {
            StepRow("Reps", "${s.glideReps} a set", "Slowly: about two seconds each way") { d ->
                store.updateSettings { it.copy(glideReps = (it.glideReps.toInt() + d).coerceIn(3, 20).toUInt()) }
            }
        }
        items(glideCatalogue()) { g ->
            SwitchRow(g.name, g.area, g.id in s.glides) { on ->
                store.updateSettings { st ->
                    val ids = glideCatalogue().map { it.id }.filter { if (it == g.id) on else it in st.glides }
                    // At least one glide stays on.
                    st.copy(glides = ids.ifEmpty { st.glides })
                }
            }
        }

        item { SectionTitle("Sleep and heart rate") }
        item {
            val status by store.sleep.status.collectAsStateWithLifecycle()
            NavRow(EvolveIcons.Moon, "Health Connect", sleepStatusText(status)) {
                when (status) {
                    SleepSync.Status.CONNECTED -> host.openHealthConnect()
                    SleepSync.Status.UNAVAILABLE -> {}
                    else -> host.connectSleep()
                }
            }
        }
        item {
            // Looked for each time this is shown, and again when it's tapped.
            var looked by remember { mutableIntStateOf(0) }
            var watches by remember { mutableStateOf<List<String>?>(null) }
            val state by store.watch.state.collectAsStateWithLifecycle()
            LaunchedEffect(looked) { watches = store.watch.watches().map { it.second } }
            NavRow(EvolveIcons.Heart, "Evolve on your watch", watchText(watches, state)) { looked++ }
        }
        item {
            StepRow("Sleep goal", formatHoursMinutes(s.sleepGoalMin.toDouble() * 60), "What the sleep score takes as a full night") { d ->
                store.updateSettings { it.copy(sleepGoalMin = (it.sleepGoalMin.toInt() + d * 15).coerceIn(240, 720).toUInt()) }
            }
        }

        item {
            val max = s.maxHeartRate.toInt()
            StepRow("Highest heart rate", if (max == 0) "Not set" else "$max bpm", "For the heart rate zones. A rough guess is 220 less your age") { d ->
                store.updateSettings {
                    val now = it.maxHeartRate.toInt()
                    // Below the lowest it's not set again.
                    val next = if (now == 0) (if (d > 0) 185 else 0) else (now + d).coerceAtMost(230)
                    it.copy(maxHeartRate = if (next < 120) 0u else next.toUInt())
                }
            }
        }

        item { SectionTitle("Units") }
        item {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(s.weightUnit == WeightUnit.LB, { store.updateSettings { it.copy(weightUnit = WeightUnit.LB) } }, { Text("Pounds") })
                FilterChip(s.weightUnit == WeightUnit.KG, { store.updateSettings { it.copy(weightUnit = WeightUnit.KG) } }, { Text("Kilograms") })
            }
        }
        item {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(s.distanceUnit == DistanceUnit.MI, { store.updateSettings { it.copy(distanceUnit = DistanceUnit.MI) } }, { Text("Miles") })
                FilterChip(s.distanceUnit == DistanceUnit.KM, { store.updateSettings { it.copy(distanceUnit = DistanceUnit.KM) } }, { Text("Kilometres") })
            }
        }

        item { SectionTitle("Maps") }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text("Light or dark", style = MaterialTheme.typography.bodyLarge)
                Text(
                    when (s.mapMode) {
                        MapMode.AUTO -> "By the light sensor: dark indoors and at night, light outside in daylight"
                        MapMode.LIGHT -> "Always the light map"
                        MapMode.DARK -> "Always the dark map"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(MapMode.AUTO to "Automatic", MapMode.LIGHT to "Light", MapMode.DARK to "Dark").forEach { (m, label) ->
                        FilterChip(s.mapMode == m, { store.updateSettings { it.copy(mapMode = m) } }, { Text(label) })
                    }
                }
            }
        }
        item { Hint("The sun and moon button on a map switches it for that activity.") }
        item {
            StepRow("Offline map radius", "${formatNumber(s.mapCacheMiles, 0u)} mi", "Kept around GPS activities, for when the signal goes") { d ->
                store.updateSettings { it.copy(mapCacheMiles = (it.mapCacheMiles + d * 5).coerceIn(5.0, 50.0)) }
            }
        }
        item { Hint("Maps: OpenFreeMap, © OpenMapTiles, data © OpenStreetMap contributors. Place names: Nominatim.") }

        item { SectionTitle("Your data") }
        item {
            ListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                headlineContent = { Text("Export folder") },
                supportingContent = {
                    Text(
                        if (s.exportUri.isEmpty()) "None chosen"
                        else Uri.decode(s.exportUri.substringAfterLast("/tree/")).replace("primary:", "Internal storage/")
                    )
                },
            )
        }
        item {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = host::pickExportFolder) { Text("Choose…") }
                OutlinedButton(onClick = { store.exportNow() }, enabled = s.exportUri.isNotEmpty()) {
                    Icon(EvolveIcons.Export, null)
                    Text("Export now", Modifier.padding(start = 6.dp))
                }
            }
        }
        item {
            SwitchRow("Export after every activity", "Everything is saved to the export folder as soon as an activity is.", s.autoExport) { on ->
                if (on && s.exportUri.isEmpty()) host.pickExportFolder()
                store.updateSettings { it.copy(autoExport = on) }
            }
        }
        item {
            StepRow("Automatic exports kept", "${s.autoExportKeep}", "Older ones are deleted. Exports are gzipped JSON (.json.gz).") { d ->
                store.updateSettings { it.copy(autoExportKeep = (it.autoExportKeep.toInt() + d).coerceIn(1, 100).toUInt()) }
            }
        }
        item {
            ListItem(
                modifier = Modifier.clickable { importing = true },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                leadingContent = { PaintedIcon(EvolveIcons.Import) },
                headlineContent = { Text("Import…") },
                supportingContent = { Text("From an Evolve export (.json.gz, or an older .json)") },
            )
        }

        item { SectionTitle("Look") }
        item { ThemePicker(s.theme) { name -> store.updateSettings { it.copy(theme = name) } } }
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Contrast", style = MaterialTheme.typography.bodyLarge)
                Text(
                    when (s.contrast) {
                        Contrast.STANDARD -> "As the theme is drawn"
                        Contrast.HIGH -> "Brighter text, plainer edges"
                        Contrast.MAXIMUM -> "White text on black"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ContrastNames.forEach { (c, label) ->
                        FilterChip(s.contrast == c, { store.updateSettings { it.copy(contrast = c) } }, { Text(label) })
                    }
                }
            }
        }

        item { SectionTitle("Updates") }
        item { UpdateSettings() }

        item { TextButton(onClick = { about = true }, Modifier.padding(horizontal = 4.dp, vertical = 12.dp)) { Text("About Evolve") } }
    }

    if (about) AboutDialog(onDismiss = { about = false })
    if (importing) {
        AlertDialog(
            onDismissRequest = { importing = false },
            icon = { PaintedIcon(EvolveIcons.Import) },
            title = { Text("Import") },
            text = {
                Text(
                    "Merge adds what isn't here yet and keeps everything you have. " +
                        "Replace makes this phone a copy of the export: what's here now is deleted."
                )
            },
            confirmButton = {
                TextButton(onClick = { importing = false; host.pickImport(false) }) { Text("Merge") }
            },
            dismissButton = {
                TextButton(onClick = { importing = false; host.pickImport(true) }) {
                    Text("Replace", color = MaterialTheme.colorScheme.error)
                }
            },
        )
    }
}

@Composable
fun BackBar(title: String, onClose: () -> Unit, actions: @Composable () -> Unit = {}) {
    BackHandler(onBack = onClose)
    Row(Modifier.padding(4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        androidx.compose.material3.IconButton(onClick = onClose) { Icon(EvolveIcons.Back, "Back") }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        actions()
    }
}
