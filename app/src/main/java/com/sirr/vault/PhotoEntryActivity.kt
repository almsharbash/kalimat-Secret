package com.sirr.vault

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.ImageView
import androidx.activity.ComponentActivity

/**
 * A neutral image-viewer share target.
 *
 * Android does not let an app observe taps inside another gallery app.
 * The user shares a chosen image to this viewer; seven quick taps inside
 * this app then open the normal Sirr password screen.
 */
class PhotoEntryActivity : ComponentActivity() {
    private var tapCount = 0
    private var lastTapAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val imageUri: Uri? = if (intent.action == Intent.ACTION_SEND) {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        } else {
            intent.data
        }

        if (imageUri == null) {
            finish()
            return
        }

        val image = ImageView(this).apply {
            setBackgroundColor(Color.BLACK)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Photo"
            setImageURI(imageUri)
            isClickable = true
            isFocusable = true
            setOnClickListener { registerTap() }
        }

        setContentView(image)
        window.decorView.systemUiVisibility =
            (View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION)
    }

    private fun registerTap() {
        val now = SystemClock.elapsedRealtime()
        tapCount = if (lastTapAt != 0L && now - lastTapAt <= TAP_GAP_MS) {
            tapCount + 1
        } else {
            1
        }
        lastTapAt = now

        if (tapCount >= REQUIRED_TAPS) {
            tapCount = 0
            startActivity(
                Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(EXTRA_SECRET_ENTRY, true)
                }
            )
            finish()
        }
    }

    companion object {
        private const val REQUIRED_TAPS = 7
        private const val TAP_GAP_MS = 1_500L
        const val EXTRA_SECRET_ENTRY = "com.sirr.vault.SECRET_ENTRY"
    }
}
