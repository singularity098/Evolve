package io.github.singularity098.evolve.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.singularity098.evolve.Reminders
import io.github.singularity098.evolve.Store
import io.github.singularity098.evolve.core.Reminder
import io.github.singularity098.evolve.core.WorkoutKind
import io.github.singularity098.evolve.core.formatReminderDays
import io.github.singularity098.evolve.core.kindLabel
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/** "7:30 AM" or "07:30", as the phone tells the time. */
@Composable
private fun clock(hour: UInt, minute: UInt): String {
    val h24 = DateFormat.is24HourFormat(LocalContext.current)
    return LocalTime.of(hour.toInt(), minute.toInt()).format(DateTimeFormatter.ofPattern(if (h24) "HH:mm" else "h:mm a"))
}

/** Settings' page of reminders: a notification at set times that starts an activity. */
@Composable
fun RemindersPage(store: Store, onClose: () -> Unit) {
    val library by store.library.collectAsStateWithLifecycle()
    val reminders = library.settings.reminders
    val context = LocalContext.current
    var editing by remember { mutableStateOf<Reminder?>(null) }
    fun newReminder() = Reminder(UUID.randomUUID().toString(), WorkoutKind.WALK, 8u, 0u, emptyList(), "", true)
    fun save(r: Reminder) = store.updateSettings { s ->
        s.copy(reminders = if (s.reminders.any { it.id == r.id }) s.reminders.map { if (it.id == r.id) r else it } else s.reminders + r)
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        BackBar("Reminders", onClose) {
            IconButton(onClick = { editing = newReminder() }) { Icon(EvolveIcons.Plus, "Add a reminder") }
        }
        if (reminders.isEmpty()) {
            EmptyMessage(EvolveIcons.Calendar, "No reminders yet", "A notification at the time you choose, on the days you choose. Tap it to start the activity.")
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
                FilledTonalButton(onClick = { editing = newReminder() }) { Text("Add a reminder") }
            }
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            // Exact timing isn't allowed: they still come, a few minutes late at worst.
            if (reminders.any { it.enabled } && !Reminders.exact(context) && Build.VERSION.SDK_INT >= 31) {
                item {
                    ListItem(
                        modifier = Modifier.clickable {
                            try {
                                context.startActivity(
                                    Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
                                )
                            } catch (_: Exception) {
                                // A phone without that page.
                                store.say("Android's settings could not be opened: look for “Alarms & reminders” there")
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        headlineContent = { Text("Allow reminders on the minute") },
                        supportingContent = { Text("Without it, Android may send them a few minutes late. Tap to allow alarms and reminders.") },
                        trailingContent = { Icon(EvolveIcons.ChevronRight, null) },
                    )
                }
            }
            items(reminders, key = { it.id }) { r ->
                ListItem(
                    modifier = Modifier.clickable { editing = r },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { IconBadge(kindIcon(r.kind), 42.dp) },
                    headlineContent = { Text("${clock(r.hour, r.minute)} · ${kindLabel(r.kind)}") },
                    supportingContent = {
                        Text(formatReminderDays(r.days) + if (r.note.isNotBlank()) " · ${r.note}" else "")
                    },
                    trailingContent = { Switch(r.enabled, { on -> save(r.copy(enabled = on)) }) },
                )
            }
        }
    }

    editing?.let { r ->
        ReminderDialog(
            store, r,
            isNew = reminders.none { it.id == r.id },
            onClose = { editing = null },
            onSave = { save(it); editing = null },
            onDelete = {
                store.updateSettings { s -> s.copy(reminders = s.reminders.filter { it.id != r.id }) }
                editing = null
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ReminderDialog(store: Store, start: Reminder, isNew: Boolean, onClose: () -> Unit, onSave: (Reminder) -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    val s = store.settings
    val kinds = remember(s.activitySort, s.activityOrder) {
        store.engine.homeGroups(s.activitySort, s.activityOrder).flatMap { it.kinds }
    }
    var kind by remember { mutableStateOf(start.kind) }
    var days by remember { mutableStateOf(start.days.map { it.toInt() }.toSet()) }
    var note by remember { mutableStateOf(start.note) }
    var menu by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    val time = rememberTimePickerState(start.hour.toInt(), start.minute.toInt(), DateFormat.is24HourFormat(context))

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (isNew) "New reminder" else "Reminder") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                // The activity.
                Column {
                    Text("Activity", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        Icon(kindIcon(kind), null, Modifier.size(20.dp))
                        Text(kindLabel(kind), Modifier.padding(start = 10.dp).weight(1f))
                        Icon(EvolveIcons.ChevronDown, null, Modifier.size(18.dp))
                    }
                    DropdownMenu(menu, { menu = false }, Modifier.heightIn(max = 360.dp)) {
                        kinds.forEach { k ->
                            DropdownMenuItem(
                                text = { Text(kindLabel(k)) },
                                leadingIcon = { Icon(kindIcon(k), null, Modifier.size(20.dp)) },
                                onClick = { kind = k; menu = false },
                            )
                        }
                    }
                }
                // The time.
                Column {
                    Text("Time", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = { pickTime = true }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        Text(clock(time.hour.toUInt(), time.minute.toUInt()), style = MaterialTheme.typography.titleLarge)
                    }
                }
                // The days (none chosen: every day).
                Column {
                    Text("Days", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // Monday first.
                        listOf(1 to "Mon", 2 to "Tue", 3 to "Wed", 4 to "Thu", 5 to "Fri", 6 to "Sat", 0 to "Sun").forEach { (d, label) ->
                            FilterChip(d in days, { days = if (d in days) days - d else days + d }, { Text(label) })
                        }
                    }
                    Text(
                        formatReminderDays(days.map { it.toUInt() }),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(note, { note = it }, label = { Text("Note (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    start.copy(
                        kind = kind,
                        hour = time.hour.toUInt(),
                        minute = time.minute.toUInt(),
                        days = days.sorted().map { it.toUInt() },
                        note = note.trim(),
                        enabled = if (isNew) true else start.enabled,
                    )
                )
            }) { Text("Save") }
        },
        dismissButton = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!isNew) TextButton(onClick = onDelete) { Text("Delete") }
                TextButton(onClick = onClose) { Text("Cancel") }
            }
        },
    )

    if (pickTime) {
        AlertDialog(
            onDismissRequest = { pickTime = false },
            text = { TimePicker(time) },
            confirmButton = { TextButton(onClick = { pickTime = false }) { Text("OK") } },
        )
    }
}
