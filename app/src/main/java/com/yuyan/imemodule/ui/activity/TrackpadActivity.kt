package com.yuyan.imemodule.ui.activity

import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import com.yuyan.imemodule.trackpad.TrackpadView

/**
 * Standalone full-screen trackpad activity for dual-screen Android devices.
 * Allows using the current screen as a pointer/scroll trackpad for the opposite display
 * even when no text input field is focused.
 */
class TrackpadActivity : AppCompatActivity() {

    private lateinit var trackpadView: TrackpadView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            @Suppress("DEPRECATION")
            window.statusBarColor = Color.BLACK
            @Suppress("DEPRECATION")
            window.navigationBarColor = Color.BLACK
        }

        trackpadView = TrackpadView(
            context = this,
            standalone = true,
            miniStrip = false,
            initialMode = TrackpadView.Mode.POINTER
        ).apply {
            setBackgroundColor(Color.rgb(18, 18, 22))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            onStandaloneClose = { finish() }
        }
        setContentView(trackpadView)
    }

    override fun onResume() {
        super.onResume()
        trackpadView.refreshStatus()
    }
}
