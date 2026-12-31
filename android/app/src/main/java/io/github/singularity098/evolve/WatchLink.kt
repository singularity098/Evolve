package io.github.singularity098.evolve

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import io.github.singularity098.evolve.core.HeartSample
import io.github.singularity098.evolve.wire.HeartWire
import io.github.singularity098.evolve.wire.Inbox
import io.github.singularity098.evolve.wire.Readings
import io.github.singularity098.evolve.wire.WatchState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Evolve's own app on a Wear OS watch (android/wear): while an activity is under way it's asked to
 * measure, and its heart rate comes here every couple of seconds. [WorkoutService] says from when to
 * when. The two talk through Google Play services; a phone without them, or with no such watch, just
 * has none. All on the main thread.
 */
class WatchLink(private val context: Context, private val store: Store) {
    companion object {
        /** The watch is asked again this often: it may have been out of reach, or its app stopped. */
        private const val ASK_EVERY_MS = 15_000L
        /** Which watches are in reach is looked at this often. */
        private const val LOOK_EVERY_MS = 5_000L
        /** A heart rate older than this isn't shown as the current one. */
        private const val CURRENT_MS = 15_000L
        /** The sensor gets this long to find the pulse before it's said that it hasn't. */
        private const val SETTLE_MS = 20_000L
        /** The watch says how it is at least every 10 seconds or so: silent for longer, its app isn't running. */
        private const val SILENT_MS = 20_000L
    }

    /** How the heart rate is coming along, for the activity's screen. */
    enum class Status { LOOKING, NO_WATCH, NO_APP, STARTING, SILENT, NO_READINGS, NOT_ALLOWED, NO_SENSOR, REFUSED, LIVE }

    private enum class Reach { UNKNOWN, NO_WATCH, NO_APP, APP }

    /** A heart rate, and when it was taken, by the time since the phone started. */
    class Beat(val bpm: Int, val at: Long)

    private val _last = MutableStateFlow<Beat?>(null)
    /** The latest of the activity under way. */
    val last: StateFlow<Beat?> = _last
    private val _state = MutableStateFlow<WatchState?>(null)
    /** What the watch last said of itself; null until it has. */
    val state: StateFlow<WatchState?> = _state

    private var job: Job? = null
    private var inbox = Inbox()
    private var reach = Reach.UNKNOWN
    // By the time since the phone started: when the watch's app came into reach, and last sent anything.
    private var foundAt = 0L
    private var heardAt = 0L

    /** The heart rate now, if the watch is sending it. */
    fun bpm(): Int? = _last.value?.takeIf { SystemClock.elapsedRealtime() - it.at < CURRENT_MS }?.bpm

    fun status(): Status {
        if (bpm() != null) return Status.LIVE
        val now = SystemClock.elapsedRealtime()
        return when (reach) {
            Reach.UNKNOWN -> Status.LOOKING
            Reach.NO_WATCH -> Status.NO_WATCH
            Reach.NO_APP -> Status.NO_APP
            Reach.APP -> {
                val heard = heardAt >= foundAt && now - heardAt < SILENT_MS
                val state = _state.value.takeIf { heard }
                when {
                    state == WatchState.NOT_ALLOWED -> Status.NOT_ALLOWED
                    state == WatchState.NO_SENSOR -> Status.NO_SENSOR
                    state == WatchState.REFUSED -> Status.REFUSED
                    now - foundAt < SETTLE_MS -> Status.STARTING
                    // Off the wrist some sensors say so, and others just stop.
                    heard -> Status.NO_READINGS
                    else -> Status.SILENT
                }
            }
        }
    }

    fun start() {
        if (job != null) return
        inbox = Inbox()
        reach = Reach.UNKNOWN
        heardAt = 0L
        _last.value = null
        job = store.scope.launch {
            try {
                Wearable.getMessageClient(context).addListener(listener).await()
                var askedAt = 0L
                while (true) {
                    val watches = watches(CapabilityClient.FILTER_REACHABLE)
                    val now = SystemClock.elapsedRealtime()
                    val found = when {
                        watches.isNotEmpty() -> Reach.APP
                        anyWatch() -> Reach.NO_APP
                        else -> Reach.NO_WATCH
                    }
                    val back = found == Reach.APP && reach != Reach.APP
                    if (back) foundAt = now
                    reach = found
                    if (back || now - askedAt >= ASK_EVERY_MS) {
                        askedAt = now
                        for (w in watches) send(w.first, HeartWire.START)
                    }
                    delay(LOOK_EVERY_MS)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No Google Play services.
                reach = Reach.NO_WATCH
                Log.i("evolve", "no link to a watch here: ${e.message}")
            }
        }
    }

    fun stop() {
        job?.cancel() ?: return
        job = null
        _last.value = null
        try {
            Wearable.getMessageClient(context).removeListener(listener)
        } catch (e: Exception) {
            Log.w("evolve", "the watch's listener", e)
        }
        store.scope.launch { for (w in watches(CapabilityClient.FILTER_REACHABLE)) send(w.first, HeartWire.STOP) }
    }

    /** The watches with Evolve on them, in reach or (with FILTER_ALL) not: each one's id and name. */
    suspend fun watches(filter: Int = CapabilityClient.FILTER_ALL): List<Pair<String, String>> = try {
        Wearable.getCapabilityClient(context).getCapability(HeartWire.CAPABILITY, filter).await()
            .nodes.map { it.id to it.displayName }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // No Google Play services, or none that know of watches.
        emptyList()
    }

    /** Whether any watch is connected, with Evolve on it or not. */
    private suspend fun anyWatch(): Boolean = try {
        Wearable.getNodeClient(context).connectedNodes.await().isNotEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private suspend fun send(watch: String, path: String, data: ByteArray = ByteArray(0)) {
        try {
            Wearable.getMessageClient(context).sendMessage(watch, path, data).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.i("evolve", "the watch is out of reach: ${e.message}")
        }
    }

    private val listener = MessageClient.OnMessageReceivedListener { event -> onMessage(event) }

    private fun onMessage(event: MessageEvent) {
        if (event.path != HeartWire.READINGS || job == null) return
        val r = Readings.decode(event.data) ?: return
        _state.value = r.state
        heardAt = SystemClock.elapsedRealtime()
        val fresh = inbox.fresh(r)
        if (fresh.isNotEmpty()) {
            val now = System.currentTimeMillis()
            try {
                store.engine.addHeart(fresh.map { HeartSample(now - it.agoMs, it.bpm.toUInt()) })
            } catch (e: Exception) {
                // Not kept, so the watch isn't told it was: it sends it again.
                Log.e("evolve", "the watch's heart rate could not be kept", e)
                return
            }
            val b = fresh.last()
            _last.value = Beat(b.bpm, SystemClock.elapsedRealtime() - b.agoMs)
        }
        val got = inbox.keep(r)
        store.scope.launch { send(event.sourceNodeId, HeartWire.GOT, got.encode()) }
    }
}
