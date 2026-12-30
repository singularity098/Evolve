package io.github.singularity098.evolve

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.singularity098.evolve.ui.EvolveBackground
import io.github.singularity098.evolve.ui.MapStylesToCache
import io.github.singularity098.evolve.ui.elapsedMs
import io.github.singularity098.evolve.ui.lookNamed
import io.github.singularity098.evolve.core.BreathMode
import io.github.singularity098.evolve.core.BreathPhase
import io.github.singularity098.evolve.core.breathModeLabel
import io.github.singularity098.evolve.core.Intensity
import io.github.singularity098.evolve.core.Session
import io.github.singularity098.evolve.core.TimerMode
import io.github.singularity098.evolve.core.TrackPoint
import io.github.singularity098.evolve.core.WorkoutKind
import io.github.singularity098.evolve.core.flattenProgram
import io.github.singularity098.evolve.core.formatDistance
import io.github.singularity098.evolve.core.formatDuration
import io.github.singularity098.evolve.core.formatWeight
import io.github.singularity098.evolve.core.kindIsFitness
import io.github.singularity098.evolve.core.formatNumber
import io.github.singularity098.evolve.core.kindCountsSteps
import io.github.singularity098.evolve.core.kindLabel
import io.github.singularity098.evolve.core.kindUsesGps

/** The grey of a set still to do in the notification, its ring and number. */
private const val SET_GREY = 0xFF9AA0A6.toInt()

/** Each set slot's views in the notification layouts: the frame, its circle, its reps. */
private val SET_IDS = arrayOf(
    intArrayOf(R.id.set0, R.id.set0_circle, R.id.set0_reps),
    intArrayOf(R.id.set1, R.id.set1_circle, R.id.set1_reps),
    intArrayOf(R.id.set2, R.id.set2_circle, R.id.set2_reps),
    intArrayOf(R.id.set3, R.id.set3_circle, R.id.set3_reps),
    intArrayOf(R.id.set4, R.id.set4_circle, R.id.set4_reps),
    intArrayOf(R.id.set5, R.id.set5_circle, R.id.set5_reps),
    intArrayOf(R.id.set6, R.id.set6_circle, R.id.set6_reps),
)

/**
 * Runs while a workout is under way, so it goes on with the screen off or
 * the app in the background: the notification, the GPS for walks, runs,
 * hikes and rides, and the sounds that mark the end of a rest, each
 * interval, a meditation's end, a breath round's recovery and each step of a paced breath.
 */
