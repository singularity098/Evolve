package io.github.singularity098.evolve

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import io.github.singularity098.evolve.core.BreathMove
import io.github.singularity098.evolve.core.OtherAudio
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/** Evolve's sounds, synthesized: a singing bowl, short beeps, and buzzes. */
class Tones(private val context: Context) {
    private val rate = 44_100
    private val player = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "tones") }

    /** (frequency, relative amplitude) partials, decaying over [seconds]. */
    private fun render(seconds: Double, decay: Double, attack: Double, volume: Double, partials: List<Pair<Double, Double>>): ShortArray {
        val n = (seconds * rate).toInt()
        val out = ShortArray(n)
        val norm = partials.sumOf { it.second }
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            var v = 0.0
            for ((f, a) in partials) v += a * sin(2 * PI * f * t)
            val env = min(1.0, t / attack) * exp(-t / decay) * min(1.0, (seconds - t) / 0.02)
            out[i] = (v / norm * env * volume * Short.MAX_VALUE).toInt().toShort()
        }
        return out
    }

    private fun tickSound() = render(0.12, 0.1, 0.003, 0.6, listOf(880.0 to 1.0))

    private fun goSound(hard: Boolean) =
        render(0.45, 0.3, 0.004, 0.75, listOf((if (hard) 1320.0 else 660.0) to 1.0, (if (hard) 2640.0 else 1320.0) to 0.2))

    private fun doneSound() =
        render(0.2, 0.3, 0.004, 0.7, listOf(660.0 to 1.0)) +
            render(0.2, 0.3, 0.004, 0.7, listOf(880.0 to 1.0)) +
            render(0.6, 0.4, 0.004, 0.7, listOf(1320.0 to 1.0))

    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    /**
     * Asks other apps to turn down or pause while a cue plays, as Settings says: Android's
     * transient audio focus. With "lower", Android ducks the other app itself (some apps,
     * podcast players mostly, choose to pause instead); with "pause", it is told to pause and
     * resumes when the focus is given back. Returns the request to give back, or null.
     */
    private fun takeFocus(): AudioFocusRequest? {
        val gain = when (otherAudio) {
            OtherAudio.LEAVE -> return null
            OtherAudio.LOWER -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            OtherAudio.PAUSE -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        }
        val am = context.getSystemService(AudioManager::class.java) ?: return null
        val req = AudioFocusRequest.Builder(gain)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { }
            .build()
        return if (am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) req else null
    }

    // The focus held, and when it's given back: a little after the last cue, so cues close
    // together (the ticks before an interval) don't turn the music up and down between them.
    // Only touched on the tones thread.
    private var focus: AudioFocusRequest? = null
    private var release: ScheduledFuture<*>? = null

    private fun giveFocus() {
        focus?.let { context.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(it) }
        focus = null
    }

    /** No more sounds after this: the ones already asked for are heard out, then the thread ends. */
    fun close() {
        stopCountIn()
        player.shutdown()
    }

    private fun play(samples: ShortArray) {
        if (player.isShutdown) return
        player.execute {
            try {
                release?.cancel(false)
                if (focus == null) {
                    focus = takeFocus()
                    // A moment for the other app to fade down or stop before the cue starts.
                    if (focus != null) Thread.sleep(if (otherAudio == OtherAudio.PAUSE) 250 else 120)
                }
                val track = trackOf(samples)
                track.play()
                Thread.sleep(samples.size * 1000L / rate + 50)
                track.release()
            } catch (_: Exception) {
            } finally {
                giveFocusIn(1500)
            }
        }
    }

    private fun trackOf(samples: ShortArray): AudioTrack {
        val track = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(samples.size * 2)
            .build()
        track.write(samples, 0, samples.size)
        return track
    }

    private fun giveFocusIn(ms: Long) {
        release?.cancel(false)
        release = if (focus == null) null else try {
            player.schedule({ giveFocus() }, ms, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            // Closed meanwhile: nothing can be put off any more.
            giveFocus()
            null
        }
    }

    // ----------------------------------------------------------- count-in

    /** What a count-in counts to. */
    enum class Ending { EASY, HARD, DONE }

    /** The count-in playing, and when it gets to its ending. Only touched on the tones thread. */
    private var counting: AudioTrack? = null
    private var countingTo = 0L
    private var countingBuzz: ScheduledFuture<*>? = null

    /**
     * The last seconds of an interval and what comes after it, [endsAt] (by the time since the
     * phone started) being when it's over: a tick at 3, 2 and 1 seconds left, as far as those are
     * within its last [withinMs], then the [ending]. It's all one sound, begun ahead of time in
     * silence, so the beats are exactly a second apart; each played as its moment came, they were
     * as uneven as the clock checks and the phone's sound starting up. Call it half a second or
     * more before the first tick.
     */
    fun countIn(endsAt: Long, withinMs: Long, ending: Ending) {
        if (player.isShutdown) return
        player.execute {
            try {
                stopCounting()
                countingTo = endsAt
                countingBuzz = player.schedule({ buzzFor(ending) }, endsAt - SystemClock.elapsedRealtime(), TimeUnit.MILLISECONDS)
                if (!sounds) return@execute
                release?.cancel(false)
                if (focus == null) focus = takeFocus()
                val last = when (ending) {
                    Ending.EASY -> goSound(false)
                    Ending.HARD -> goSound(true)
                    Ending.DONE -> doneSound()
                }
                val tick = tickSound()
                val lead = endsAt - SystemClock.elapsedRealtime()
                val clip = ShortArray((lead.coerceAtLeast(0) * rate / 1000).toInt() + last.size)
                val end = clip.size - last.size
                for (s in 1..3) {
                    val at = end - s * rate
                    if (s * 1000L < withinMs && at >= 0) tick.copyInto(clip, at)
                }
                last.copyInto(clip, end)
                val track = trackOf(clip)
                counting = track
                // Getting it ready took a moment: begin that far in.
                val late = (lead - (endsAt - SystemClock.elapsedRealtime())).coerceAtLeast(0) * rate / 1000
                track.setPlaybackHeadPosition(late.toInt().coerceAtMost(end))
                track.play()
                val over = lead + last.size * 1000L / rate + 300
                player.schedule({
                    track.release()
                    if (counting === track) counting = null
                }, over, TimeUnit.MILLISECONDS)
                giveFocusIn(over + 1200)
            } catch (_: Exception) {
            }
        }
    }

    /** Paused, or over early: the count stops, unless it has got to its ending. */
    fun stopCountIn() {
        if (!player.isShutdown) player.execute { stopCounting() }
    }

    private fun stopCounting() {
        if (SystemClock.elapsedRealtime() >= countingTo) return
        countingBuzz?.cancel(false)
        countingTo = 0
        try {
            counting?.pause()
        } catch (_: IllegalStateException) {
        }
        counting = null
        giveFocusIn(300)
    }

    private fun buzzFor(ending: Ending) = vibrate(
        when (ending) {
            Ending.EASY -> longArrayOf(0, 150)
            Ending.HARD -> longArrayOf(0, 400)
            Ending.DONE -> longArrayOf(0, 200, 100, 200, 100, 400)
        }
    )

    private val sounds get() = (context.applicationContext as EvolveApplication).store.settings.sounds
    private val otherAudio get() = (context.applicationContext as EvolveApplication).store.settings.otherAudio
    private val buzz get() = (context.applicationContext as EvolveApplication).store.settings.vibrate

    /** The end of a meditation: a short singing bowl in a little reverb. */
    fun bell() {
        if (sounds) play(bowl)
        vibrate(longArrayOf(0, 120))
    }

    /**
     * A struck singing bowl (G3): inharmonic partials, each a slowly beating pair, ringing for
     * about a second, then a light reverb tail; about six seconds in all. Rendered once.
     */
    private val bowl: ShortArray by lazy {
        val seconds = 6.0
        val n = (seconds * rate).toInt()
        val f = 196.0
        // (ratio, amplitude, decay seconds, beat Hz)
        val partials = listOf(
            doubleArrayOf(1.0, 1.0, 1.1, 0.9),
            doubleArrayOf(2.76, 0.45, 0.7, 1.7),
            doubleArrayOf(5.40, 0.18, 0.45, 2.3),
            doubleArrayOf(8.93, 0.07, 0.3, 3.1),
        )
        val dry = DoubleArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            var v = 0.0
            for (p in partials) {
                val hz = f * p[0]
                v += p[1] * 0.5 * (sin(2 * PI * hz * t) + sin(2 * PI * (hz + p[3]) * t)) * exp(-t / p[2])
            }
            dry[i] = v * min(1.0, t / 0.012)
        }
        val wet = reverb(dry, 0.3)
        val fade = (0.5 * rate).toInt()
        for (i in 0 until fade) wet[n - 1 - i] *= i.toDouble() / fade
        val peak = wet.maxOf { abs(it) }
        ShortArray(n) { (wet[it] / peak * 0.7 * Short.MAX_VALUE).toInt().toShort() }
    }

    // Render the singing bowl off the main thread, ahead of its first use. This must come after
    // `bowl` is declared: an init block runs in source order, and one placed above it handed the
    // tones thread a delegate that wasn't there yet (a NullPointerException there killed the app
    // as a workout started).
    init {
        player.execute {
            try {
                bowl
            } catch (_: Throwable) {
            }
        }
    }

    /** A small Schroeder reverb: four feedback combs in parallel, then two allpasses. */
    private fun reverb(x: DoubleArray, mix: Double): DoubleArray {
        fun comb(x: DoubleArray, d: Int, g: Double): DoubleArray {
            val y = x.copyOf()
            for (i in d until y.size) y[i] += g * y[i - d]
            return y
        }
        fun allpass(x: DoubleArray, d: Int, g: Double): DoubleArray {
            val w = comb(x, d, g)
            return DoubleArray(x.size) { -g * w[it] + (if (it >= d) w[it - d] else 0.0) }
        }
        val combs = listOf(1557 to 0.84, 1617 to 0.83, 1491 to 0.85, 1422 to 0.86).map { (d, g) -> comb(x, d, g) }
        var w = DoubleArray(x.size) { i -> combs.sumOf { it[i] } / combs.size }
        w = allpass(w, 225, 0.5)
        w = allpass(w, 556, 0.5)
        return DoubleArray(x.size) { (1 - mix) * x[it] + mix * w[it] }
    }

    /** Rest over: up a fifth. */
    fun restOver() {
        if (sounds) play(render(0.18, 0.2, 0.005, 0.7, listOf(660.0 to 1.0)) + render(0.35, 0.25, 0.005, 0.7, listOf(990.0 to 1.0)))
        vibrate(longArrayOf(0, 250, 120, 250))
    }

    /** A new interval that wasn't counted in: high for hard work, low for rest. */
    fun go(hard: Boolean) {
        if (sounds) play(goSound(hard))
        buzzFor(if (hard) Ending.HARD else Ending.EASY)
    }

    /** All done, not counted in. */
    fun done() {
        if (sounds) play(doneSound())
        buzzFor(Ending.DONE)
    }

    /** Breathe in (the recovery breath is over: breathe on): the same singing bowl. */
    fun breathe() {
        if (sounds) play(bowl)
        vibrate(longArrayOf(0, 150))
    }

    /**
     * A step of a paced breath: a soft low note, up to breathe in, down to breathe out and one in
     * the middle to hold. Short, unlike the bowl, so it's over well before the next step.
     */
    fun breathStep(m: BreathMove) {
        val (hz, buzzMs) = when (m) {
            BreathMove.IN -> 392.0 to 120L
            BreathMove.HOLD_FULL, BreathMove.HOLD_EMPTY -> 329.6 to 50L
            BreathMove.OUT -> 261.6 to 220L
        }
        if (sounds) play(render(0.9, 0.3, 0.03, 0.6, listOf(hz to 1.0, hz * 2 to 0.2)))
        vibrate(longArrayOf(0, buzzMs))
    }

    private fun vibrate(pattern: LongArray) {
        if (!buzz) return
        val v: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
        v?.vibrate(VibrationEffect.createWaveform(pattern, -1))
    }
}
