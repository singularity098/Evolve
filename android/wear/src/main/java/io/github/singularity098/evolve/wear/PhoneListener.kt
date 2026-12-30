package io.github.singularity098.evolve.wear

import android.util.Log
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import io.github.singularity098.evolve.wire.Got
import io.github.singularity098.evolve.wire.HeartWire
import io.github.singularity098.evolve.wire.Readings
import io.github.singularity098.evolve.wire.WatchState

/** The phone's messages. The system starts this for each, whether the app is running or not and with the screen off. */
class PhoneListener : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            HeartWire.START -> try {
                startForegroundService(HeartService.intent(this, event.sourceNodeId))
            } catch (e: Exception) {
                Log.w("evolve", "measuring could not start", e)
                Wearable.getMessageClient(this)
                    .sendMessage(event.sourceNodeId, HeartWire.READINGS, Readings(0, WatchState.REFUSED, 0, emptyList()).encode())
            }
            HeartWire.STOP -> stopService(HeartService.intent(this, event.sourceNodeId))
            HeartWire.GOT -> Got.decode(event.data)?.let { HeartService.running?.got(it) }
        }
    }
}
