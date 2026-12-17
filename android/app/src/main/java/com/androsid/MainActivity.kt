package com.androsid

import android.Manifest
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    companion object {
        private val REQUIRED = mapOf(
            Manifest.permission.CAMERA to R.string.missing_camera,
            Manifest.permission.ACCESS_FINE_LOCATION to R.string.missing_gps,
        )
    }

    private val requestPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refresh() }

    private lateinit var bubble: TableLayout
    private lateinit var logo: LogoView
    private lateinit var pulse: ValueAnimator

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        bubble = findViewById(R.id.bubble)
        logo = findViewById(R.id.logo)
        pulse = ValueAnimator.ofArgb(getColor(R.color.dot_idle), getColor(R.color.dot_ok)).apply {
            duration = 900
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { logo.color = it.animatedValue as Int }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                AndrosidService.status.collect { if (missing().isEmpty()) render(it) }
            }
        }

        if (savedInstanceState == null && missing().isNotEmpty()) {
            requestPermissions.launch(
                REQUIRED.keys.toTypedArray() + Manifest.permission.ACCESS_COARSE_LOCATION
            )
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onDestroy() {
        pulse.cancel()
        if (isFinishing) {
            stopService(Intent(this, AndrosidService::class.java))
        }
        super.onDestroy()
    }

    private fun refresh() {
        val missing = missing()
        if (missing.isNotEmpty()) {
            show(R.color.dot_pending) { missing.forEach { line(it, current = true) } }
            return
        }
        ContextCompat.startForegroundService(this, Intent(this, AndrosidService::class.java))
        render(AndrosidService.status.value)
    }

    private fun missing() = REQUIRED.filterKeys {
        ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
    }.values.map(::getString)

    private fun render(status: Status) = when (status) {
        is Status.Setup -> show(null) {
            status.steps.forEachIndexed { i, step -> line(step, current = i == status.steps.lastIndex) }
        }
        is Status.Running -> show(R.color.dot_ok) {
            status.fields.forEach { (key, value) -> row(key, value.ifEmpty { getString(R.string.empty_value) }) }
        }
        is Status.Failed -> show(R.color.dot_failed) { line(status.reason, current = true) }
    }

    // A null color pulses the dots
    private fun show(color: Int?, content: () -> Unit) {
        if (color == null) {
            if (!pulse.isStarted) pulse.start()
        } else {
            pulse.cancel()
            logo.color = getColor(color)
        }
        bubble.removeAllViews()
        content()
        bubble.isVisible = bubble.childCount > 0
    }

    private fun line(value: String, current: Boolean) {
        bubble.addView(text(value, if (current) R.style.Bubble_Strong else R.style.Bubble))
    }

    private fun row(label: String, value: String) {
        bubble.addView(TableRow(this).apply {
            addView(text(label, R.style.Bubble_Label))
            addView(text(value, R.style.Bubble_Strong))
        })
    }

    private fun text(value: String, style: Int) = TextView(this, null, 0, style).apply { text = value }
}
