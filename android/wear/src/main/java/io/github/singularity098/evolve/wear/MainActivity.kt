package io.github.singularity098.evolve.wear

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.singularity098.evolve.wire.WatchState

/** Only for setting up, and to see that it works: it's never needed for an activity. */
class MainActivity : Activity() {
    private lateinit var text: TextView
    private lateinit var allow: Button
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (28 * resources.displayMetrics.density).toInt()
        text = TextView(this).apply { gravity = Gravity.CENTER }
        allow = Button(this).apply {
            text = "Allow"
            setOnClickListener { missing()?.let { requestPermissions(arrayOf(it), 1) } }
        }
        setContentView(
            ScrollView(this).apply {
                isFillViewport = true
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        setPadding(pad, pad, pad, pad)
                        addView(text)
                        addView(allow)
                    },
                )
            },
        )
    }

    override fun onResume() {
        super.onResume()
        handler.post(show)
    }

    override fun onPause() {
        handler.removeCallbacks(show)
        super.onPause()
    }

    /** The next permission to ask for: they're asked one at a time, the one for the background last. */
    private fun missing(): String? = buildList {
        add(Manifest.permission.BODY_SENSORS)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.BODY_SENSORS_BACKGROUND)
    }.firstOrNull { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    private val show = object : Runnable {
        override fun run() {
            val missing = missing()
            allow.visibility = if (missing == null) View.GONE else View.VISIBLE
            val service = HeartService.running
            text.text = when {
                missing == Manifest.permission.BODY_SENSORS -> "Evolve needs to be allowed the heart rate."
                missing != null -> "Now allow it all the time: activities are started on the phone, with this app closed."
                service == null -> "Ready.\n\nStart an activity in Evolve on your phone and the heart rate goes there by itself."
                service.state == WatchState.NO_SENSOR -> "No heart rate sensor found."
                else -> "${service.bpm ?: "–"} bpm\n\nGoing to your phone."
            }
            handler.postDelayed(this, 1000)
        }
    }
}
