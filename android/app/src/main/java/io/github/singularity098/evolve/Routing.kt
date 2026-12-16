package io.github.singularity098.evolve

import android.util.Log
import io.github.singularity098.evolve.core.LatLon
import io.github.singularity098.evolve.core.WorkoutKind
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** The way along roads or paths through some places, and how long it takes. */
data class RoadRoute(val points: List<LatLon>, val secs: Double)

/**
 * Directions along roads (or paths, for walking and cycling) from the
 * FOSSGIS OSRM servers that openstreetmap.org's own directions use: free,
 * no key. Blocking: call off the main thread. Null if there's no way by
 * road between them, or no connection.
 */
object Routing {
    /** The profile for the kind: by car, bike or on foot; none for boats and planes. */
    fun profile(kind: WorkoutKind): String? = when (kind) {
        WorkoutKind.DRIVE -> "car"
        WorkoutKind.BIKE -> "bike"
        WorkoutKind.WALK, WorkoutKind.RUN, WorkoutKind.HIKE -> "foot"
        else -> null
    }

    fun route(profile: String, through: List<LatLon>): RoadRoute? {
        if (through.size < 2) return null
        val coords = through.joinToString(";") { String.format(Locale.ROOT, "%.6f,%.6f", it.lon, it.lat) }
        val url = URL("https://routing.openstreetmap.de/routed-$profile/route/v1/driving/$coords?overview=full&geometries=geojson")
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        c.setRequestProperty("User-Agent", "Evolve-Android/0.1 (fitness tracker)")
        return try {
            if (c.responseCode != 200) return null
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            if (j.optString("code") != "Ok") return null
            val r = j.getJSONArray("routes").getJSONObject(0)
            val line = r.getJSONObject("geometry").getJSONArray("coordinates")
            val points = (0 until line.length()).map { i ->
                val p = line.getJSONArray(i)
                LatLon(p.getDouble(1), p.getDouble(0))
            }
            RoadRoute(points, r.optDouble("duration", 0.0))
        } catch (e: Exception) {
            Log.w("evolve", "routing failed", e)
            null
        } finally {
            c.disconnect()
        }
    }
}
