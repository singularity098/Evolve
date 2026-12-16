package io.github.singularity098.evolve

import android.content.Context
import android.location.Geocoder
import android.util.Log
import io.github.singularity098.evolve.core.LatLon
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/** A place found by its address or name. */
data class FoundPlace(val name: String, val at: LatLon)

/**
 * A name for where a workout started ("Central Park"): OpenStreetMap's
 * Nominatim first (it knows parks and trails), then Android's geocoder.
 * Blocking: call off the main thread.
 */
object Places {
    fun nameFor(context: Context, lat: Double, lon: Double): String? =
        try {
            nominatim(lat, lon)
        } catch (e: Exception) {
            Log.w("evolve", "nominatim failed", e)
            null
        } ?: try {
            geocoder(context, lat, lon)
        } catch (e: Exception) {
            Log.w("evolve", "geocoder failed", e)
            null
        }

    private fun nominatim(lat: Double, lon: Double): String? {
        val url = URL(
            String.format(
                Locale.ROOT,
                "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=%.6f&lon=%.6f&zoom=16&accept-language=%s",
                lat, lon, Locale.getDefault().language,
            )
        )
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        // Nominatim's usage policy asks apps to say who they are.
        c.setRequestProperty("User-Agent", "Evolve-Android/0.1 (fitness tracker)")
        try {
            if (c.responseCode != 200) return null
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            val a = j.optJSONObject("address")
            val keys = listOf("park", "nature_reserve", "leisure", "tourism", "natural", "neighbourhood", "suburb", "village", "town", "city")
            val name = j.optString("name").takeIf { it.isNotBlank() && !it.first().isDigit() }
            return name ?: keys.firstNotNullOfOrNull { k -> a?.optString(k)?.takeIf { it.isNotBlank() } }
        } finally {
            c.disconnect()
        }
    }

    /**
     * Places matching an address or a name ("Kruger Gate", "1600 Amphitheatre Parkway"),
     * best first, from Nominatim, then Android's geocoder. Near [near] first, if given.
     */
    fun search(context: Context, query: String, near: LatLon?): List<FoundPlace> {
        val found = try {
            nominatimSearch(query, near)
        } catch (e: Exception) {
            Log.w("evolve", "nominatim search failed", e)
            emptyList()
        }
        if (found.isNotEmpty()) return found
        return try {
            geocoderSearch(context, query)
        } catch (e: Exception) {
            Log.w("evolve", "geocoder search failed", e)
            emptyList()
        }
    }

    private fun nominatimSearch(query: String, near: LatLon?): List<FoundPlace> {
        // A box around where the map is looking ranks nearby places first (it doesn't exclude others).
        val box = near?.let {
            String.format(Locale.ROOT, "&viewbox=%.4f,%.4f,%.4f,%.4f", it.lon - 1, it.lat + 1, it.lon + 1, it.lat - 1)
        } ?: ""
        val url = URL(
            "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=6&q=" +
                URLEncoder.encode(query, "UTF-8") + box + "&accept-language=" + Locale.getDefault().language
        )
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "Evolve-Android/0.1 (fitness tracker)")
        try {
            if (c.responseCode != 200) return emptyList()
            val a = JSONArray(c.inputStream.bufferedReader().readText())
            return (0 until a.length()).mapNotNull { i ->
                val o = a.getJSONObject(i)
                val lat = o.optString("lat").toDoubleOrNull() ?: return@mapNotNull null
                val lon = o.optString("lon").toDoubleOrNull() ?: return@mapNotNull null
                FoundPlace(o.optString("display_name").ifBlank { query }, LatLon(lat, lon))
            }
        } finally {
            c.disconnect()
        }
    }

    @Suppress("DEPRECATION")
    private fun geocoderSearch(context: Context, query: String): List<FoundPlace> {
        if (!Geocoder.isPresent()) return emptyList()
        return Geocoder(context).getFromLocationName(query, 6).orEmpty().map { a ->
            val name = (0..a.maxAddressLineIndex).joinToString(", ") { a.getAddressLine(it) }.ifBlank { a.featureName ?: query }
            FoundPlace(name, LatLon(a.latitude, a.longitude))
        }
    }

    @Suppress("DEPRECATION")
    private fun geocoder(context: Context, lat: Double, lon: Double): String? {
        if (!Geocoder.isPresent()) return null
        val a = Geocoder(context).getFromLocation(lat, lon, 1)?.firstOrNull() ?: return null
        val feature = a.featureName?.takeIf { it.isNotBlank() && !it.first().isDigit() }
        return feature ?: a.subLocality ?: a.locality
    }
}
