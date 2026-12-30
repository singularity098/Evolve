package io.github.singularity098.evolve.wear

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.wearable.Wearable
import io.github.singularity098.evolve.wire.Got
import io.github.singularity098.evolve.wire.HeartWire
import io.github.singularity098.evolve.wire.Outbox
import io.github.singularity098.evolve.wire.WatchState
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Measures the heart rate, as often as the sensor gives it (about once a second), and sends it to the
 * phone, screen on or off, from the phone's first start to its stop.
 */
class HeartService : Service(), SensorEventListener {
    companion object {
        private const val CHANNEL = "heart"
        private const val ID = 1
        private const val PHONE = "phone"
        private const val SEND_EVERY_MS = 2_000L
        /** With nothing new to say, it still says how it is this often. */
        private const val SAY_EVERY_MS = 10_000L
        /** The phone is there but hasn't said a word this long: its activity is over, or its app isn't running. */
        private const val SILENT_MS = 3 * 60_000L
        /** The phone is out of reach: it's measured for later this long, and no longer. */
        private const val APART_MS = 3 * 3_600_000L
        /** The watch is kept awake this long at a time, renewed well before it runs out. */
        private const val AWAKE_MS = 10 * 60_000L

        /** The one that's measuring, if any. On the main thread only, but for [got]. */
        @Volatile var running: HeartService? = null
            private set

        fun intent(context: Context, phone: String): Intent = Intent(context, HeartService::class.java).putExtra(PHONE, phone)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val outbox = Outbox(System.currentTimeMillis())
    private var phone: String? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var awakeAt = 0L
    private var listening = false
    private var contact = false

    /** The last heart rate, for the watch's own screen; null until there is one. */
    var bpm: Int? = null
        private set
    var state = WatchState.NO_CONTACT
        private set

    // By the time since the watch started.
    private var heardAt = 0L
    private var reachedAt = 0L
    /** Since when messages have got to the phone with no answer; null while it answers. */
    private var unansweredSince: Long? = null
    private var saidAt = 0L
    private var said: WatchState? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = this
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Measuring the heart rate", NotificationManager.IMPORTANCE_LOW))
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "evolve:heart")
            .apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(ID, notification())
        intent?.getStringExtra(PHONE)?.let { phone = it }
        heard()
        // Tried again each time the phone asks: it may have been allowed meanwhile.
        if (!listening) listen()
        handler.removeCallbacks(tick)
        handler.post(tick)
        // Not started again by itself if it's killed: the phone asks again within seconds.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        if (listening) getSystemService(SensorManager::class.java).unregisterListener(this)
        wakeLock?.let { if (it.isHeld) it.release() }
        running = null
        super.onDestroy()
    }

    private fun listen() {
        val sensors = getSystemService(SensorManager::class.java)
        val sensor = sensors.getDefaultSensor(Sensor.TYPE_HEART_RATE)
        state = when {
            checkSelfPermission(Manifest.permission.BODY_SENSORS) != PackageManager.PERMISSION_GRANTED -> WatchState.NOT_ALLOWED
            sensor == null -> WatchState.NO_SENSOR
            // 0: each reading at once, none held back to save power.
            sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL, 0) -> {
                listening = true
                WatchState.NO_CONTACT
            }
            else -> WatchState.NO_SENSOR
        }
    }

    // ------------------------------------------------------------- the sensor

    override fun onSensorChanged(event: SensorEvent) {
        val beats = event.values.firstOrNull()?.roundToInt() ?: return
        contact = event.accuracy != SensorManager.SENSOR_STATUS_NO_CONTACT && beats > 0
        state = if (contact) WatchState.MEASURING else WatchState.NO_CONTACT
        if (!contact) {
            bpm = null
            return
        }
        bpm = beats
        val now = SystemClock.elapsedRealtime()
        // When it was taken, if the sensor keeps this clock, as it should.
        val at = event.timestamp / 1_000_000
        outbox.add(if (abs(now - at) < 60_000) minOf(at, now) else now, beats)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (accuracy == SensorManager.SENSOR_STATUS_NO_CONTACT) {
            state = WatchState.NO_CONTACT
            bpm = null
        }
    }

    // -------------------------------------------------------------- the phone

    private fun heard() {
        heardAt = SystemClock.elapsedRealtime()
        unansweredSince = null
    }

    /** The phone has these. Called on another thread. */
    fun got(g: Got) {
        handler.post {
            if (running !== this) return@post
            if (!outbox.got(g)) return@post
            heard()
            // Catching up after a time out of reach: the rest at once.
            if (outbox.size > Outbox.A_MESSAGE / 10) send()
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if (now - awakeAt > AWAKE_MS / 2) {
                awakeAt = now
                if (listening) wakeLock?.acquire(AWAKE_MS)
            }
            if (now - heardAt > APART_MS || unansweredSince?.let { now - it > SILENT_MS } == true) {
                stopSelf()
                return
            }
            if (outbox.size > 0 || state != said || now - saidAt >= SAY_EVERY_MS) send()
            handler.postDelayed(this, SEND_EVERY_MS)
        }
    }

    private fun send() {
        val to = phone ?: return
        val now = SystemClock.elapsedRealtime()
        saidAt = now
        said = state
        // It fails at once when the phone's out of reach; what it held stays until the phone has it.
        Wearable.getMessageClient(this).sendMessage(to, HeartWire.READINGS, outbox.next(now, state).encode())
            .addOnSuccessListener { if (unansweredSince == null) unansweredSince = now }
            .addOnFailureListener {
                unansweredSince = null
                Log.d("evolve", "the phone is out of reach: ${it.message}")
            }
    }

    private fun notification(): Notification = Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.ic_stat_evolve)
        .setContentTitle("Heart rate to Evolve")
        .setContentText("While your activity is under way")
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .setOngoing(true)
        .build()
}
