package io.github.singularity098.evolve.ui

import android.location.Location
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.singularity098.evolve.core.LatLon
import io.github.singularity098.evolve.core.TrackPoint
import io.github.singularity098.evolve.core.TrackStop
import io.github.singularity098.evolve.core.filledSeg
import io.github.singularity098.evolve.core.haversineMeters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * The map (MapLibre, OpenFreeMap's tiles) with the trail drawn on it, a
 * dot where the workout started and one where you are. With [follow] the
 * map keeps you in the middle; a drag stops that ([onUserMoved]) until
 * [recenter] changes. Without [here] (a saved workout) it fits the trail,
 * and fits it again whenever [recenter] changes.
 * [style] is the map's look (see [rememberMapStyle]); it can change any time.
 * For drawing a route: [stops] are marked with dots, [onTap] hears taps on
 * the map, [center] is where to start when there's nothing to show yet,
 * and with [autoFit] false the trail is fitted only when [recenter] changes.
 * A start filled in afterwards (the recording began late) is dashed, and
 * [stopped] marks where a trip stood still for a while.
 * With [marker], where you are is drawn as the activity (see [Marker]), turned or facing
 * the way it's going, and on foot walking while [moving].
 *
 * A long trail (a flight: thousands of fixes) is thinned to what can be seen, off the main
 * thread, and redrawn at most every second or so: redrawn whole on every fix it fell
 * behind, and the map stopped keeping up.
 */
@Composable
fun TrailMap(
    trail: List<TrackPoint>,
    here: Location?,
    modifier: Modifier = Modifier,
    follow: Boolean = false,
    interactive: Boolean = true,
    recenter: Int = 0,
    onUserMoved: () -> Unit = {},
    style: MapStyle = LightMap,
    stops: List<LatLon> = emptyList(),
    onTap: ((LatLon) -> Unit)? = null,
    center: LatLon? = null,
    autoFit: Boolean = true,
    stopped: List<TrackStop> = emptyList(),
    marker: Marker? = null,
    moving: Boolean = false,
) {
    val context = LocalContext.current
    val look = LocalLook.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { MapView(context).apply { onCreate(null) } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var loaded by remember { mutableStateOf<Style?>(null) }
    var placed by remember { mutableStateOf(false) }
    // The [recenter] a saved trail was last fitted for.
    var fitted by remember { mutableStateOf(if (autoFit) null else recenter) }
    val moved by rememberUpdatedState(onUserMoved)
    val tapped by rememberUpdatedState(onTap)
    val trailNow by rememberUpdatedState(trail)
    // Which way it's heading (degrees from north), kept when it stops; and east or west.
    var bearing by remember { mutableFloatStateOf(0f) }
    var west by remember { mutableStateOf(false) }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStart()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onResume()
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            if (!interactive) m.uiSettings.setAllGesturesEnabled(false)
            m.addOnMapClickListener { at ->
                tapped?.invoke(LatLon(at.latitude, at.longitude))
                tapped != null
            }
            m.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) moved()
            }
        }
    }

    // The map's look; a new one drops the old style's layers, so they're added again.
    LaunchedEffect(map, style, marker) {
        val m = map ?: return@LaunchedEffect
        loaded = null
        m.setStyle(Style.Builder().fromUri(style.base)) { st ->
            style.palette?.let { applyPalette(st, it) }
            st.addSource(GeoJsonSource("trail"))
            st.addSource(GeoJsonSource("start"))
            st.addSource(GeoJsonSource("here"))
            st.addSource(GeoJsonSource("stops"))
            st.addSource(GeoJsonSource("filled"))
            st.addSource(GeoJsonSource("stopped"))
            st.addImage(STOP_ICON, stopIcon(context.resources.displayMetrics.density))
            marker?.let {
                val paint = intArrayOf(look.paintA.toArgb(), look.paintB.toArgb(), look.paintC.toArgb())
                MapMarkers.addImages(st, it, context.resources.displayMetrics.density, paint)
            }
            // A filled-in start: dashed, under the trail, as a guess at the way.
            st.addLayer(
                LineLayer("filled-line", "filled").withProperties(
                    PropertyFactory.lineColor(if (style.dark) android.graphics.Color.rgb(198, 255, 0) else look.paintB.toArgb()),
                    PropertyFactory.lineWidth(4f),
                    PropertyFactory.lineOpacity(0.85f),
                    PropertyFactory.lineDasharray(arrayOf(1.2f, 1.8f)),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            )
            st.addLayer(
                LineLayer("trail-casing", "trail").withProperties(
                    // Dark map: a dark casing so the lime trail pops off the pale roads.
                    PropertyFactory.lineColor(
                        if (style.dark) android.graphics.Color.rgb(11, 20, 38) else android.graphics.Color.argb(160, 0, 0, 0)
                    ),
                    PropertyFactory.lineWidth(if (style.dark) 8.5f else 8f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            )
            st.addLayer(
                LineLayer("trail-line", "trail").withProperties(
                    // Electric lime on the dark map: nothing else there is that colour.
                    PropertyFactory.lineColor(if (style.dark) android.graphics.Color.rgb(198, 255, 0) else look.paintB.toArgb()),
                    PropertyFactory.lineWidth(5f),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                    PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                )
            )
            st.addLayer(
                CircleLayer("stop-dots", "stops").withProperties(
                    PropertyFactory.circleRadius(6f),
                    PropertyFactory.circleColor(look.paintA.toArgb()),
                    PropertyFactory.circleStrokeColor(android.graphics.Color.WHITE),
                    PropertyFactory.circleStrokeWidth(2f),
                )
            )
            st.addLayer(
                SymbolLayer("stopped-icons", "stopped").withProperties(
                    PropertyFactory.iconImage(STOP_ICON),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                )
            )
            st.addLayer(
                CircleLayer("start-dot", "start").withProperties(
                    PropertyFactory.circleRadius(7f),
                    PropertyFactory.circleColor(android.graphics.Color.rgb(95, 211, 154)),
                    PropertyFactory.circleStrokeColor(android.graphics.Color.WHITE),
                    PropertyFactory.circleStrokeWidth(2.5f),
                )
            )
            if (marker == null) {
                st.addLayer(
                    CircleLayer("here-dot", "here").withProperties(
                        PropertyFactory.circleRadius(8f),
                        PropertyFactory.circleColor(look.paintA.toArgb()),
                        PropertyFactory.circleStrokeColor(android.graphics.Color.WHITE),
                        PropertyFactory.circleStrokeWidth(3f),
                    )
                )
            } else {
                st.addLayer(
                    SymbolLayer(HERE_ICON, "here").withProperties(
                        PropertyFactory.iconImage(MapMarkers.image(marker, -1, west)),
                        PropertyFactory.iconRotate(if (marker.rotates) bearing else 0f),
                        PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
                        PropertyFactory.iconAllowOverlap(true),
                        PropertyFactory.iconIgnorePlacement(true),
                    )
                )
            }
            loaded = st
        }
    }

    // The trail, a line per segment (pauses break it); a filled-in start apart. Thinned and
    // turned into GeoJSON off the main thread; while one is drawn, newer trails wait and only
    // the latest is drawn next (never restarted, so a long trail is always drawn in the end).
    LaunchedEffect(loaded) {
        val st = loaded ?: return@LaunchedEffect
        snapshotFlow { trailNow }.conflate().collect { pts ->
            val (recorded, guessed) = withContext(Dispatchers.Default) { trailGeoJson(pts) }
            st.getSourceAs<GeoJsonSource>("trail")?.setGeoJson(recorded)
            st.getSourceAs<GeoJsonSource>("filled")?.setGeoJson(guessed)
            // Long trails: not every fix (the line grows by a few pixels at most).
            delay(if (pts.size > 2_000) 2_000 else if (pts.size > 300) 1_000 else 0)
        }
    }

    // The start, and a saved workout's whole trail in view (at once the first time, gliding after).
    LaunchedEffect(loaded, trail.firstOrNull(), stops, recenter) {
        val st = loaded ?: return@LaunchedEffect
        val start = trail.firstOrNull()?.let { LatLon(it.lat, it.lon) } ?: stops.firstOrNull()
        st.getSourceAs<GeoJsonSource>("start")?.setGeoJson(
            start?.let { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) }?.let { FeatureCollection.fromFeature(it) }
                ?: FeatureCollection.fromFeatures(emptyList())
        )
        if (here == null && (trail.isNotEmpty() || stops.isNotEmpty()) && fitted != recenter) {
            val first = fitted == null
            fitted = recenter
            placed = true
            val m = map ?: return@LaunchedEffect
            val distinct = joined(trail.map { LatLng(it.lat, it.lon) } + stops.map { LatLng(it.lat, it.lon) }).distinct()
            val update = if (distinct.size == 1) {
                CameraUpdateFactory.newCameraPosition(CameraPosition.Builder().target(distinct[0]).zoom(15.0).build())
            } else {
                val b = LatLngBounds.Builder()
                distinct.forEach { b.include(it) }
                CameraUpdateFactory.newLatLngBounds(b.build(), 80)
            }
            if (first) m.moveCamera(update) else m.animateCamera(update, 500)
        }
    }

    LaunchedEffect(loaded, stops) {
        val st = loaded ?: return@LaunchedEffect
        st.getSourceAs<GeoJsonSource>("stops")?.setGeoJson(
            FeatureCollection.fromFeatures(stops.map { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) })
        )
    }

    LaunchedEffect(loaded, stopped) {
        val st = loaded ?: return@LaunchedEffect
        st.getSourceAs<GeoJsonSource>("stopped")?.setGeoJson(
            FeatureCollection.fromFeatures(stopped.map { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) })
        )
    }

    // Nothing to show yet: start where asked.
    LaunchedEffect(map, center) {
        val m = map ?: return@LaunchedEffect
        val c = center ?: return@LaunchedEffect
        if (placed || trail.isNotEmpty() || here != null) return@LaunchedEffect
        placed = true
        m.cameraPosition = CameraPosition.Builder().target(LatLng(c.lat, c.lon)).zoom(11.0).build()
    }

    LaunchedEffect(loaded, here, follow, recenter) {
        val st = loaded ?: return@LaunchedEffect
        val h = here ?: return@LaunchedEffect
        st.getSourceAs<GeoJsonSource>("here")?.setGeoJson(Point.fromLngLat(h.longitude, h.latitude))
        if (marker != null) {
            headingOf(h, trailNow)?.let { b ->
                bearing = b
                // East or west, with some give near due north or south so it doesn't flicker.
                if (b in 190f..350f) west = true else if (b in 10f..170f) west = false
            }
            (st.getLayer(HERE_ICON) as? SymbolLayer)?.setProperties(PropertyFactory.iconRotate(if (marker.rotates) bearing else 0f))
        }
        val m = map ?: return@LaunchedEffect
        if (!placed) {
            placed = true
            m.cameraPosition = CameraPosition.Builder().target(LatLng(h.latitude, h.longitude)).zoom(15.5).build()
        } else if (follow) {
            m.animateCamera(CameraUpdateFactory.newLatLng(LatLng(h.latitude, h.longitude)), 600)
        }
    }

    // The marker's pose: a stride's poses in turn while moving on foot, else standing.
    LaunchedEffect(loaded, marker, moving, west) {
        val st = loaded ?: return@LaunchedEffect
        val m = marker ?: return@LaunchedEffect
        val layer = st.getLayer(HERE_ICON) as? SymbolLayer ?: return@LaunchedEffect
        if (!m.animated || !moving) {
            layer.setProperties(PropertyFactory.iconImage(MapMarkers.image(m, -1, west)))
            return@LaunchedEffect
        }
        var f = 0
        while (true) {
            layer.setProperties(PropertyFactory.iconImage(MapMarkers.image(m, f, west)))
            f = (f + 1) % MapMarkers.FRAMES
            delay(m.periodMs / MapMarkers.FRAMES)
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

private const val HERE_ICON = "here-icon"

/**
 * Which way it's heading, in degrees from north: the GPS's own bearing while it moves,
 * else from the trail's last few metres; null if neither says.
 */
private fun headingOf(h: Location, trail: List<TrackPoint>): Float? {
    if (h.hasBearing() && h.hasSpeed() && h.speed >= 1f) return h.bearing
    val last = trail.lastOrNull() ?: return null
    val from = trail.asReversed().firstOrNull {
        it.seg == last.seg && haversineMeters(it.lat, it.lon, last.lat, last.lon) >= 8.0
    } ?: return null
    val out = FloatArray(2)
    Location.distanceBetween(from.lat, from.lon, last.lat, last.lon, out)
    return (out[1] + 360f) % 360f
}

/**
 * The trail as GeoJSON, a line per segment: the recorded ones, and a filled-in start apart.
 * Each is thinned (Douglas-Peucker) to within a couple of metres of the way it went: no
 * difference to see, but a straight flight of thousands of fixes becomes a handful.
 */
private fun trailGeoJson(trail: List<TrackPoint>): Pair<String, String> {
    val filled = filledSeg()
    val lons = joinedLons(trail.map { it.lon })
    val segs = trail.mapIndexed { i, p -> if (p.lon == lons[i]) p else p.copy(lon = lons[i]) }.groupBy { it.seg }.filter { it.value.size >= 2 }
    fun lines(keep: (UInt) -> Boolean) = FeatureCollection.fromFeatures(
        segs.filterKeys(keep).values.map { seg ->
            Feature.fromGeometry(LineString.fromLngLats(simplify(seg, 2.0).map { Point.fromLngLat(it.lon, it.lat) }))
        }
    ).toJson()
    return lines { it != filled } to lines { it == filled }
}

/**
 * Longitudes that carry on past 180° (181°, not -179°) where the way crosses the date line: a line
 * or a box from one to the other then goes the short way, not round the world.
 */
private fun joinedLons(lons: List<Double>): List<Double> {
    var turn = 0.0
    return lons.mapIndexed { i, lon ->
        if (i > 0) {
            val step = lon - lons[i - 1]
            if (step > 180) turn -= 360 else if (step < -180) turn += 360
        }
        lon + turn
    }
}

private fun joined(points: List<LatLng>): List<LatLng> {
    val lons = joinedLons(points.map { it.longitude })
    return points.mapIndexed { i, p -> LatLng(p.latitude, lons[i]) }
}

/** Douglas-Peucker, without recursion (a trail can have tens of thousands of points). */
private fun simplify(pts: List<TrackPoint>, toleranceM: Double): List<TrackPoint> {
    if (pts.size <= 2) return pts
    // Metres on a flat local map: plenty for a few metres' tolerance.
    val lat0 = Math.toRadians(pts[0].lat)
    val mx = 111_320.0 * kotlin.math.cos(lat0)
    val my = 110_540.0
    val xs = DoubleArray(pts.size) { pts[it].lon * mx }
    val ys = DoubleArray(pts.size) { pts[it].lat * my }
    val keep = BooleanArray(pts.size)
    keep[0] = true
    keep[pts.size - 1] = true
    val stack = ArrayDeque<Pair<Int, Int>>()
    stack.addLast(0 to pts.size - 1)
    val tol2 = toleranceM * toleranceM
    while (stack.isNotEmpty()) {
        val (a, b) = stack.removeLast()
        if (b - a < 2) continue
        val dx = xs[b] - xs[a]
        val dy = ys[b] - ys[a]
        val len2 = dx * dx + dy * dy
        var worst = -1.0
        var at = -1
        for (i in a + 1 until b) {
            val px = xs[i] - xs[a]
            val py = ys[i] - ys[a]
            val d2 = if (len2 == 0.0) px * px + py * py else {
                val t = ((px * dx + py * dy) / len2).coerceIn(0.0, 1.0)
                val ex = px - t * dx
                val ey = py - t * dy
                ex * ex + ey * ey
            }
            if (d2 > worst) {
                worst = d2
                at = i
            }
        }
        if (worst > tol2) {
            keep[at] = true
            stack.addLast(a to at)
            stack.addLast(at to b)
        }
    }
    return pts.filterIndexed { i, _ -> keep[i] }
}

private const val STOP_ICON = "stop-icon"

/** Where a trip stood still: an amber disc with a white ring and pause bars. */
private fun stopIcon(density: Float): android.graphics.Bitmap {
    val size = (26 * density).toInt()
    val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    val r = size / 2f
    paint.color = android.graphics.Color.WHITE
    c.drawCircle(r, r, r, paint)
    paint.color = android.graphics.Color.rgb(255, 167, 38)
    c.drawCircle(r, r, r - 2.5f * density, paint)
    paint.color = android.graphics.Color.WHITE
    val barW = 2.6f * density
    val barH = 9f * density
    val gap = 2.4f * density
    c.drawRoundRect(r - gap - barW, r - barH / 2, r - gap, r + barH / 2, barW / 2, barW / 2, paint)
    c.drawRoundRect(r + gap, r - barH / 2, r + gap + barW, r + barH / 2, barW / 2, barW / 2, paint)
    return bmp
}
