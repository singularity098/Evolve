package io.github.singularity098.evolve

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.time.TimeRangeFilter
import io.github.singularity098.evolve.core.SleepSession
import io.github.singularity098.evolve.core.Workout
import io.github.singularity098.evolve.core.SleepStage
import io.github.singularity098.evolve.core.SleepStageKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/**
 * Reads sleep from Health Connect, where a watch's own app (OHealth, for a OnePlus Watch) puts
 * it, into the engine, and with it the heart rate of activities and daily steps ([WatchData]).
 * It only reads, and only while Evolve is open: on coming to the front, and
 * when asked. Nights already here stay if access is taken back.
 */
class SleepSync(private val context: Context, private val store: Store) {
    enum class Status { UNAVAILABLE, NEEDS_INSTALL, NOT_CONNECTED, CONNECTED }

    private val _status = MutableStateFlow(available())
    val status: StateFlow<Status> = _status
    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing

    private val prefs = context.getSharedPreferences("sleep", Context.MODE_PRIVATE)
    private var job: Job? = null
    private var lastSync = 0L

    private val watch = WatchData(context, store)
    /** What was allowed the last time it was looked up; null before that. */
    private var access: Set<String>? = null
    private val _heartAllowed = MutableStateFlow(false)
    val heartAllowed: StateFlow<Boolean> = _heartAllowed
    private val _stepsAllowed = MutableStateFlow(false)
    val stepsAllowed: StateFlow<Boolean> = _stepsAllowed

