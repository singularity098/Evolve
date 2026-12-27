package io.github.singularity098.evolve

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import io.github.singularity098.evolve.core.Reminder
import io.github.singularity098.evolve.core.WorkoutKind
import io.github.singularity098.evolve.core.kindLabel
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Reminders: a notification at a set time, on set days, that starts its activity when
 * tapped. Each enabled reminder has one alarm, for its next time; going off, it shows the
 * notification and sets the one after. Alarms don't outlast a restart of the phone (or a
 * change of clock or time zone), so they're all set again then, and whenever the
 * reminders change. One whose time came just before that and hasn't shown (another reminder
 * at the same minute, a dozing phone, one switched off) still goes off, then.
 */
object Reminders {
    const val CHANNEL = "reminders"
    /** On MainActivity's intent: the activity to start ([WorkoutKind]'s name). */
    const val EXTRA_START = "start_kind"
    private const val EXTRA_ID = "reminder_id"
    /** The time the alarm was set for. */
    private const val EXTRA_DUE = "reminder_due"
    internal const val ACTION_FIRE = "io.github.singularity098.evolve.REMINDER"
    private const val PREFS = "reminders"
    private const val KEY_SET = "scheduled"
    /** With a reminder's id: when its alarm is due, and the last one that was shown. */
    private const val KEY_DUE = "due:"
    private const val KEY_SHOWN = "shown:"
    /** How late a reminder is still worth showing. */
    private const val LATE_MS = 30 * 60_000L

    /** The next time [r] goes off after [now], or null if it never does. */
    fun next(r: Reminder, now: LocalDateTime = LocalDateTime.now()): LocalDateTime? {
        if (!r.enabled) return null
        val at = LocalTime.of(r.hour.toInt().coerceIn(0, 23), r.minute.toInt().coerceIn(0, 59))
        val days = r.days.map { it.toInt() }.filter { it in 0..6 }.toSet()
        for (i in 0..7) {
            val date: LocalDate = now.toLocalDate().plusDays(i.toLong())
            val t = date.atTime(at)
            // java.time: Monday is 1 … Sunday 7; ours, Sunday 0 … Saturday 6.
            val ours = date.dayOfWeek.value % 7
            if (t.isAfter(now) && (days.isEmpty() || ours in days)) return t
        }
        return null
    }

    /** Sets an alarm for each enabled reminder, and takes away the alarms of any others. */
    fun schedule(context: Context, reminders: List<Reminder>) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val before = prefs.getStringSet(KEY_SET, emptySet()).orEmpty()
        val now = mutableSetOf<String>()
        val edit = prefs.edit()
        for (r in reminders) {
            val missed = prefs.getLong(KEY_DUE + r.id, 0).takeIf { missed(r, it, prefs.getLong(KEY_SHOWN + r.id, 0)) }
            val due = missed ?: nextMs(r)
            if (due == null) {
                am.cancel(alarmIntent(context, r.id, 0))
                edit.remove(KEY_DUE + r.id)
                continue
            }
            // One set for a time that has passed goes off at once.
            setAlarm(am, due, alarmIntent(context, r.id, due))
            edit.putLong(KEY_DUE + r.id, due)
            now += r.id
        }
        for (gone in before - reminders.map { it.id }.toSet()) {
            am.cancel(alarmIntent(context, gone, 0))
            edit.remove(KEY_DUE + gone).remove(KEY_SHOWN + gone)
        }
        edit.putStringSet(KEY_SET, now).apply()
    }

    private fun nextMs(r: Reminder): Long? = next(r)?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()

    /** Whether [r]'s alarm for [due] should have gone off by now, not long ago, and wasn't shown. */
    private fun missed(r: Reminder, due: Long, shown: Long): Boolean {
        val now = System.currentTimeMillis()
        if (!r.enabled || due == shown || due > now || now - due > LATE_MS) return false
        // Not if the reminder has been given another time since.
        val at = Instant.ofEpochMilli(due).atZone(ZoneId.systemDefault()).toLocalDateTime()
        return next(r, at.minusMinutes(1)) == at
    }

    /** Whether reminders can go off on the minute (Android 12 on may ask the person to allow it). */
    fun exact(context: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

    private fun setAlarm(am: AlarmManager, atMs: Long, pi: PendingIntent) {
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
            } else {
                // Not allowed on the minute: within a few minutes of it, even while dozing.
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
            }
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi)
        }
    }

    private fun alarmIntent(context: Context, id: String, due: Long): PendingIntent = PendingIntent.getBroadcast(
        context, id.hashCode(),
        Intent(context, ReminderReceiver::class.java).setAction(ACTION_FIRE)
            .putExtra(EXTRA_ID, id).putExtra(EXTRA_DUE, due).setData(android.net.Uri.parse("evolve-reminder:$id")),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** A reminder's alarm went off: its notification, then its next alarm (the others keep theirs). */
    internal fun fire(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val due = intent.getLongExtra(EXTRA_DUE, 0)
        val r = (context.applicationContext as EvolveApplication).store.settings.reminders.firstOrNull { it.id == id } ?: return
        if (!r.enabled) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // The alarm may start the app, which sets this one again as missed before it gets here: once is enough.
        if (due != 0L && prefs.getLong(KEY_SHOWN + id, 0) == due) return
        if (due > System.currentTimeMillis() + 60_000) return
        notify(context, r)
        val next = nextMs(r) ?: return
        prefs.edit().putLong(KEY_SHOWN + id, due).putLong(KEY_DUE + id, next).apply()
        context.getSystemService(AlarmManager::class.java)?.let { setAlarm(it, next, alarmIntent(context, id, next)) }
    }

    fun ensureChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "The reminders you set, to start an activity"
            }
        )
    }

    private fun notify(context: Context, r: Reminder) {
        ensureChannel(context)
        val label = kindLabel(r.kind)
        val start = PendingIntent.getActivity(
            context, r.id.hashCode(),
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_START, r.kind.name)
                .setData(android.net.Uri.parse("evolve-start:${r.id}")),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_evolve)
            .setContentTitle("Time for: $label")
            .setContentText(r.note.ifBlank { "Tap to start." })
            .setContentIntent(start)
            .addAction(0, "Start", start)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        try {
            context.getSystemService(NotificationManager::class.java)?.notify(r.id.hashCode(), n)
        } catch (e: SecurityException) {
            Log.w("evolve", "reminder not shown: notifications not allowed", e)
        }
    }

    /** The activity a notification's tap asks to start, if any. */
    fun startKind(intent: Intent?): WorkoutKind? =
        intent?.getStringExtra(EXTRA_START)?.let { name -> WorkoutKind.entries.firstOrNull { it.name == name } }
}

/** A reminder going off, or the phone restarting (or its clock changing): alarms set again. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val store = (context.applicationContext as EvolveApplication).store
        when (intent.action) {
            Reminders.ACTION_FIRE -> Reminders.fire(context, intent)
            else -> Reminders.schedule(context, store.settings.reminders)
        }
    }
}
