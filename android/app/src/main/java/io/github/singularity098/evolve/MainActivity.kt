package io.github.singularity098.evolve

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.HealthConnectClient
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.singularity098.evolve.ui.EvolveRoot
import io.github.singularity098.evolve.ui.Host
import io.github.singularity098.evolve.ui.UpdateCheck
import kotlinx.coroutines.launch

/**
 * Evolve's one activity: the Compose UI over the engine (which lives in
 * [EvolveApplication], so it outlasts the activity), plus what needs an
 * activity: permissions, the document pickers, and keeping the screen on.
 */
class MainActivity : ComponentActivity(), Host {
    private val store get() = (application as EvolveApplication).store

    /** What to run once location access is granted. */
    private var afterLocation: (() -> Unit)? = null
    private var gpxFor: String? = null
    private var importReplace = false

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        val then = afterLocation
        afterLocation = null
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            then?.invoke()
        } else {
            Toast.makeText(this, "GPS activities need location access", Toast.LENGTH_LONG).show()
        }
    }

    private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (_: Exception) {
        }
        store.updateSettings { it.copy(exportUri = uri.toString()) }
    }

    private val pickImport = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) store.import(uri, importReplace)
    }

    private val createGpx = registerForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri ->
        val id = gpxFor
        gpxFor = null
        if (uri != null && id != null) store.writeGpx(uri, id)
    }

    private val healthPermissions = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        store.sleep.answered()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        preferFastestRefreshRate()
        // The app's process can end while a file picker is up: what it was opened for comes back with it.
        gpxFor = savedInstanceState?.getString(STATE_GPX_FOR)
        importReplace = savedInstanceState?.getBoolean(STATE_IMPORT_REPLACE) == true
        // Opened again from the recent apps, it gets the intent it was first started with: a
        // reminder tapped yesterday mustn't start its activity again.
        val again = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !again) {
            Reminders.startKind(intent)?.let { store.pendingStart.value = it }
            if (SleepSync.asksForReasons(intent)) store.explainSleep.value = true
        }
        setContent {
            val session by store.session.collectAsStateWithLifecycle()
            val screenOn = session?.keepScreenOn == true
            LaunchedEffect(screenOn) {
                if (screenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            EvolveRoot(store, this)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_GPX_FOR, gpxFor)
        outState.putBoolean(STATE_IMPORT_REPLACE, importReplace)
    }

    // A reminder tapped while the app was open already.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Reminders.startKind(intent)?.let { store.pendingStart.value = it }
        if (SleepSync.asksForReasons(intent)) store.explainSleep.value = true
    }

    override fun onResume() {
        super.onResume()
        UpdateCheck.checkIfDue(this)
        store.sleep.sync()
        // A workout under way has its service (and GPS): it may not have
        // been allowed to start while the app was in the background.
        if (store.session.value != null) WorkoutService.start(this)
    }

    // ------------------------------------------------------------ Host

    override fun withLocation(steps: Boolean, then: () -> Unit) {
        val wanted = buildList {
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            // The pedometer (Android 10 on asks for it; before, it's granted with the app).
            if (steps && Build.VERSION.SDK_INT >= 29 &&
                checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED
            ) add(Manifest.permission.ACTIVITY_RECOGNITION)
        }
        if (wanted.isEmpty()) {
            then()
        } else {
            afterLocation = then
            locationPermission.launch(wanted.toTypedArray())
        }
    }

    override fun connectSleep() {
        store.scope.launch {
            try {
                if (store.sleep.status.value == SleepSync.Status.NEEDS_INSTALL) startActivity(SleepSync.installIntent())
                else healthPermissions.launch(store.sleep.permissions())
            } catch (_: Exception) {
                Toast.makeText(this@MainActivity, "Health Connect could not be opened", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun openHealthConnect() {
        try {
            startActivity(HealthConnectClient.getHealthConnectManageDataIntent(this))
        } catch (_: Exception) {
            Toast.makeText(this, "Health Connect could not be opened", Toast.LENGTH_LONG).show()
        }
    }

    override fun pickExportFolder() {
        try {
            pickFolder.launch(store.settings.exportUri.takeIf { it.isNotEmpty() }?.let(Uri::parse))
        } catch (_: Exception) {
            Toast.makeText(this, "The folder picker could not be shown", Toast.LENGTH_LONG).show()
        }
    }

    override fun pickImport(replace: Boolean) {
        importReplace = replace
        try {
            pickImport.launch(arrayOf("application/gzip", "application/x-gzip", "application/json", "text/plain", "application/octet-stream", "*/*"))
        } catch (_: Exception) {
            Toast.makeText(this, "The file picker could not be shown", Toast.LENGTH_LONG).show()
        }
    }

    override fun saveGpx(workoutId: String, name: String) {
        gpxFor = workoutId
        val safe = name.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifEmpty { "track" }
        try {
            createGpx.launch("$safe.gpx")
        } catch (_: Exception) {
            gpxFor = null
        }
    }

    /**
     * Phones with 90 or 120 Hz screens often give apps 60 Hz unless they
     * ask: ask for the fastest mode the display has at its current size.
     */
    @Suppress("DEPRECATION")
    private fun preferFastestRefreshRate() {
        val display: Display = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) display else windowManager.defaultDisplay)
            ?: return
        val current = display.mode
        val best = display.supportedModes
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .maxByOrNull { it.refreshRate } ?: return
        val lp = window.attributes
        lp.preferredDisplayModeId = best.modeId
        window.attributes = lp
    }

    private companion object {
        const val STATE_GPX_FOR = "gpx_for"
        const val STATE_IMPORT_REPLACE = "import_replace"
    }
}