    /** Before access is known: whether this phone has Health Connect at all. */
    private fun available(): Status = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> Status.NOT_CONNECTED
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> Status.NEEDS_INSTALL
        else -> Status.UNAVAILABLE
    }

    /** What to ask for: sleep, what's measured during it (and the heart rate during activities), daily steps, and older nights where the phone can give them. */
    fun permissions(): Set<String> = buildSet {
        add(SLEEP)
        add(HEART)
        add(OXYGEN)
        add(BREATHING)
        add(WatchData.STEPS)
        val history = HealthConnectClient.getOrCreate(context).features
            .getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY)
        if (history == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE) add(HISTORY)
    }

    /** The permission screen closed. */
    fun answered() = sync(force = true, answered = true)

    /** Reads what's new; at most every few minutes unless [force]d. */
    fun sync(force: Boolean = false, answered: Boolean = false) {
        val before = job
        if (before?.isActive == true && !answered) return
        job = store.scope.launch {
            // One under way may have begun with less access.
            before?.join()
            try {
                val here = available()
                if (here != Status.NOT_CONNECTED) {
                    _status.value = here
                    return@launch
                }
                val client = HealthConnectClient.getOrCreate(context)
                val granted = client.permissionController.getGrantedPermissions()
                _status.value = if (SLEEP in granted) Status.CONNECTED else Status.NOT_CONNECTED
                _heartAllowed.value = HEART in granted
                _stepsAllowed.value = WatchData.STEPS in granted
                // Refused twice, Health Connect stops asking: its own settings are the way then.
                if (answered && SLEEP !in granted) {
                    store.say("Sleep isn't allowed yet: you can allow it in Health Connect, under App permissions")
                } else if (answered && WatchData.STEPS !in granted) {
                    store.say("Daily steps aren't allowed yet: you can allow them in Health Connect, under App permissions")
                }
                val justConnected = access != granted
                access = granted
                val now = System.currentTimeMillis()
                if (!force && !justConnected && now - lastSync < EVERY_MS) return@launch
                _syncing.value = true
                lastSync = now
                val history = HISTORY in granted
                // Each on its own: one that can't be read doesn't keep the others back.
                if (SLEEP in granted) {
                    attempt("Sleep".takeIf { force }) { read(client, granted, force && !(answered && WatchData.STEPS !in granted)) }
                }
                if (WatchData.STEPS in granted) attempt("Daily steps".takeIf { force }) { watch.readSteps(client, history) }
                if (HEART in granted) attempt(null) { watch.readHeart(client, history) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e("evolve", "health sync failed", t)
                if (force) store.say("Health Connect could not be read")
            } finally {
                _syncing.value = false
            }
        }
    }

    /** Runs [f]; if it fails, says that [what] couldn't be read (null: quietly). */
    private suspend fun attempt(what: String?, f: suspend () -> Unit) {
        try {
            f()
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e("evolve", "reading from Health Connect failed", t)
            if (what != null) store.say("$what could not be read from Health Connect")
        }
    }

    /** Looks for one activity's heart rate now; [tell] says what came of it. */
    fun checkHeart(w: Workout, tell: Boolean) {
        store.scope.launch {
            attempt("Heart rate".takeIf { tell }) {
                val found = withContext(Dispatchers.IO) {
                    store.engine.heartSpans(w.startedAtMs, w.startedAtMs + 1, 10u).find { it.workoutId == w.id }
                        ?.let { watch.readHeart(HealthConnectClient.getOrCreate(context), it) } == true
                }
                if (found) store.refresh()
                else if (tell) store.say("Not in Health Connect yet: open your watch's app to sync it, then check again")
            }
        }
    }

    private suspend fun read(client: HealthConnectClient, granted: Set<String>, asked: Boolean) = withContext(Dispatchers.IO) {
        // Everything the first time, and again once older nights or another measure are allowed
        // (or the data here was replaced); after that the last week, as the watch's app may
        // revise a night or be late with it.
        val access = granted.filter { it in setOf(SLEEP, HEART, OXYGEN, BREATHING, HISTORY) }.sorted().joinToString()
        val all = prefs.getString(READ_WITH, null) != access || store.engine.latestNight() == null
        val now = Instant.now()
        val since = when {
            !all -> now.minus(Duration.ofDays(7))
            HISTORY in granted -> Instant.EPOCH
            else -> now.minus(Duration.ofDays(30))
        }
        val records = client.all(SleepSessionRecord::class, TimeRangeFilter.after(since)).sortedByDescending { it.startTime }
        var complete = true
        val sessions = records.mapIndexed { i, r ->
            val s = session(r)
            // Health Connect limits how much an app reads at once: the measures only for the
            // latest nights, and a night without them rather than none if they can't be read.
            if (i >= MEASURED_NIGHTS || !complete) return@mapIndexed s
            try {
                measured(client, granted, s)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e("evolve", "sleep measures failed", t)
                complete = false
                s
            }
        }
        val changed = store.engine.putSleep(sessions)
        // Left incomplete, everything is read again next time.
        if (complete) prefs.edit().putString(READ_WITH, access).apply()
        if (changed > 0u) store.scope.launch { store.refresh() }
        if (asked) {
            store.say(
                when {
                    sessions.isEmpty() -> "No sleep in Health Connect yet: check that your watch's app is allowed to write it"
                    changed == 0u -> "Sleep is up to date"
                    changed == 1u -> "1 night read"
                    else -> "$changed nights read"
                }
            )
        }
    }

    private fun session(r: SleepSessionRecord) = SleepSession(
        id = r.metadata.id,
        source = r.metadata.dataOrigin.packageName,
        startedAtMs = r.startTime.toEpochMilli(),
        endedAtMs = r.endTime.toEpochMilli(),
        utcOffsetMin = (r.endZoneOffset ?: r.startZoneOffset ?: ZoneId.systemDefault().rules.getOffset(r.endTime)).totalSeconds / 60,
        stages = r.stages.mapNotNull { s ->
            val kind = when (s.stage) {
                SleepSessionRecord.STAGE_TYPE_AWAKE,
                SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
                SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> SleepStageKind.AWAKE
                SleepSessionRecord.STAGE_TYPE_LIGHT -> SleepStageKind.LIGHT
                SleepSessionRecord.STAGE_TYPE_DEEP -> SleepStageKind.DEEP
                SleepSessionRecord.STAGE_TYPE_REM -> SleepStageKind.REM
                SleepSessionRecord.STAGE_TYPE_SLEEPING -> SleepStageKind.ASLEEP
                else -> return@mapNotNull null
            }
            SleepStage(kind, s.startTime.toEpochMilli(), s.endTime.toEpochMilli())
        },
        averageHeartRate = null,
        lowestHeartRate = null,
        bloodOxygen = null,
        breathingRate = null,
    )

    /** With the heart rate, blood oxygen and breathing over its time, as far as they're allowed and recorded. */
    private suspend fun measured(client: HealthConnectClient, granted: Set<String>, s: SleepSession): SleepSession {
        val time = TimeRangeFilter.between(Instant.ofEpochMilli(s.startedAtMs), Instant.ofEpochMilli(s.endedAtMs))
        val heart = if (HEART in granted) {
            client.aggregate(AggregateRequest(setOf(HeartRateRecord.BPM_AVG, HeartRateRecord.BPM_MIN), time))
        } else null
        val oxygen = if (OXYGEN in granted) client.all(OxygenSaturationRecord::class, time).map { it.percentage.value } else emptyList()
        val breaths = if (BREATHING in granted) client.all(RespiratoryRateRecord::class, time).map { it.rate } else emptyList()
        return s.copy(
            averageHeartRate = heart?.get(HeartRateRecord.BPM_AVG)?.toDouble(),
            lowestHeartRate = heart?.get(HeartRateRecord.BPM_MIN)?.toDouble(),
            bloodOxygen = oxygen.filter { it > 0 }.takeIf { it.isNotEmpty() }?.average(),
            breathingRate = breaths.filter { it > 0 }.takeIf { it.isNotEmpty() }?.average(),
        )
    }

    companion object {
        private val SLEEP = HealthPermission.getReadPermission(SleepSessionRecord::class)
        private val HEART = WatchData.HEART
        private val OXYGEN = HealthPermission.getReadPermission(OxygenSaturationRecord::class)
        private val BREATHING = HealthPermission.getReadPermission(RespiratoryRateRecord::class)
        private const val HISTORY = HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY

        /** The access everything was last read with. */
        private const val READ_WITH = "read_with"
        private const val EVERY_MS = 5 * 60_000L
        private const val MEASURED_NIGHTS = 60

        /** Health Connect's page in the Play Store, for phones (before Android 14) without it. */
        fun installIntent() = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata"))

        /** Health Connect opened Evolve to have it say what the data is for. */
        fun asksForReasons(intent: Intent?) = intent?.action == "androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE" ||
            intent?.action == Intent.ACTION_VIEW_PERMISSION_USAGE
    }
}
