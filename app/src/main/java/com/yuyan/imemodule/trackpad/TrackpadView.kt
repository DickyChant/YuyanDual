package com.yuyan.imemodule.trackpad

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.yuyan.imemodule.R
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.service.DualScreenPointerService
import com.yuyan.imemodule.utils.DevicesUtils
import kotlin.math.hypot

/**
 * Reusable dual-mode Trackpad view:
 *  - [Mode.CURSOR]: zero-permission 2D text cursor & selection pad inside the IME.
 *  - [Mode.POINTER]: opposite-display pointer / tap / drag / 2-finger scroll via [DualScreenPointerService].
 *
 * Works inside the IME ([com.yuyan.imemodule.keyboard.container.TrackpadContainer]),
 * standalone ([com.yuyan.imemodule.ui.activity.TrackpadActivity]), or as a compact
 * mini-strip above a fullscreen dual-screen keyboard.
 */
@SuppressLint("ViewConstructor")
class TrackpadView(
    context: Context,
    private val standalone: Boolean = false,
    private val miniStrip: Boolean = false,
    initialMode: Mode = if (standalone || miniStrip) Mode.POINTER else Mode.CURSOR
) : LinearLayout(context) {

    enum class Mode { CURSOR, POINTER }

    interface CursorCallbacks {
        fun onMoveCursor(keyCode: Int, selecting: Boolean)
        fun onSelectModeChanged(selecting: Boolean)
        fun onSelectAll()
        fun onCut()
        fun onCopy()
        fun onPaste()
        fun onMoveStart()
        fun onMoveEnd()
        fun onBackspace()
        fun onEnter()
        fun onCloseTrackpad()
    }

    var cursorCallbacks: CursorCallbacks? = null
    var onStandaloneClose: (() -> Unit)? = null

    private var currentMode: Mode = initialMode
    private var selectionActive: Boolean = false
    private val motionEngine = TrackpadMotionEngine()

    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * density + 0.5f).toInt()

    private lateinit var modeCursorBtn: TextView
    private lateinit var modePointerBtn: TextView
    private lateinit var statusHintView: TextView
    private lateinit var surfaceView: TouchPadSurface
    private lateinit var bottomBar: LinearLayout
    private lateinit var selectBtn: TextView
    private lateinit var dragBtn: TextView

    init {
        orientation = VERTICAL
        buildUi()
        applyMode(currentMode)
    }

    private fun buildUi() {
        val theme = ThemeManager.activeTheme
        val textColor = theme.keyTextColor
        val accentColor = theme.accentKeyBackgroundColor
        val keyBg = theme.keyBackgroundColor

        if (!miniStrip) {
            val header = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            }

            if (!standalone) {
                modeCursorBtn = makePillButton(context.getString(R.string.trackpad_mode_cursor), textColor, keyBg) {
                    applyMode(Mode.CURSOR)
                }
                modePointerBtn = makePillButton(context.getString(R.string.trackpad_mode_pointer), textColor, keyBg) {
                    applyMode(Mode.POINTER)
                }
                header.addView(modeCursorBtn, LayoutParams(0, dp(32f), 1f).apply { marginEnd = dp(4f) })
                header.addView(modePointerBtn, LayoutParams(0, dp(32f), 1f).apply { marginEnd = dp(6f) })
            }

            statusHintView = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTextColor(Color.argb(185, Color.red(textColor), Color.green(textColor), Color.blue(textColor)))
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                setOnClickListener {
                    if (currentMode == Mode.POINTER && !DualScreenPointerService.isRunning) {
                        openAccessibilitySettings()
                    }
                }
            }
            header.addView(statusHintView, LayoutParams(0, dp(32f), if (standalone) 1f else 1.2f))

            val closeLabel = if (standalone) "✕" else "⌨"
            val closeBtn = makePillButton(closeLabel, textColor, accentColor) {
                if (standalone) onStandaloneClose?.invoke() else cursorCallbacks?.onCloseTrackpad()
            }
            header.addView(closeBtn, LayoutParams(dp(44f), dp(32f)).apply { marginStart = dp(6f) })
            addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }

        // Main touch surface
        val surfaceContainer = FrameLayout(context).apply {
            val pad = dp(if (miniStrip) 4f else 6f)
            setPadding(pad, dp(2f), pad, dp(2f))
        }
        surfaceView = TouchPadSurface(context)
        surfaceContainer.addView(
            surfaceView,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        addView(surfaceContainer, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        if (!miniStrip) {
            bottomBar = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6f), dp(4f), dp(6f), dp(6f))
            }
            addView(bottomBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(42f)))
        }
    }

    private fun makePillButton(
        label: String,
        textColor: Int,
        bgColor: Int,
        onClick: () -> Unit
    ): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8f).toFloat()
                setColor(bgColor)
            }
            setOnClickListener {
                DevicesUtils.tryPlayKeyDown()
                DevicesUtils.tryVibrate(this)
                onClick()
            }
        }
    }

    fun applyMode(mode: Mode) {
        currentMode = if (standalone || miniStrip) Mode.POINTER else mode
        if (currentMode == Mode.POINTER) {
            ensurePointerDisplayTarget()
        }
        refreshHeaderAndBar()
    }

    fun refreshStatus() {
        refreshHeaderAndBar()
    }

    private fun ensurePointerDisplayTarget() {
        val svc = DualScreenPointerService.instance ?: return
        val myDisplayId = try {
            display?.displayId ?: context.display?.displayId ?: android.view.Display.DEFAULT_DISPLAY
        } catch (_: Throwable) {
            android.view.Display.DEFAULT_DISPLAY
        }
        svc.ensureTargetOppositeTo(myDisplayId)
    }

    private fun refreshHeaderAndBar() {
        val theme = ThemeManager.activeTheme
        val textColor = theme.keyTextColor
        val accentColor = theme.accentKeyBackgroundColor
        val keyBg = theme.keyBackgroundColor

        if (!miniStrip && !standalone && ::modeCursorBtn.isInitialized) {
            (modeCursorBtn.background as? GradientDrawable)?.setColor(
                if (currentMode == Mode.CURSOR) accentColor else keyBg
            )
            (modePointerBtn.background as? GradientDrawable)?.setColor(
                if (currentMode == Mode.POINTER) accentColor else keyBg
            )
        }

        if (!miniStrip && ::statusHintView.isInitialized) {
            statusHintView.text = when (currentMode) {
                Mode.CURSOR -> if (selectionActive) "选择中 · 滑动选词" else "单指移光标 · 双指选词"
                Mode.POINTER -> if (DualScreenPointerService.isRunning) {
                    "目标屏 #${DualScreenPointerService.instance?.getTargetDisplayId() ?: 0} · 双指滚动"
                } else {
                    "点击开启对屏指针权限"
                }
            }
        }

        if (!miniStrip && ::bottomBar.isInitialized) {
            bottomBar.removeAllViews()
            if (currentMode == Mode.CURSOR) {
                selectBtn = makePillButton("选择", textColor, if (selectionActive) accentColor else keyBg) {
                    selectionActive = !selectionActive
                    cursorCallbacks?.onSelectModeChanged(selectionActive)
                    refreshHeaderAndBar()
                }
                addActionBtn(selectBtn)
                addActionBtn(makePillButton("全选", textColor, keyBg) { cursorCallbacks?.onSelectAll() })
                addActionBtn(makePillButton("剪切", textColor, keyBg) { cursorCallbacks?.onCut() })
                addActionBtn(makePillButton("复制", textColor, keyBg) { cursorCallbacks?.onCopy() })
                addActionBtn(makePillButton("粘贴", textColor, keyBg) { cursorCallbacks?.onPaste() })
                addActionBtn(makePillButton("行首", textColor, keyBg) { cursorCallbacks?.onMoveStart() })
                addActionBtn(makePillButton("行尾", textColor, keyBg) { cursorCallbacks?.onMoveEnd() })
                addActionBtn(makePillButton("⌫", textColor, keyBg) { cursorCallbacks?.onBackspace() })
            } else {
                addActionBtn(makePillButton("点击", textColor, keyBg) {
                    requirePointerService()?.tapAtPointer()
                })
                val locked = DualScreenPointerService.instance?.isDragLocked() == true
                dragBtn = makePillButton(if (locked) "放下" else "拖拽", textColor, if (locked) accentColor else keyBg) {
                    val nowLocked = requirePointerService()?.toggleDragLock() ?: false
                    (dragBtn.background as? GradientDrawable)?.setColor(if (nowLocked) accentColor else keyBg)
                    dragBtn.text = if (nowLocked) "放下" else "拖拽"
                }
                addActionBtn(dragBtn)
                addActionBtn(makePillButton("长按", textColor, keyBg) {
                    requirePointerService()?.longPressAtPointer()
                })
                addActionBtn(makePillButton("返回", textColor, keyBg) {
                    requirePointerService()?.sendGlobalBack()
                })
                addActionBtn(makePillButton("切屏", textColor, keyBg) {
                    val newId = requirePointerService()?.cycleTargetDisplay()
                    if (newId != null) {
                        refreshHeaderAndBar()
                    }
                })
            }
        }
        surfaceView.invalidate()
    }

    private fun addActionBtn(view: View) {
        bottomBar.addView(view, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
            marginStart = dp(2f)
            marginEnd = dp(2f)
        })
    }

    private fun requirePointerService(): DualScreenPointerService? {
        val svc = DualScreenPointerService.instance
        if (svc == null) {
            Toast.makeText(context, R.string.trackpad_pointer_service_disabled, Toast.LENGTH_SHORT).show()
            openAccessibilitySettings()
            return null
        }
        ensurePointerDisplayTarget()
        return svc
    }

    private fun openAccessibilitySettings() {
        try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {}
    }

    private inner class TouchPadSurface(context: Context) : View(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        private var downX = 0f
        private var downY = 0f
        private var downTime = 0L
        private var lastX = 0f
        private var lastY = 0f
        private var lastTime = 0L
        private var maxPointers = 0
        private var moved = false
        private var twoFingerLastX = 0f
        private var twoFingerLastY = 0f

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(1f).toFloat()
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val theme = ThemeManager.activeTheme
            val bg = theme.keyBackgroundColor
            val fg = theme.keyTextColor
            bgPaint.color = Color.argb(200, Color.red(bg), Color.green(bg), Color.blue(bg))
            borderPaint.color = Color.argb(70, Color.red(fg), Color.green(fg), Color.blue(fg))
            dotPaint.color = Color.argb(45, Color.red(fg), Color.green(fg), Color.blue(fg))
            labelPaint.color = Color.argb(120, Color.red(fg), Color.green(fg), Color.blue(fg))

            val r = dp(12f).toFloat()
            canvas.drawRoundRect(1f, 1f, width - 1f, height - 1f, r, r, bgPaint)
            canvas.drawRoundRect(1f, 1f, width - 1f, height - 1f, r, r, borderPaint)

            // Subtle tactile dot matrix
            val spacing = dp(24f)
            val dotR = dp(1.2f).toFloat()
            var y = spacing
            while (y < height - spacing / 2) {
                var x = spacing
                while (x < width - spacing / 2) {
                    canvas.drawCircle(x.toFloat(), y.toFloat(), dotR, dotPaint)
                    x += spacing
                }
                y += spacing
            }

            if (miniStrip) {
                val hint = if (DualScreenPointerService.isRunning) {
                    "触控条 · 移动指针 / 单击 / 双指滚动"
                } else {
                    "点击开启对屏指针无障碍服务"
                }
                canvas.drawText(hint, width / 2f, height / 2f + dp(4f), labelPaint)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    downX = event.x
                    downY = event.y
                    downTime = event.eventTime
                    lastX = event.x
                    lastY = event.y
                    lastTime = event.eventTime
                    maxPointers = 1
                    moved = false
                    motionEngine.resetCursorAccumulator()
                    if (currentMode == Mode.POINTER) {
                        ensurePointerDisplayTarget()
                    }
                    return true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    maxPointers = maxOf(maxPointers, event.pointerCount)
                    if (event.pointerCount >= 2) {
                        twoFingerLastX = (event.getX(0) + event.getX(1)) / 2f
                        twoFingerLastY = (event.getY(0) + event.getY(1)) / 2f
                    }
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount >= 2) {
                        val cx = (event.getX(0) + event.getX(1)) / 2f
                        val cy = (event.getY(0) + event.getY(1)) / 2f
                        val dx = cx - twoFingerLastX
                        val dy = cy - twoFingerLastY
                        if (hypot(dx.toDouble(), dy.toDouble()) > 3.0) {
                            moved = true
                            twoFingerLastX = cx
                            twoFingerLastY = cy
                            if (currentMode == Mode.POINTER) {
                                DualScreenPointerService.instance?.scrollAtPointer(dx, dy)
                            } else {
                                // 2-finger drag in cursor mode selects text!
                                emitCursorDrag(dx, dy, forceSelect = true)
                            }
                        }
                    } else if (maxPointers == 1) {
                        val dx = event.x - lastX
                        val dy = event.y - lastY
                        val dt = (event.eventTime - lastTime).coerceAtLeast(4L)
                        if (!moved && hypot((event.x - downX).toDouble(), (event.y - downY).toDouble()) > touchSlop * 0.6f) {
                            moved = true
                        }
                        lastX = event.x
                        lastY = event.y
                        lastTime = event.eventTime
                        if (moved) {
                            if (currentMode == Mode.POINTER) {
                                DualScreenPointerService.instance?.movePointer(dx, dy, dt)
                            } else {
                                emitCursorDrag(dx, dy, forceSelect = selectionActive)
                            }
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val elapsed = event.eventTime - downTime
                    if (!moved && elapsed < 350L) {
                        if (currentMode == Mode.POINTER) {
                            val svc = requirePointerService()
                            if (svc != null) {
                                if (maxPointers >= 2) {
                                    svc.sendGlobalBack()
                                } else {
                                    svc.tapAtPointer()
                                }
                            }
                        } else if (maxPointers >= 2) {
                            selectionActive = !selectionActive
                            cursorCallbacks?.onSelectModeChanged(selectionActive)
                            refreshHeaderAndBar()
                        }
                    } else if (!moved && elapsed >= 450L && currentMode == Mode.POINTER && maxPointers == 1) {
                        requirePointerService()?.longPressAtPointer()
                    }
                    motionEngine.resetCursorAccumulator()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    motionEngine.resetCursorAccumulator()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        private fun emitCursorDrag(dx: Float, dy: Float, forceSelect: Boolean) {
            val cb = cursorCallbacks ?: return
            val stepX = dp(16f).toFloat()
            val stepY = dp(28f).toFloat()
            val ticks = motionEngine.accumulateCursorDrag(dx, dy, stepX, stepY)
            if (ticks.stepsX != 0) {
                val code = if (ticks.stepsX > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                repeat(kotlin.math.abs(ticks.stepsX)) {
                    cb.onMoveCursor(code, forceSelect)
                }
                DevicesUtils.tryVibrate(this)
            }
            if (ticks.stepsY != 0) {
                val code = if (ticks.stepsY > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                repeat(kotlin.math.abs(ticks.stepsY)) {
                    cb.onMoveCursor(code, forceSelect)
                }
                DevicesUtils.tryVibrate(this)
            }
        }
    }
}
