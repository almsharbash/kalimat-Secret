package com.sirr.vault

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity

/**
 * Transparent touch surface. The widget launch counts as tap one; six further
 * quick taps anywhere on the transparent surface complete the seven-tap code.
 */
class TapGateActivity : ComponentActivity() {
    private var taps = 1
    private var lastTapAt = 0L
    private var anchorX: Float? = null
    private var anchorY: Float? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
        window.attributes = window.attributes.apply {
            width = WindowManager.LayoutParams.MATCH_PARENT
            height = WindowManager.LayoutParams.MATCH_PARENT
            dimAmount = 0f
        }
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION

        val initialTap = intent.getBooleanExtra(EXTRA_INITIAL_TAP, false)
        taps = if (initialTap) 1 else 0
        lastTapAt = SystemClock.elapsedRealtime()

        val touchSurface = View(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_UP) registerTap(event.x, event.y)
                true
            }
        }
        setContentView(touchSurface)
    }

    private fun registerTap(x: Float, y: Float) {
        val now = SystemClock.elapsedRealtime()
        val ax = anchorX
        val ay = anchorY
        val movedTooFar = ax != null && ay != null &&
            kotlin.math.hypot((x - ax).toDouble(), (y - ay).toDouble()) > touchRadiusPx()
        if (now - lastTapAt > TAP_GAP_MS || movedTooFar) {
            taps = 1
            anchorX = x
            anchorY = y
        } else {
            if (anchorX == null || anchorY == null) {
                anchorX = x
                anchorY = y
            }
            taps++
        }
        lastTapAt = now

        if (taps >= REQUIRED_TAPS) {
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
            )
            finish()
        }
    }

    override fun onBackPressed() {
        finish()
    }

    private fun touchRadiusPx(): Float =
        48f * resources.displayMetrics.density

    companion object {
        const val EXTRA_INITIAL_TAP = "com.sirr.vault.INITIAL_TAP"
        private const val REQUIRED_TAPS = 7
        private const val TAP_GAP_MS = 1_500L
    }
}
