package com.yuyan.imemodule.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.trackpad.TrackpadMotionEngine
import kotlin.math.hypot

/**
 * Optional, device-agnostic AccessibilityService providing two capabilities for dual-screen devices:
 *  1. Tracks the exact displayId of focused editable windows via [DualScreenFocusState] so
 *     [ImeService] never covers a lower/secondary-panel app with a fullscreen backdrop.
 *  2. Drives a lightweight virtual pointer + touch/drag/scroll gestures on any target display
 *     (typically the opposite display from the trackpad) using API 30+ display-targeted gestures.
 */
class DualScreenPointerService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val motionEngine = TrackpadMotionEngine()

    private var displayManager: DisplayManager? = null
    private var targetDisplayId: Int = Display.DEFAULT_DISPLAY
    private var targetWidth: Int = 1920
    private var targetHeight: Int = 1080

    private var overlayWindowManager: WindowManager? = null
    private var overlayView: PointerOverlayView? = null
    private var overlayDisplayId: Int = Display.INVALID_DISPLAY

    private var lastScrollDispatchMs: Long = 0L
    private var isDragLocked: Boolean = false
    private var dragStartX: Float = 0f
    private var dragStartY: Float = 0f

    private val autoHideRunnable = Runnable {
        overlayView?.setCursorVisible(false)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        DualScreenFocusState.isAccessibilityPointerActive = true
        displayManager = getSystemService(DisplayManager::class.java)
        selectTargetDisplay(Display.DEFAULT_DISPLAY)
        Log.i(TAG, "DualScreenPointerService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val type = event.eventType
        if (type == AccessibilityEvent.TYPE_VIEW_FOCUSED ||
            type == AccessibilityEvent.TYPE_VIEW_CLICKED ||
            type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        ) {
            val source = event.source
            val displayId = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    source?.window?.displayId ?: resolveFocusedDisplayFromWindows()
                } else {
                    Display.DEFAULT_DISPLAY
                }
            } catch (_: Throwable) {
                Display.INVALID_DISPLAY
            } finally {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    @Suppress("DEPRECATION")
                    try { source?.recycle() } catch (_: Throwable) {}
                }
            }
            if (displayId != Display.INVALID_DISPLAY) {
                DualScreenFocusState.reportFocusedDisplay(displayId)
            }
        }
    }

    private fun resolveFocusedDisplayFromWindows(): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return Display.DEFAULT_DISPLAY
        return try {
            val allWindows = windowsOnAllDisplays
            for (i in 0 until allWindows.size()) {
                val dispId = allWindows.keyAt(i)
                val list = allWindows.valueAt(i) ?: continue
                if (list.any { it.isFocused && it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }) {
                    return dispId
                }
            }
            Display.INVALID_DISPLAY
        } catch (_: Throwable) {
            Display.INVALID_DISPLAY
        }
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        removeOverlay()
        DualScreenFocusState.isAccessibilityPointerActive = false
        DualScreenFocusState.clear()
        if (instance === this) instance = null
        super.onDestroy()
    }

    /**
     * Picks the opposite active display relative to [trackpadDisplayId] (defaulting to
     * [Display.DEFAULT_DISPLAY] when the trackpad sits on a secondary screen).
     */
    fun ensureTargetOppositeTo(trackpadDisplayId: Int) {
        val dm = displayManager ?: getSystemService(DisplayManager::class.java)
        val displays = dm?.displays?.filter { it.state != Display.STATE_OFF } ?: return
        val opposite = displays.firstOrNull { it.displayId != trackpadDisplayId }
            ?: displays.firstOrNull { it.displayId == Display.DEFAULT_DISPLAY }
            ?: displays.firstOrNull()
            ?: return
        if (opposite.displayId != targetDisplayId || overlayView == null) {
            selectTargetDisplay(opposite.displayId)
        }
    }

    /**
     * Cycles target display across all active displays (handy on 2+ display setups).
     */
    fun cycleTargetDisplay(): Int {
        val dm = displayManager ?: getSystemService(DisplayManager::class.java)
        val displays = dm?.displays?.filter { it.state != Display.STATE_OFF } ?: return targetDisplayId
        if (displays.size <= 1) return targetDisplayId
        val idx = displays.indexOfFirst { it.displayId == targetDisplayId }
        val next = displays[(idx + 1) % displays.size]
        selectTargetDisplay(next.displayId)
        return next.displayId
    }

    fun getTargetDisplayId(): Int = targetDisplayId

    fun selectTargetDisplay(displayId: Int) {
        val dm = displayManager ?: getSystemService(DisplayManager::class.java)
        val display = dm?.getDisplay(displayId) ?: dm?.getDisplay(Display.DEFAULT_DISPLAY) ?: return
        val ctx = try {
            createDisplayContext(display)
        } catch (_: Throwable) {
            this
        }
        val metrics = ctx.resources.displayMetrics
        targetDisplayId = display.displayId
        targetWidth = metrics.widthPixels.coerceAtLeast(1)
        targetHeight = metrics.heightPixels.coerceAtLeast(1)
        motionEngine.resetPointer(targetWidth / 2f, targetHeight / 2f)
        mainHandler.post {
            attachOverlay(ctx, display.displayId)
        }
    }

    private fun attachOverlay(displayCtx: Context, displayId: Int) {
        if (overlayDisplayId == displayId && overlayView != null) {
            overlayView?.updatePosition(motionEngine.pointerX, motionEngine.pointerY)
            return
        }
        removeOverlay()
        try {
            val wm = displayCtx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val view = PointerOverlayView(displayCtx)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            wm.addView(view, params)
            overlayWindowManager = wm
            overlayView = view
            overlayDisplayId = displayId
            view.updatePosition(motionEngine.pointerX, motionEngine.pointerY)
            scheduleAutoHide()
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to attach pointer overlay on display $displayId", t)
        }
    }

    private fun removeOverlay() {
        mainHandler.removeCallbacks(autoHideRunnable)
        val wm = overlayWindowManager
        val v = overlayView
        if (wm != null && v != null) {
            try {
                wm.removeViewImmediate(v)
            } catch (_: Throwable) {}
        }
        overlayView = null
        overlayWindowManager = null
        overlayDisplayId = Display.INVALID_DISPLAY
    }

    private fun scheduleAutoHide() {
        mainHandler.removeCallbacks(autoHideRunnable)
        mainHandler.postDelayed(autoHideRunnable, AUTO_HIDE_MS)
    }

    fun movePointer(dx: Float, dy: Float, dtMs: Long) {
        val sens = AppPrefs.getInstance().dualScreen.trackpadPointerSensitivity.getValue()
        val (x, y) = motionEngine.applyPointerDelta(dx, dy, dtMs, sens, targetWidth, targetHeight)
        mainHandler.post {
            if (overlayView == null) {
                selectTargetDisplay(targetDisplayId)
            }
            overlayView?.setCursorVisible(true)
            overlayView?.setDragLocked(isDragLocked)
            overlayView?.updatePosition(x, y)
            scheduleAutoHide()
        }
    }

    fun tapAtPointer() {
        val x = motionEngine.pointerX
        val y = motionEngine.pointerY
        mainHandler.post {
            overlayView?.setCursorVisible(true)
            overlayView?.pulseClick()
            scheduleAutoHide()
        }
        dispatchPathGesture(Path().apply { moveTo(x, y) }, 45L)
    }

    fun longPressAtPointer() {
        val x = motionEngine.pointerX
        val y = motionEngine.pointerY
        mainHandler.post {
            overlayView?.setCursorVisible(true)
            overlayView?.pulseClick()
            scheduleAutoHide()
        }
        dispatchPathGesture(Path().apply { moveTo(x, y) }, 560L)
    }

    /**
     * Toggles drag-lock: first call anchors start point, moving pointer repositions cursor,
     * second call dispatches the full drag stroke from anchor to destination.
     */
    fun toggleDragLock(): Boolean {
        return if (!isDragLocked) {
            isDragLocked = true
            dragStartX = motionEngine.pointerX
            dragStartY = motionEngine.pointerY
            mainHandler.post {
                overlayView?.setCursorVisible(true)
                overlayView?.setDragLocked(true)
                scheduleAutoHide()
            }
            true
        } else {
            isDragLocked = false
            val endX = motionEngine.pointerX
            val endY = motionEngine.pointerY
            mainHandler.post {
                overlayView?.setDragLocked(false)
                overlayView?.pulseClick()
                scheduleAutoHide()
            }
            val dist = hypot((endX - dragStartX).toDouble(), (endY - dragStartY).toDouble())
            if (dist > 4.0) {
                val duration = (dist * 0.6).toLong().coerceIn(160L, 650L)
                val path = Path().apply {
                    moveTo(dragStartX, dragStartY)
                    lineTo(endX, endY)
                }
                dispatchPathGesture(path, duration)
            } else {
                tapAtPointer()
            }
            false
        }
    }

    fun isDragLocked(): Boolean = isDragLocked

    /**
     * Dispatches a two-finger scroll swipe centered at the current pointer position.
     * Throttled so continuous 2-finger dragging feels smooth without queueing stale gestures.
     */
    fun scrollAtPointer(dx: Float, dy: Float) {
        val now = System.currentTimeMillis()
        if (now - lastScrollDispatchMs < 130L) return
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (dist < 6f) return
        lastScrollDispatchMs = now

        val startX = motionEngine.pointerX
        val startY = motionEngine.pointerY
        val scale = 2.6f
        val endX = (startX + dx * scale).coerceIn(1f, (targetWidth - 2).coerceAtLeast(2).toFloat())
        val endY = (startY + dy * scale).coerceIn(1f, (targetHeight - 2).coerceAtLeast(2).toFloat())
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        mainHandler.post {
            overlayView?.setCursorVisible(true)
            scheduleAutoHide()
        }
        dispatchPathGesture(path, 110L)
    }

    fun sendGlobalBack() {
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private fun dispatchPathGesture(path: Path, durationMs: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        try {
            val builder = GestureDescription.Builder()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setDisplayId(targetDisplayId)
            }
            builder.addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            dispatchGesture(builder.build(), null, null)
        } catch (t: Throwable) {
            Log.e(TAG, "dispatchGesture failed on display $targetDisplayId", t)
        }
    }

    /**
     * Lightweight pointer arrow + click-pulse ring rendered on the target display.
     */
    private class PointerOverlayView(context: Context) : View(context) {
        private var cx: Float = -100f
        private var cy: Float = -100f
        private var cursorVisible: Boolean = true
        private var dragLocked: Boolean = false
        private var pulseRadius: Float = 0f

        private val density = context.resources.displayMetrics.density
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 18, 18, 22)
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * density
            strokeJoin = Paint.Join.ROUND
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(180, 74, 163, 255)
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * density
        }
        private val arrowPath = Path()

        fun updatePosition(x: Float, y: Float) {
            cx = x
            cy = y
            invalidate()
        }

        fun setCursorVisible(visible: Boolean) {
            if (cursorVisible != visible) {
                cursorVisible = visible
                invalidate()
            }
        }

        fun setDragLocked(locked: Boolean) {
            if (dragLocked != locked) {
                dragLocked = locked
                invalidate()
            }
        }

        fun pulseClick() {
            pulseRadius = 16f * density
            invalidate()
            postDelayed({
                pulseRadius = 0f
                invalidate()
            }, 140L)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (!cursorVisible) return

            if (pulseRadius > 0f || dragLocked) {
                val r = if (pulseRadius > 0f) pulseRadius else 12f * density
                ringPaint.color = if (dragLocked) Color.argb(220, 255, 167, 38) else Color.argb(190, 74, 163, 255)
                canvas.drawCircle(cx, cy, r, ringPaint)
            }

            // Crisp pointer arrow anchored at (cx, cy)
            val s = 18f * density
            arrowPath.reset()
            arrowPath.moveTo(cx, cy)
            arrowPath.lineTo(cx, cy + s)
            arrowPath.lineTo(cx + s * 0.28f, cy + s * 0.74f)
            arrowPath.lineTo(cx + s * 0.50f, cy + s * 1.05f)
            arrowPath.lineTo(cx + s * 0.64f, cy + s * 0.96f)
            arrowPath.lineTo(cx + s * 0.42f, cy + s * 0.66f)
            arrowPath.lineTo(cx + s * 0.76f, cy + s * 0.64f)
            arrowPath.close()

            fillPaint.color = if (dragLocked) Color.rgb(255, 213, 79) else Color.WHITE
            canvas.drawPath(arrowPath, fillPaint)
            canvas.drawPath(arrowPath, strokePaint)
        }
    }

    companion object {
        private const val TAG = "DualScreenPointer"
        private const val AUTO_HIDE_MS = 8_000L

        @Volatile
        var instance: DualScreenPointerService? = null
            private set

        val isRunning: Boolean
            get() = instance != null
    }
}
