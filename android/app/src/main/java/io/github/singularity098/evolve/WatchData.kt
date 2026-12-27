package io.github.singularity098.evolve

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import io.github.singularity098.evolve.core.DaySteps
import io.github.singularity098.evolve.core.HeartSample
import io.github.singularity098.evolve.core.HeartSpan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import kotlin.reflect.KClass

/**
 * What else a watch puts in Health Connect besides sleep: the heart rate during each activity, and
 * each day's steps. [SleepSync] has the connection and says when to read. Each returns whether
 * anything changed.
 */
internal class WatchData(context: Context, private val store: Store) {
    private val prefs = context.getSharedPreferences("watch", Context.MODE_PRIVATE)

    /**
     * The heart rate of the last few days' activities (the watch may be late with it), then of the
     * older ones, once: newest first, and going on from there next time if Health Connect stops it
     * (it limits how much an app reads at once).
     */
    suspend fun readHeart(client: HealthConnectClient, history: Boolean): Boolean = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        var changed = false
        try {
            for (s in store.engine.heartSpans(now - LATE_MS, Long.MAX_VALUE, 100u)) changed = readHeart(client, s) || changed
            val access = "history=$history"
            if (prefs.getString(HEART_WITH, null) != access) {
                prefs.edit().putString(HEART_WITH, access).putLong(HEART_BEFORE, Long.MAX_VALUE).apply()
            }
            val oldest = if (history) 0L else now - Duration.ofDays(30).toMillis()
            var before = prefs.getLong(HEART_BEFORE, Long.MAX_VALUE)
            while (before > oldest) {
                val spans = store.engine.heartSpans(oldest, before, 20u)
                for (s in spans) {
                    changed = readHeart(client, s) || changed
                    before = s.fromMs
                    prefs.edit().putLong(HEART_BEFORE, before).apply()
                }
                if (spans.isEmpty()) {
                    before = Long.MIN_VALUE
                    prefs.edit().putLong(HEART_BEFORE, before).apply()
                }
            }
        } finally {
            if (changed) withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) { store.refresh() }
        }
        changed
    }

    /** One activity's heart rate. */
    suspend fun readHeart(client: HealthConnectClient, span: HeartSpan): Boolean {
        // A record can begin long before the readings wanted from it, and may be looked up by when it began.
        for (back in listOf(1L, 24L)) {
            val from = Instant.ofEpochMilli(span.fromMs).minus(Duration.ofHours(back))
            val samples = client.all(HeartRateRecord::class, TimeRangeFilter.between(from, Instant.ofEpochMilli(span.toMs + 1)))
                .flatMap { it.samples }
                .map { HeartSample(it.time.toEpochMilli(), it.beatsPerMinute.coerceIn(0, 999).toUInt()) }
                .filter { it.tMs in span.fromMs..span.toMs }
            if (samples.isNotEmpty()) return store.engine.putHeart(span.workoutId, samples)
        }
        return false
    }

    /** Every day the first time, then the last week again. Health Connect counts once what the phone and the watch both did. */
    suspend fun readSteps(client: HealthConnectClient, history: Boolean): Boolean = withContext(Dispatchers.IO) {
        val today = LocalDate.now()
        val access = "history=$history"
        val all = prefs.getString(STEPS_WITH, null) != access || store.engine.dailySteps().isEmpty()
        var changed = false
        if (!all) {
            changed = readSteps(client, today.minusDays(7), today) > 0
        } else {
            changed = readSteps(client, today.minusDays(29), today) > 0
            if (history) {
                // A year at a time, back to the first one without any.
                var to = today.minusDays(30)
                for (year in 1..15) {
                    val from = to.minusDays(364)
                    if (readSteps(client, from, to) == 0) break
                    changed = true
                    to = from.minusDays(1)
                }
            }
            prefs.edit().putString(STEPS_WITH, access).apply()
        }
        if (changed) withContext(Dispatchers.Main) { store.refresh() }
        changed
    }

    /** The days from [first] to [last]; how many had steps. */
    private suspend fun readSteps(client: HealthConnectClient, first: LocalDate, last: LocalDate): Int {
        val zone = ZoneId.systemDefault()
        val days = client.aggregateGroupByPeriod(
            AggregateGroupByPeriodRequest(
                setOf(StepsRecord.COUNT_TOTAL),
                TimeRangeFilter.between(first.atStartOfDay(), last.plusDays(1).atStartOfDay()),
                Period.ofDays(1),
            )
        ).mapNotNull { d ->
            val n = d.result[StepsRecord.COUNT_TOTAL]?.takeIf { it > 0 } ?: return@mapNotNull null
            val day = d.startTime.toLocalDate()
            DaySteps(day.toEpochDay(), day.atStartOfDay(zone).toInstant().toEpochMilli(), n.coerceAtMost(1_000_000).toUInt())
        }
        store.engine.putSteps(days)
        return days.size
    }

    companion object {
        val HEART = HealthPermission.getReadPermission(HeartRateRecord::class)
        val STEPS = HealthPermission.getReadPermission(StepsRecord::class)

        /** An activity this recent may still get its heart rate, or more of it. */
        const val LATE_MS = 3 * 86_400_000L

        /** The access everything was last read with. */
        private const val HEART_WITH = "heart_with"
        private const val STEPS_WITH = "steps_with"
        /** The older activities still to read began before this. */
        private const val HEART_BEFORE = "heart_before"
    }
}

/** Every record in the time, page by page. */
internal suspend fun <T : Record> HealthConnectClient.all(type: KClass<T>, time: TimeRangeFilter): List<T> {
    val out = mutableListOf<T>()
    var page: String? = null
    do {
        val r = readRecords(ReadRecordsRequest(type, time, pageToken = page))
        out += r.records
        page = r.pageToken?.takeIf { it.isNotEmpty() }
    } while (page != null)
    return out
}
