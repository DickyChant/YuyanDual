package com.yuyan.imemodule.service

import android.os.SystemClock
import android.view.Display

/**
 * Shared state bridge updated by the optional [DualScreenPointerService] (AccessibilityService)
 * so [ImeService] knows which display owns the currently focused editable field even on Android
 * ROMs that route IME windows to [Display.DEFAULT_DISPLAY].
 */
object DualScreenFocusState {
    private const val STALE_MS = 15_000L

    @Volatile
    private var lastFocusedDisplayId: Int = Display.INVALID_DISPLAY

    @Volatile
    private var lastUpdatedElapsedMs: Long = 0L

    @Volatile
    var isAccessibilityPointerActive: Boolean = false

    fun reportFocusedDisplay(displayId: Int) {
        if (displayId != Display.INVALID_DISPLAY) {
            lastFocusedDisplayId = displayId
            lastUpdatedElapsedMs = SystemClock.elapsedRealtime()
        }
    }

    fun getRecentFocusedDisplayId(): Int? {
        val id = lastFocusedDisplayId
        if (id == Display.INVALID_DISPLAY) return null
        val age = SystemClock.elapsedRealtime() - lastUpdatedElapsedMs
        return if (age <= STALE_MS) id else null
    }

    fun clear() {
        lastFocusedDisplayId = Display.INVALID_DISPLAY
        lastUpdatedElapsedMs = 0L
    }
}
