package io.github.singularity098.evolve.wire

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

// What Evolve on the phone and on the watch say to each other. Both apps are built with this file.
//
// The phone says START, again every so often while an activity is under way, and STOP at its end. The
// watch sends READINGS: each has a number, and goes again until the phone has said (GOT) that it has
// it, so none is lost while the two are out of reach. A reading says how long ago it was taken, not
// when: the two clocks needn't agree. No Android here, so it can be tried without a watch.

object HeartWire {
    /** The capability the watch app declares (its res/values/wear.xml). */
    const val CAPABILITY = "evolve_heart"
    const val START = "/evolve/heart/start"
    const val STOP = "/evolve/heart/stop"
    const val GOT = "/evolve/heart/got"
    const val READINGS = "/evolve/heart/readings"
}

/** How the watch is getting on. The order is what's sent: only add to the end. */
enum class WatchState {
    MEASURING,
    /** It isn't on a wrist, or can't feel the pulse yet. */
    NO_CONTACT,
    /** Its app hasn't been let use the heart rate. */
    NOT_ALLOWED,
    /** It has no heart rate sensor an app can use. */
    NO_SENSOR,
    /** Android wouldn't let it start in the background. */
    REFUSED,
}

/** A heart rate, and how long before it was sent it was taken. */
data class Reading(val agoMs: Int, val bpm: Int)

/** [readings] numbered from [first] on. [run] is new each time the watch begins, as the numbers are. */
class Readings(val run: Long, val state: WatchState, val first: Int, val readings: List<Reading>) {
    fun encode(): ByteArray {
        val bytes = ByteArrayOutputStream(16 + readings.size * 6)
        DataOutputStream(bytes).run {
            writeByte(state.ordinal)
            writeLong(run)
            writeInt(first)
            writeShort(readings.size)
            for (r in readings) {
                writeInt(r.agoMs)
                writeShort(r.bpm)
            }
        }
        return bytes.toByteArray()
    }

    companion object {
        /** Null if it isn't one. */
        fun decode(bytes: ByteArray): Readings? = try {
            DataInputStream(ByteArrayInputStream(bytes)).run {
                val state = WatchState.entries.getOrElse(readUnsignedByte()) { WatchState.MEASURING }
                val run = readLong()
                val first = readInt()
                Readings(run, state, first, List(readUnsignedShort()) { Reading(readInt(), readUnsignedShort()) })
            }
        } catch (_: java.io.IOException) {
            null
        }
    }
}

/** The phone has every reading of [run] before number [next]. */
class Got(val run: Long, val next: Int) {
    fun encode(): ByteArray {
        val bytes = ByteArrayOutputStream(12)
        DataOutputStream(bytes).run { writeLong(run); writeInt(next) }
        return bytes.toByteArray()
    }

    companion object {
        fun decode(bytes: ByteArray): Got? = try {
            DataInputStream(ByteArrayInputStream(bytes)).run { Got(readLong(), readInt()) }
        } catch (_: java.io.IOException) {
            null
        }
    }
}

/** On the watch: the readings the phone doesn't have yet, for [run]. Times are since the watch started. */
class Outbox(private val run: Long) {
    private val at = ArrayDeque<Long>()
    private val bpm = ArrayDeque<Int>()
    private var first = 0

    val size get() = at.size

    fun add(atMs: Long, beats: Int) {
        at.addLast(atMs)
        bpm.addLast(beats)
        // Hours out of reach: the oldest go.
        while (at.size > MOST) drop()
    }

    private fun drop() {
        at.removeFirst()
        bpm.removeFirst()
        first++
    }

    /** The oldest of what's waiting, as much as goes in one message. */
    fun next(nowMs: Long, state: WatchState): Readings =
        Readings(run, state, first, List(minOf(at.size, A_MESSAGE)) { Reading((nowMs - at[it]).coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), bpm[it]) })

    /** Whether that was for this run. */
    fun got(g: Got): Boolean {
        if (g.run != run) return false
        while (first < g.next && at.isNotEmpty()) drop()
        return true
    }

    companion object {
        /** About six hours, at one a second. */
        const val MOST = 21_600
        const val A_MESSAGE = 500
    }
}

/** On the phone: which readings are new. */
class Inbox {
    private val next = HashMap<Long, Int>()

    /** Those of [r] not had before. */
    fun fresh(r: Readings): List<Reading> = r.readings.drop(((next[r.run] ?: 0) - r.first).coerceAtLeast(0))

    /** Once they're kept: what to tell the watch. */
    fun keep(r: Readings): Got {
        val n = maxOf(next[r.run] ?: 0, r.first + r.readings.size)
        next[r.run] = n
        return Got(r.run, n)
    }
}
