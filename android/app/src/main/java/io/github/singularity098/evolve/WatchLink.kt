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
        /** With no watch in reach, looked for again this often. */
        private const val LOOK_EVERY_MS = 30_000L
        /** A heart rate older than this isn't shown as the current one. */
        private const val CURRENT_MS = 15_000L
    }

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

    /** The heart rate now, if the watch is sending it. */
    fun bpm(): Int? = _last.value?.takeIf { SystemClock.elapsedRealtime() - it.at < CURRENT_MS }?.bpm

    fun start() {
        if (job != null) return
        inbox = Inbox()
        _last.value = null
        job = store.scope.launch {
            try {
                Wearable.getMessageClient(context).addListener(listener).await()
                while (true) {
                    val watches = watches(CapabilityClient.FILTER_REACHABLE)
                    for (w in watches) send(w.first, HeartWire.START)
                    delay(if (watches.isEmpty()) LOOK_EVERY_MS else ASK_EVERY_MS)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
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
