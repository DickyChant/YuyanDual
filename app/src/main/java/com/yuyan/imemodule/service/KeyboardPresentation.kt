package com.yuyan.imemodule.service

import android.app.Presentation
import android.content.Context
import android.content.res.Resources
import android.view.ContextThemeWrapper
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.view.WindowCompat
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
        // 避免副屏窗口抢占焦点导致输入连接中断
        window?.setFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        )
        // 去除后面内容暗化
        window?.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        // 在副屏自身的 Window 上处理系统栏位，不修改主屏 IME 窗口
        window?.let { win ->
            WindowCompat.setDecorFitsSystemWindows(win, false)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                @Suppress("DEPRECATION")
                win.navigationBarColor = Color.TRANSPARENT
            } else {
                win.insetsController?.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                win.insetsController?.hide(WindowInsets.Type.navigationBars())
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                win.isNavigationBarContrastEnforced = false
            }
        }

        if (isFullscreen) {
            // 主屏激活+开关开启：全屏黑色覆盖，键盘底部对齐；可选利用上方空闲区域作为对屏快捷触控条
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
            // 非全屏模式：允许键盘区域外的触控穿透到副屏上的其他应用
            window?.setFlags(
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            )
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
        // debugOverlay?.text = text
    }
}