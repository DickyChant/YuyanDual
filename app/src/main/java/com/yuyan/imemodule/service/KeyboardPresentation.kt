package com.yuyan.imemodule.service

import android.app.Presentation
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.yuyan.imemodule.R
import com.yuyan.imemodule.keyboard.InputView
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.singleton.EnvironmentSingleton
import com.yuyan.imemodule.trackpad.TrackpadView

class KeyboardPresentation(
    ctx: Context,
    display: Display,
    private val service: ImeService,
    val isFullscreen: Boolean = EnvironmentSingleton.instance.forceFullOnSecondary
) : Presentation(ContextThemeWrapper(ctx, R.style.Theme_AppTheme), display) {
    lateinit var inputView: InputView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 在副屏创建时，先用副屏的 DisplayMetrics 刷新一次环境，避免首次构建读主屏尺寸导致裁切
        EnvironmentSingleton.instance.initDataWithDisplayMetrics(context.resources.displayMetrics)
        // 保持与上游可工作的副屏 Presentation 一致的窗口配置：避免在 setContentView 前触碰 insetsController
        window?.setFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        )
        window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)

        if (isFullscreen) {
            window?.setBackgroundDrawable(ColorDrawable(Color.BLACK))
            window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            window?.setGravity(Gravity.BOTTOM)

            val showMiniStrip = AppPrefs.getInstance().dualScreen.trackpadTopMiniStrip.getValue()
            if (showMiniStrip) {
                val root = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(Color.BLACK)
                }
                val miniStrip = TrackpadView(
                    context = context,
                    standalone = false,
                    miniStrip = true,
                    initialMode = TrackpadView.Mode.POINTER
                )
                root.addView(miniStrip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
                inputView = InputView(context, service, isSecondary = true)
                root.addView(inputView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                setContentView(root)
            } else {
                val root = FrameLayout(context).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(Color.BLACK)
                }
                inputView = InputView(context, service, isSecondary = true).apply {
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
                }
                root.addView(inputView)
                setContentView(root)
            }
        } else {
            // 非全屏模式：透明背景、仅底部键盘条；允许键盘上方区域继续触控副屏应用
            try {
                window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
            } catch (_: Throwable) {}
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
            window?.setGravity(Gravity.BOTTOM)

            val root = FrameLayout(context).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                setBackgroundColor(Color.TRANSPARENT)
            }
            inputView = InputView(context, service, isSecondary = true).apply {
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
            }
            root.addView(inputView)
            setContentView(root)
        }
    }

    fun updateDebugLabel(text: String) {
        // 调试覆盖层已隐藏
    }
}