class WorkoutService : Service() {
    companion object {
        private const val CHANNEL = "workout"
        private const val ID = 1
        /** The alert when it pauses itself back where it started: it rings, unlike the other. */
        private const val ALERT_CHANNEL = "auto_pause"
        private const val ALERT_ID = 2
        /** The alert's Resume button. */
        private const val ACTION_RESUME = "io.github.singularity098.evolve.RESUME"
        /** A set circle tapped in the notification: extras [EXTRA_EXERCISE] and [EXTRA_SET]. */
        private const val ACTION_SET = "io.github.singularity098.evolve.SET"
        private const val EXTRA_EXERCISE = "exercise"
        private const val EXTRA_SET = "set"
        /** How many set circles the notification has room for. */
        private const val SLOTS = 7
        /** The phone is kept awake this long at a time, renewed well before it runs out. */
        private const val AWAKE_MS = 30 * 60_000L
        private const val AWAKE_AGAIN_MS = 10 * 60_000L
        /** An interval's count-in is got ready this long before its end: the first tick is at 3 s. */
        private const val COUNT_IN_MS = 4_000L

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, WorkoutService::class.java))
            } catch (e: Exception) {
                // Not allowed from the background (Android 12+): MainActivity starts it when opened.
                Log.w("evolve", "the workout service could not start", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WorkoutService::class.java))
        }
    }

    private val store get() = (application as EvolveApplication).store
    private lateinit var tones: Tones
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    /** When it was last renewed, by the time since the phone started. */
    private var awakeAt = 0L
    private var locationManager: LocationManager? = null
    private var gpsOn = false
    private var stepsOn = false
    /** The step counter's last reading (steps since the phone started); null until the first. */
    private var lastStepReading: Float? = null
    // Asking for the place's name: whether an answer is awaited, how often it was asked, and when to ask again.
    private var placeAsking = false
    private var placeTries = 0
    private var placeAgainAt = 0L

    /** Whether this service has seen its workout yet: later starts only wake it up. */
    private var begun = false

    // What has been sounded already, so each cue plays once.
    private var restNotified: Long? = null
    private var lastInterval = -1
    /** The interval whose end is being counted in, or was; -1 for none. */
    private var countedIn = -1
    private var timerDone = false
    private var meditationDone = false
    private var lastBreathStep = -1
    private var breathDone = false
    private var lastNotified = 0L
    private var lastStillCheck = 0L
    private var alertShown = false

    // Every method spelled out: before Android 11 the others had no default.
    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = onLocation(location)

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    // The pedometer: the step counter reports a running total since the phone started,
    // so each reading's rise over the last is new steps.
    private val stepListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val total = event.values.firstOrNull() ?: return
            val last = lastStepReading
            lastStepReading = total
            // The first reading only sets where counting starts from; a reboot resets the total.
            if (last != null && total > last) store.addSteps((total - last).toInt())
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        tones = Tones(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Activity in progress", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(ALERT_CHANNEL, "Activity paused by itself", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Back where the activity started and standing still: probably over, but not finished"
                setShowBadge(false)
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SET) tapSet(intent.getIntExtra(EXTRA_EXERCISE, -1), intent.getIntExtra(EXTRA_SET, -1))
        if (intent?.action == ACTION_RESUME) {
            val now = System.currentTimeMillis()
            store.live { resume(now) }
            lastNotified = 0
        }
        val session = store.session.value
        if (session == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val gps = kindUsesGps(session.kind) && hasLocation()
        val type = when {
            Build.VERSION.SDK_INT >= 34 ->
                ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH or (if (gps) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
            Build.VERSION.SDK_INT >= 29 && gps -> ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            else -> 0
        }
        var withGps = gps
        try {
            ServiceCompat.startForeground(this, ID, notification("Starting…"), type)
        } catch (e: Exception) {
            // Location can't start from the background: carry on without it
            // until the app is opened again (MainActivity restarts this).
            Log.w("evolve", "startForeground failed", e)
            withGps = false
            try {
                ServiceCompat.startForeground(this, ID, notification("Starting…"), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else 0)
            } catch (e2: Exception) {
                Log.e("evolve", "startForeground failed again", e2)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (wakeLock == null) {
            // The timers and cues must keep time with the screen off.
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "evolve:workout")
                .apply { setReferenceCounted(false) }
            stayAwake()
        }
        if (withGps) startGps()
        if (kindCountsSteps(session.kind)) startSteps()
        if (kindIsFitness(session.kind)) store.watch.start()
        if (!begun) {
            begun = true
            alreadyOver(session)
        }
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_STICKY
    }

    /** What ended while nothing was running (a rest, a timer, a meditation) isn't announced late. */
    private fun alreadyOver(s: Session) {
        val now = System.currentTimeMillis()
        s.lifting?.restUntilMs?.let { if (it <= now) restNotified = it }
        timerDone = s.timer != null && store.engine.timerStatus(now)?.finished == true
        meditationDone = s.meditation?.let { elapsedMs(s, now) >= it.targetSecs.toLong() * 1000 } == true
        breathDone = store.engine.pacedBreathStatus(now)?.finished == true
    }

    /** Keeps the processor going for the next while, however long the workout gets. */
    private fun stayAwake() {
        awakeAt = SystemClock.elapsedRealtime()
        wakeLock?.acquire(AWAKE_MS)
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        tones.close()
        clearAlert()
        stopGps()
        stopSteps()
        store.watch.stop()
        MapCache.forget()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    // ---------------------------------------------------------------- GPS

    private fun hasLocation() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    private fun startGps() {
        if (gpsOn || !hasLocation()) return
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        locationManager = lm
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper())
            gpsOn = true
            // Somewhere to show the map until the first fix.
            if (store.location.value == null) {
                (lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER))
                    ?.let { store.location.value = it }
            }
        } catch (e: Exception) {
            Log.e("evolve", "GPS failed", e)
            store.say("The GPS could not be started")
        }
    }

    private fun stopGps() {
        if (gpsOn) locationManager?.removeUpdates(listener)
        gpsOn = false
    }

    // ---------------------------------------------------------- steps

    private fun startSteps() {
        if (stepsOn) return
        if (Build.VERSION.SDK_INT >= 29 &&
            checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED
        ) return
        val sm = getSystemService(SENSOR_SERVICE) as SensorManager
        val counter = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return
        lastStepReading = null
        // Batched up to ten seconds: the count needn't wake the phone each step.
        stepsOn = sm.registerListener(stepListener, counter, SensorManager.SENSOR_DELAY_NORMAL, 10_000_000)
    }

    private fun stopSteps() {
        if (stepsOn) (getSystemService(SENSOR_SERVICE) as SensorManager).unregisterListener(stepListener)
        stepsOn = false
    }

    private fun onLocation(loc: Location) {
        store.location.value = loc
        val s = store.session.value ?: return
        if (s.pausedAtMs != null) return
        val autoPaused = store.addPoint(
            TrackPoint(
                lat = loc.latitude,
                lon = loc.longitude,
                alt = if (loc.hasAltitude()) loc.altitude else null,
                // When the fix was made, by this phone's clock, as everything else here is: the
                // satellites' time can be seconds (or, with the clock set by hand, minutes) off it.
                tMs = System.currentTimeMillis() - (SystemClock.elapsedRealtimeNanos() - loc.elapsedRealtimeNanos).coerceAtLeast(0) / 1_000_000,
                accuracy = if (loc.hasAccuracy()) loc.accuracy.toDouble() else 10.0,
                seg = 0u,
            ),
            // The GPS's own speed (from the Doppler shift): right at once, where an
            // average over fixes lags behind a plane taking off or landing.
            if (loc.hasSpeed()) loc.speed.toDouble() else null,
        )
        if (autoPaused) onAutoPaused()
        if (loc.hasAccuracy() && loc.accuracy < 50) {
            // Not on a drive or a flight: it would fetch a fresh 20-mile square every few
            // minutes (every few seconds in the air), hundreds of megabytes over a long trip.
            // The map still loads what's looked at, as it always does.
            if (s.kind != WorkoutKind.DRIVE && s.kind != WorkoutKind.PLANE) {
                MapCache.ensure(this, loc.latitude, loc.longitude, store.settings.mapCacheMiles, MapStylesToCache)
            }
            if (s.gps?.placeName.isNullOrEmpty()) askPlace(s, loc)
        }
    }

    /**
     * Finds a name for where it started. With no answer (no signal at the trailhead), it asks
     * again after a minute, then after longer and longer, up to every half hour.
     */
    private fun askPlace(s: Session, loc: Location) {
        val now = SystemClock.elapsedRealtime()
        if (placeAsking || now < placeAgainAt) return
        placeAsking = true
        val start = store.trail.value.firstOrNull()
        val lat = start?.lat ?: loc.latitude
        val lon = start?.lon ?: loc.longitude
        val app = applicationContext
        Thread {
            val name = Places.nameFor(app, lat, lon)
            handler.post {
                placeAsking = false
                placeAgainAt = SystemClock.elapsedRealtime() + (60_000L shl placeTries.coerceAtMost(5)).coerceAtMost(30 * 60_000L)
                placeTries++
                // It may have ended meanwhile, and another begun somewhere else.
                if (name != null && store.session.value?.startedAtMs == s.startedAtMs) store.live { setPlaceName(name) }
            }
        }.start()
    }

    /** Paused by itself: a cue for too fast; a ringing notification for back at the start. */
    private fun onAutoPaused() {
        if (store.session.value?.gps?.backAtStart == true) showAlert() else tones.go(hard = false)
        lastNotified = 0
    }

    /**
     * Back where it started and still for a few minutes: most likely the activity's over and
     * wasn't finished. A notification that rings (the channel's sound), to finish or resume.
     */
    private fun showAlert() {
        val open = PendingIntent.getActivity(
            this, 1,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val resume = PendingIntent.getService(
            this, 2,
            Intent(this, WorkoutService::class.java).setAction(ACTION_RESUME),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val kind = store.session.value?.let { kindLabel(it.kind) } ?: "Activity"
        val n = NotificationCompat.Builder(this, ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_evolve)
            .setContentTitle("$kind paused")
            .setContentText("You're back where you started. Finish it in the app, or resume to go on.")
            .setStyle(NotificationCompat.BigTextStyle().bigText("You're back where you started and have stood still a few minutes, so it's paused. Finish it in the app, or resume to go on."))
            .setContentIntent(open)
            .addAction(0, "Resume", resume)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        try {
            getSystemService(NotificationManager::class.java).notify(ALERT_ID, n)
            alertShown = true
        } catch (e: Exception) {
            Log.w("evolve", "the paused alert could not be shown", e)
        }
    }

    private fun clearAlert() {
        if (!alertShown) return
        alertShown = false
        getSystemService(NotificationManager::class.java).cancel(ALERT_ID)
    }

    // ---------------------------------------------------------------- cues

    private val tick = object : Runnable {
        override fun run() {
            val s = store.session.value
            if (s == null) {
                stopSelf()
                return
            }
            // A cue or the notification failing must not take the app down with it.
            try {
                step(s)
            } catch (t: Throwable) {
                Log.e("evolve", "workout tick failed", t)
            }
            handler.postDelayed(this, 200)
        }
    }

    private fun step(s: Session) {
        if (SystemClock.elapsedRealtime() - awakeAt >= AWAKE_AGAIN_MS) stayAwake()
        val now = System.currentTimeMillis()
        val paused = s.pausedAtMs != null
        var text = formatDuration(elapsedMs(s, now) / 1000.0)

        s.lifting?.let { l ->
            val until = l.restUntilMs
            if (until != null && now >= until && restNotified != until) {
                restNotified = until
                tones.restOver()
            }
            if (until != null && now < until) text += " · rest ${formatDuration((until - now) / 1000.0)}"
            else if (until != null) text += " · rest over by ${formatDuration((now - until) / 1000.0)}"
            val done = l.exercises.sumOf { e -> e.sets.count { it.done } }
            val all = l.exercises.sumOf { it.sets.size }
            text += " · $done/$all sets"
        }
        s.timer?.let { t ->
            val st = store.engine.timerStatus(now)
            // Paused in the middle of a count: it's counted again after.
            if (paused && countedIn != -1) {
                countedIn = -1
                tones.stopCountIn()
            }
            if (st != null && !paused) {
                val i = st.index.toInt()
                if (lastInterval != -1 && i != lastInterval && !st.finished && countedIn != lastInterval) tones.go(isHard(st.intensity))
                if (t.mode != TimerMode.STOPWATCH && !st.finished) {
                    if (countedIn != i && st.stepRemainingMs <= COUNT_IN_MS) {
                        countedIn = i
                        val next = t.program?.let { flattenProgram(it).getOrNull(i + 1) }
                        val ending = if (next == null) Tones.Ending.DONE else if (isHard(next.intensity)) Tones.Ending.HARD else Tones.Ending.EASY
                        // As long as [now] is ago, too.
                        val left = st.stepRemainingMs - (System.currentTimeMillis() - now)
                        tones.countIn(SystemClock.elapsedRealtime() + left, st.stepTotalMs, ending)
                    }
                    text += " · ${st.label} ${formatDuration(st.stepRemainingMs / 1000.0)}"
                }
                if (st.finished && !timerDone && t.mode != TimerMode.STOPWATCH) {
                    timerDone = true
                    if (countedIn != lastInterval || lastInterval == -1) tones.done()
                }
                // A countdown has just the one, and its index stays.
                lastInterval = i
            }
        }
        s.meditation?.let { m ->
            if (!paused && !meditationDone && elapsedMs(s, now) >= m.targetSecs.toLong() * 1000) {
                meditationDone = true
                tones.bell()
            }
        }
        s.breath?.takeIf { it.mode == BreathMode.HOLDS }?.let { b ->
            val st = store.engine.breathStatus(now)
            if (st != null && b.phase == BreathPhase.RECOVERY && st.recoveryRemainingMs <= 0) {
                store.live { breathAdvance(now) }
                tones.breathe()
            }
            if (st != null) text += " · round ${st.round}"
        }
        s.breath?.takeIf { it.mode != BreathMode.HOLDS }?.let {
            val st = store.engine.pacedBreathStatus(now) ?: return@let
            if (!paused) {
                if (st.finished) {
                    if (!breathDone) tones.bell()
                    breathDone = true
                } else if (st.index.toInt() != lastBreathStep) {
                    lastBreathStep = st.index.toInt()
                    tones.breathStep(st.movement)
                }
            }
            text += if (st.finished) " · complete" else " · cycle ${st.cycle} of ${st.cycles}"
        }
        s.nerve?.let { n ->
            val done = n.glides.sumOf { (it.leftSets + it.rightSets).toInt() }
            val all = n.glides.sumOf { it.targetSets.toInt() * 2 }
            text += " · $done/$all sets"
        }
        // Back at the start and still, checked without a fix too: indoors the GPS may give none.
        if (!paused && s.gps != null && now - lastStillCheck >= 5000) {
            lastStillCheck = now
            if (store.checkBackAtStart(now)) {
                onAutoPaused()
                return
            }
        }
        // Resumed (or paused by hand after): the alert has done its job.
        if (alertShown && s.gps?.backAtStart != true) clearAlert()
        store.gps.value?.let { g ->
            text += " · " + formatDistance(g.distanceM, store.settings.distanceUnit)
            if (g.steps > 0u) text += " · ${formatNumber(g.steps.toDouble(), 0u)} steps"
        }
        store.watch.bpm()?.let { text += " · $it bpm" }
        if (paused) text = when {
            s.gps?.autoPaused == true -> "Paused (too fast) · "
            s.gps?.backAtStart == true -> "Paused (back at the start) · "
            else -> "Paused · "
        } + text

        if (now - lastNotified >= 1000) {
            lastNotified = now
            getSystemService(NotificationManager::class.java).notify(ID, notification(text))
        }
    }

    private fun isHard(i: Intensity) = i == Intensity.HARD || i == Intensity.MAX

    /** A set circle tapped in the notification: done, as a tap on it in the app does (or undone). */
    private fun tapSet(ei: Int, si: Int) {
        val set = store.session.value?.lifting?.exercises?.getOrNull(ei)?.sets?.getOrNull(si) ?: return
        val now = System.currentTimeMillis()
        store.live {
            if (set.done) undoSet(ei.toUInt(), si.toUInt())
            else completeSet(ei.toUInt(), si.toUInt(), set.targetReps, now)
        }
        // Show it at once, not at the next second.
        lastNotified = 0
    }

    /**
     * The current exercise's sets as circles to tap, for a lifting workout: [small] for the
     * collapsed notification (circles only), else with the exercise's name and [text] above.
     */
    private fun setsView(s: Session, text: String, small: Boolean): RemoteViews? {
        val l = s.lifting ?: return null
        val ei = l.current.toInt()
        val e = l.exercises.getOrNull(ei) ?: return null
        if (e.sets.isEmpty()) return null
        val v = RemoteViews(packageName, if (small) R.layout.notification_sets_small else R.layout.notification_sets)
        val next = e.sets.indexOfFirst { !it.done }
        if (!small) {
            val pending = e.sets.getOrNull(next)
            v.setTextViewText(R.id.title, e.name)
            v.setTextViewText(
                R.id.detail,
                (pending?.let { formatWeight(it.weightKg, store.settings.weightUnit) + " · " } ?: "") + text,
            )
        }
        // Too many sets for the row: the window around the next one.
        val first = if (e.sets.size <= SLOTS || next < 0) 0 else (next - SLOTS / 2).coerceIn(0, e.sets.size - SLOTS)
        val paint = lookNamed(store.settings.theme)
        for (slot in 0 until SLOTS) {
            val si = first + slot
            val set = e.sets.getOrNull(si)
            val frame = SET_IDS[slot]
            if (set == null) {
                v.setViewVisibility(frame[0], View.GONE)
                continue
            }
            v.setViewVisibility(frame[0], View.VISIBLE)
            v.setImageViewResource(
                frame[1],
                when {
                    set.done -> R.drawable.notif_set_fill
                    si == next -> R.drawable.notif_set_ring_next
                    else -> R.drawable.notif_set_ring
                },
            )
            // Grey until done: one that reads on light and dark notification shades alike.
            v.setInt(frame[1], "setColorFilter", if (set.done) paint.paintB.toArgb() else SET_GREY)
            v.setTextViewText(frame[2], "${if (set.done) set.reps else set.targetReps}")
            v.setTextColor(frame[2], if (set.done) EvolveBackground.toArgb() else SET_GREY)
            v.setOnClickPendingIntent(
                frame[0],
                PendingIntent.getService(
                    this, 100 + slot,
                    Intent(this, WorkoutService::class.java).setAction(ACTION_SET).putExtra(EXTRA_EXERCISE, ei).putExtra(EXTRA_SET, si),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
        }
        return v
    }

    private fun notification(text: String): Notification {
        val s = store.session.value
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_evolve)
            .setContentTitle(
                s?.breath?.mode?.takeIf { it != BreathMode.HOLDS }?.let { breathModeLabel(it) }
                    ?: s?.let { kindLabel(it.kind) } ?: "Evolve"
            )
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        // Lifting: the current exercise's sets, to tap off without opening the app.
        val small = s?.let { setsView(it, text, small = true) }
        if (small != null) {
            b.setStyle(NotificationCompat.DecoratedCustomViewStyle())
                .setSubText(text)
                .setCustomContentView(small)
                .setCustomBigContentView(setsView(s, text, small = false))
        }
        return b.build()
    }
}
