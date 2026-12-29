package com.yuyan.imemodule.service

import android.app.Presentation
import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.util.Log
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.yuyan.imemodule.keyboard.InputView
import com.yuyan.imemodule.manager.InputModeSwitcherManager
import com.yuyan.imemodule.keyboard.container.ClipBoardContainer
import com.yuyan.imemodule.prefs.behavior.SkbMenuMode
import com.yuyan.imemodule.singleton.EnvironmentSingleton
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.keyboard.KeyboardManager
import com.yuyan.imemodule.service.DecodingInfo
import com.yuyan.imemodule.data.emojicon.YuyanEmojiCompat
import android.view.inputmethod.EditorInfo
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.data.theme.ThemeManager.removeOnChangedListener
import com.yuyan.imemodule.view.preference.ManagedPreference
import com.yuyan.imemodule.utils.StringUtils
import android.app.Activity
import com.yuyan.imemodule.keyboard.container.CandidatesContainer
import android.view.inputmethod.InputConnection
import splitties.bitflags.hasFlag
import android.hardware.display.DisplayManager
import android.view.Display
import com.yuyan.imemodule.keyboard.container.T9TextContainer
import com.yuyan.imemodule.keyboard.container.HandwritingContainer
import com.yuyan.imemodule.keyboard.TextKeyboard
import android.content.res.Configuration
import kotlinx.coroutines.*
import com.yuyan.imemodule.utils.KeyboardLoaderUtil
import com.yuyan.imemodule.data.theme.ThemeManager.OnThemeChangeListener
import com.yuyan.imemodule.prefs.AppPrefs.Companion.getInstance
import android.widget.TextView
import android.util.TypedValue
import android.graphics.Color
import android.view.Gravity
import android.view.ContextThemeWrapper
import android.content.Context
import com.yuyan.imemodule.R

class ImeService : InputMethodService() {
    private var isWindowShown = false // 键盘窗口是否已显示
    private lateinit var mInputView: InputView
    private var secondaryPresentation: KeyboardPresentation? = null
    private var secondaryInputView: InputView? = null
    private var placeholderView: View? = null
    private var displayManager: DisplayManager? = null
    private val logTag = "YuyanImeDual"
    // 调试覆盖层已隐藏
    private var debugOverlayPrimary: TextView? = null
    private var debugContextInfo: String = ""

    private var lastDisplayState: EnvironmentSingleton.DisplayState? = null
    private var lastAppliedMetricsKey: String? = null
    private var mInputViewDisplayKey: String? = null
    private var lastSecondaryError: String = "none"

    /** 副屏 [InputView] 构造时会抢占 [KeyboardManager]；仅在从副屏回到主屏时做一次 [rebindPrimaryKeyboardManager]，避免每次 [onStartInputView] 都 clear+重绑导致上屏/Rime 状态被清空。 */
    private var keyboardManagerBoundToSecondary = false

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {
            val secId = secondaryPresentation?.display?.displayId
            if (secId != null && secId == displayId) {
                dismissSecondary()
            }
        }
        override fun onDisplayChanged(displayId: Int) {
            val secPres = secondaryPresentation ?: return
            val secId = secPres.display?.displayId
            if (secId != null && secId == displayId && secPres.isShowing) {
                val dmSec = try {
                    createDisplayContext(secPres.display).resources.displayMetrics
                } catch (_: Throwable) {
                    secPres.context.resources.displayMetrics
                }
                val newState = inferSecondaryDisplayState(dmSec, secPres.isFullscreen)
                val metricsKey = "${newState.name}:${dmSec.widthPixels}x${dmSec.heightPixels}@${dmSec.densityDpi}"
                if (metricsKey != lastAppliedMetricsKey) {
                    EnvironmentSingleton.instance.currentDisplayState = newState
                    EnvironmentSingleton.instance.initDataWithDisplayMetrics(dmSec)
                    lastDisplayState = newState
                    lastAppliedMetricsKey = metricsKey
                    try {
                        KeyboardManager.instance.forceRelayoutByToggle()
                    } catch (t: Throwable) {
                        Log.e(logTag, "onDisplayChanged: forceRelayoutByToggle failed", t)
                    }
                }
            }
        }
    }
    private val onThemeChangeListener = OnThemeChangeListener { _: Theme? -> if (getActiveInputView() != null) getActiveInputView()!!.updateTheme() }
    private val clipboardUpdateContent = getInstance().internal.clipboardUpdateContent
    private val clipboardUpdateContentListener = ManagedPreference.OnChangeListener<String> { _, value ->
        if(getInstance().clipboard.clipboardSuggestion.getValue()){
            if(value.isNotBlank()) {
                val activeView = getActiveInputView()
                if (activeView != null && activeView.isShown) {
                    if(KeyboardManager.instance.currentContainer is ClipBoardContainer
                        && (KeyboardManager.instance.currentContainer as ClipBoardContainer).getMenuMode() == SkbMenuMode.ClipBoard ){
                        (KeyboardManager.instance.currentContainer as ClipBoardContainer).showClipBoardView(SkbMenuMode.ClipBoard)
                    } else {
                        activeView.showSymbols(arrayOf(value))
                    }
                }
            }
        }
    }

    private fun buildDebugOverlay(context: Context): TextView {
        // 调试覆盖层已隐藏
        val tv = TextView(context)
        tv.apply {
            text = ""
            // setTextColor(Color.argb(255, 255, 0, 0))
            // setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            // gravity = Gravity.CENTER
            // isClickable = false
            // isFocusable = false
            // isFocusableInTouchMode = false
            // importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            // alpha = 1f
            // elevation = 100f
            // layoutParams = FrameLayout.LayoutParams(
            //     ViewGroup.LayoutParams.MATCH_PARENT,
            //     ViewGroup.LayoutParams.MATCH_PARENT,
            //     Gravity.CENTER
            // )
        }
        return tv
    }

    override fun onCreateInputView(): View {
        placeholderView = View(this).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
        }
        return placeholderView!!
    }

    override fun setInputView(view: View) {
        // 包装原主屏输入视图，加入调试 overlay
        val container = FrameLayout(this)
        container.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        if (view is InputView) {
            mInputView = view
            // 修复：避免重复添加已有父视图导致崩溃
            (view.parent as? ViewGroup)?.removeView(view)
            container.addView(view)
            // 调试覆盖层已隐藏
            // val overlay = buildDebugOverlay(view.context)
            // debugOverlayPrimary = overlay
            // container.addView(overlay)
            super.setInputView(container)
        } else {
            super.setInputView(view)
        }
    }

    private fun getActiveInputView(): InputView? = secondaryInputView ?: if (::mInputView.isInitialized) mInputView else null

    /**
     * 副屏 [InputView] 构造时会调用 [KeyboardManager.setData]，把单例绑到副屏根视图。
     * 回到主屏时必须重新绑定到主屏 [mInputView]，并清掉仍引用副屏实例的缓存容器，否则按键无响应。
     */
    private fun rebindPrimaryKeyboardManager() {
        if (!::mInputView.isInitialized) return
        mInputView.attachPopupComponent()
        KeyboardManager.instance.setData(
            mInputView.mSkbRoot.findViewById(R.id.skb_input_keyboard_view),
            mInputView
        )
        try {
            KeyboardManager.instance.clearKeyboard()
            KeyboardManager.instance.switchKeyboard(InputModeSwitcherManager.skbLayout)
        } catch (t: Throwable) {
            Log.e(logTag, "rebindPrimaryKeyboardManager: refresh layout failed", t)
        }
    }

    /**
     * Find an opposite active display distinct from [currentWindowDisplayId].
     * Checks DISPLAY_CATEGORY_PRESENTATION first (matching upstream working behavior),
     * then falls back to all active displays without hardcoding which displayId is primary.
     */
    private fun findSecondaryDisplay(currentWindowDisplayId: Int?): Display? {
        val dm = displayManager ?: getSystemService(DisplayManager::class.java) ?: return null
        val presentationDisplays = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        // First: presentation display distinct from current IME window display
        presentationDisplays?.firstOrNull { d ->
            d.state != Display.STATE_OFF &&
                (currentWindowDisplayId == null || d.displayId != currentWindowDisplayId)
        }?.let { return it }
        // Fallback: any active display distinct from current IME window display
        dm.displays?.firstOrNull { d ->
            d.state != Display.STATE_OFF &&
                (currentWindowDisplayId == null || d.displayId != currentWindowDisplayId)
        }?.let { return it }
        // Final fallback matching upstream d0a2dc8 if currentWindowDisplayId was ambiguous
        return presentationDisplays?.firstOrNull { it.state != Display.STATE_OFF }
    }

    private fun inferSecondaryDisplayState(dm: android.util.DisplayMetrics, forceFull: Boolean): EnvironmentSingleton.DisplayState {
        return when {
            forceFull || dm.widthPixels >= 1920 -> EnvironmentSingleton.DisplayState.SecondaryFullscreen
            dm.widthPixels > dm.heightPixels -> EnvironmentSingleton.DisplayState.SecondaryLandscape
            else -> EnvironmentSingleton.DisplayState.SecondaryPortrait
        }
    }

    @Synchronized
    private fun tryShowSecondary(
        second: Display,
        forceFull: Boolean,
        editorInfo: EditorInfo,
        restarting: Boolean
    ): Boolean {
        // 若已经在同一副屏且全屏模式一致，直接复用现有 Presentation，避免闪烁和状态丢失
        val existing = secondaryPresentation
        val alreadyShowingSame = existing != null &&
            existing.isShowing &&
            existing.display?.displayId == second.displayId &&
            existing.isFullscreen == forceFull
        if (alreadyShowingSame) {
            try {
                val secView = secondaryInputView ?: existing.inputView
                secondaryInputView = secView
                secView.attachPopupComponent()
                KeyboardManager.instance.setData(
                    secView.mSkbRoot.findViewById(R.id.skb_input_keyboard_view),
                    secView
                )
                secView.onStartInputView(editorInfo, restarting)
                return true
            } catch (t: Throwable) {
                Log.e(logTag, "tryShowSecondary: refresh existing failed, will recreate", t)
                dismissSecondary()
            }
        } else if (existing != null) {
            dismissSecondary()
        }

        val ctx = createDisplayContext(second)
        secondaryPresentation = KeyboardPresentation(ctx, second, this, isFullscreen = forceFull)
        try {
            secondaryPresentation!!.show()
            secondaryInputView = secondaryPresentation!!.inputView
            secondaryInputView!!.attachPopupComponent()
            secondaryInputView!!.onStartInputView(editorInfo, restarting)
            lastSecondaryError = "none"
            return true
        } catch (t: Throwable) {
            lastSecondaryError = "${t.javaClass.simpleName}: ${t.message}"
            Log.e(logTag, "tryShowSecondary: failed on display ${second.displayId}", t)
            secondaryPresentation = null
            secondaryInputView = null
            return false
        }
    }

    private fun dismissSecondary() {
        // Log.d(logTag, "dismissSecondary") // 调试标签已隐藏
        secondaryInputView = null
        try { secondaryPresentation?.dismiss() } catch (t: Throwable) { Log.e(logTag, "dismissSecondary error", t) }
        secondaryPresentation = null
    }

    override fun onEvaluateFullscreenMode(): Boolean {
        // Never cover landscape or compact secondary-panel apps with Android's fullscreen ExtractEditText UI
        return false
    }

    override fun onEvaluateInputViewShown(): Boolean {
        val superResult = super.onEvaluateInputViewShown()
        return if (getInstance().dualScreen.dualAlwaysShowSoftKeyboard.getValue()) true else superResult
    }

    private fun refreshDebugLabel() {
        val state = EnvironmentSingleton.instance.currentDisplayState
        val label = when (state) {
            EnvironmentSingleton.DisplayState.SecondaryFullscreen -> "全屏"
            EnvironmentSingleton.DisplayState.SecondaryLandscape -> "副屏横屏"
            EnvironmentSingleton.DisplayState.SecondaryPortrait -> "副屏竖屏"
            EnvironmentSingleton.DisplayState.LowerPanelCompact -> "副屏紧凑"
            EnvironmentSingleton.DisplayState.PrimaryPortrait -> "主屏竖屏"
        }
        val info = buildString {
            append(label)
            if (debugContextInfo.isNotEmpty()) {
                append('\n')
                append(debugContextInfo)
            }
        }
        if (secondaryPresentation != null && state == EnvironmentSingleton.DisplayState.SecondaryFullscreen) {
            val dmSec = secondaryPresentation?.context?.resources?.displayMetrics
            // Log.d(logTag, "refreshDebugLabel secondary(full) label=$label secMetrics=${dmSec?.widthPixels}x${dmSec?.heightPixels}") // 调试标签已隐藏
            // 调试覆盖层已隐藏
            // secondaryPresentation?.updateDebugLabel(info)
        } else {
            // Log.d(logTag, "refreshDebugLabel primary(normal) label=$label") // 调试标签已隐藏
            // 调试覆盖层已隐藏
            // debugOverlayPrimary?.text = info
        }
    }

    override fun onStartInputView(editorInfo: EditorInfo, restarting: Boolean) {
        YuyanEmojiCompat.setEditorInfo(editorInfo)

        // 先获取当前 IME 窗口所在屏幕及其显示尺寸
        val currentWindowDisplay = try { window?.window?.decorView?.display } catch (_: Throwable) { null }
        val currentDisplayId = currentWindowDisplay?.displayId
        val currentWindowMetrics = try {
            currentWindowDisplay?.let { createDisplayContext(it).resources.displayMetrics }
        } catch (_: Throwable) { null } ?: baseContext.resources.displayMetrics

        val widthPx = currentWindowMetrics.widthPixels
        val heightPx = currentWindowMetrics.heightPixels
        val physicalWidthPx = try {
            currentWindowDisplay?.mode?.physicalWidth ?: widthPx
        } catch (_: Throwable) {
            widthPx
        }
        val effectiveCurrentWidth = maxOf(widthPx, physicalWidthPx)
        val isLandscapeCurrent = widthPx > heightPx

        // 查找对侧可用副屏（不假设主屏一定为 displayId=0，兼容各类双屏 ROM）
        val secondaryDisplay = findSecondaryDisplay(currentDisplayId)
        val hasPresentationDisplay = secondaryDisplay != null
        val secondaryMetrics = if (secondaryDisplay != null) {
            try {
                createDisplayContext(secondaryDisplay).resources.displayMetrics
            } catch (_: Throwable) {
                null
            }
        } else null
        val secondaryPhysicalWidth = try {
            secondaryDisplay?.mode?.physicalWidth ?: secondaryMetrics?.widthPixels ?: 0
        } catch (_: Throwable) {
            secondaryMetrics?.widthPixels ?: 0
        }
        val effectiveSecondaryWidth = maxOf(secondaryMetrics?.widthPixels ?: 0, secondaryPhysicalWidth)

        // 判断当前窗口是否在“下屏/小副屏”上（仅当 displayId != DEFAULT_DISPLAY 且并非更大主屏时）
        val isCurrentSmallerSecondary = currentDisplayId != null &&
            currentDisplayId != Display.DEFAULT_DISPLAY &&
            effectiveCurrentWidth < 1920 &&
            (effectiveSecondaryWidth == 0 || effectiveCurrentWidth <= effectiveSecondaryWidth)
        val focusedAppDisplayId = DualScreenFocusState.getRecentFocusedDisplayId()
        val isTypingInSecondaryApp = isCurrentSmallerSecondary ||
            (secondaryDisplay != null && focusedAppDisplayId == secondaryDisplay.displayId)

        val pinKeyboardOnSecondary = getInstance().dualScreen.dualPinKeyboardOnPresentationDisplay.getValue()
        // 上屏/主屏输入且存在另一块活跃屏幕时，默认将键盘放到副屏/下屏
        val heuristicWideUpper = hasPresentationDisplay && !isCurrentSmallerSecondary && effectiveCurrentWidth >= 1920
        val shouldUsePresentation = hasPresentationDisplay && !isCurrentSmallerSecondary && (pinKeyboardOnSecondary || heuristicWideUpper)

        val dualForceFull = getInstance().dualScreen.dualForceFullscreenPrimary.getValue()
        // 当焦点输入框本身就在副屏/下屏应用内时，绝对不覆盖全屏黑底，保持应用可见
        val forceFull = !isTypingInSecondaryApp && shouldUsePresentation && dualForceFull && (
            heuristicWideUpper || effectiveSecondaryWidth >= 1920
        )
        EnvironmentSingleton.instance.forceFullOnSecondary = forceFull

        val targetMetrics = if (shouldUsePresentation && secondaryMetrics != null) {
            secondaryMetrics
        } else {
            currentWindowMetrics
        }
        val targetState = when {
            isTypingInSecondaryApp -> EnvironmentSingleton.DisplayState.LowerPanelCompact
            shouldUsePresentation -> inferSecondaryDisplayState(targetMetrics, forceFull)
            isLandscapeCurrent -> EnvironmentSingleton.DisplayState.SecondaryLandscape
            else -> EnvironmentSingleton.DisplayState.PrimaryPortrait
        }

        // 先刷新 EnvironmentSingleton 尺寸与状态，再构造/启动 InputView，避免读取旧屏幕尺寸
        val metricsKey = "${targetState.name}:${targetMetrics.widthPixels}x${targetMetrics.heightPixels}@${targetMetrics.densityDpi}"
        val layoutChanged = (lastDisplayState != targetState) || (lastAppliedMetricsKey != metricsKey)
        EnvironmentSingleton.instance.currentDisplayState = targetState
        EnvironmentSingleton.instance.initDataWithDisplayMetrics(targetMetrics)

        val shownOnSecondary = if (shouldUsePresentation) {
            tryShowSecondary(secondaryDisplay!!, forceFull, editorInfo, restarting)
        } else {
            dismissSecondary()
            false
        }

        // Record live display-routing diagnostics viewable in Settings -> 双屏与触控板
        val dmDiag = displayManager ?: getSystemService(DisplayManager::class.java)
        val presSummary = dmDiag?.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            ?.joinToString(",") { "${it.displayId}(${it.mode?.physicalWidth}x${it.mode?.physicalHeight},s=${it.state})" }
            ?: "none"
        val allSummary = dmDiag?.displays
            ?.joinToString(",") { "${it.displayId}(${it.mode?.physicalWidth}x${it.mode?.physicalHeight},s=${it.state})" }
            ?: "none"
        DualScreenFocusState.lastRoutingDiagnostics =
            "pkg=${editorInfo.packageName} winDisp=$currentDisplayId (${widthPx}x${heightPx},physW=$physicalWidthPx)\n" +
            "pres=[$presSummary] all=[$allSummary]\n" +
            "pin=$pinKeyboardOnSecondary focusDisp=$focusedAppDisplayId smallerSec=$isCurrentSmallerSecondary " +
            "shouldPres=$shouldUsePresentation targetSec=${secondaryDisplay?.displayId} shownSec=$shownOnSecondary\n" +
            "state=${targetState.name} forceFull=$forceFull err=$lastSecondaryError"

        if (shownOnSecondary) {
            keyboardManagerBoundToSecondary = true
            // 键盘在副屏 Presentation 上：主屏 IME 窗口只保留 0px 占位，避免影响主屏应用布局
            if (placeholderView == null) {
                placeholderView = View(this).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
                }
            }
            super.setInputView(placeholderView!!)
        } else {
            // 如果副屏展示失败，回退到当前窗口尺寸重新初始化
            if (shouldUsePresentation) {
                val fallbackState = when {
                    isTypingInSecondaryApp -> EnvironmentSingleton.DisplayState.LowerPanelCompact
                    isLandscapeCurrent -> EnvironmentSingleton.DisplayState.SecondaryLandscape
                    else -> EnvironmentSingleton.DisplayState.PrimaryPortrait
                }
                EnvironmentSingleton.instance.currentDisplayState = fallbackState
                EnvironmentSingleton.instance.initDataWithDisplayMetrics(currentWindowMetrics)
            }
            val desiredDisplayKey = "${currentDisplayId ?: Display.DEFAULT_DISPLAY}:${currentWindowMetrics.densityDpi}"
            val needRebuildForDisplay = !::mInputView.isInitialized || mInputViewDisplayKey != desiredDisplayKey
            if (needRebuildForDisplay) {
                val displayCtx = try {
                    currentWindowDisplay?.let { createDisplayContext(it) } ?: baseContext
                } catch (_: Throwable) {
                    baseContext
                }
                mInputView = InputView(ContextThemeWrapper(displayCtx, R.style.Theme_AppTheme), this, isSecondary = false)
                mInputViewDisplayKey = desiredDisplayKey
                keyboardManagerBoundToSecondary = false
            } else if (keyboardManagerBoundToSecondary) {
                rebindPrimaryKeyboardManager()
                keyboardManagerBoundToSecondary = false
            } else {
                mInputView.attachPopupComponent()
            }
            setInputView(mInputView)
            mInputView.onStartInputView(editorInfo, restarting)
        }

        if (layoutChanged) {
            try {
                KeyboardManager.instance.forceRelayoutByToggle()
            } catch (t: Throwable) {
                Log.e(logTag, "forceRelayoutByToggle failed", t)
            }
            lastDisplayState = EnvironmentSingleton.instance.currentDisplayState
            lastAppliedMetricsKey = metricsKey
        }
    }

    /**
     * 双屏/固定副屏等设置变更后，在不关闭输入法的情况下重新应用 [onStartInputView] 的布局逻辑。
     */
    fun requestRefreshKeyboardPlacement() {
        val info = currentInputEditorInfo ?: return
        onStartInputView(info, true)
    }

    private fun applyRelayoutIfDisplayChanged() {
        val current = EnvironmentSingleton.instance.currentDisplayState
        if (lastDisplayState != current) {
            // Log.d(logTag, "display state changed: ${lastDisplayState} -> ${current}, force relayout by toggle") // 调试标签已隐藏
            try {
                KeyboardManager.instance.forceRelayoutByToggle()
            } catch (t: Throwable) {
                Log.e(logTag, "forceRelayoutByToggle failed", t)
            }
            lastDisplayState = current
        } else {
            // 同一状态下不重排，避免不必要闪烁
            // Log.d(logTag, "display state unchanged: ${current}") // 调试标签已隐藏
        }
    }

    override fun onStartInput(editorInfo: EditorInfo, restarting: Boolean) {
        super.onStartInput(editorInfo, restarting)
        val pkg = try { editorInfo.packageName } catch (_: Throwable) { null }
        // Log.d(logTag, "onStartInput: pkg=$pkg restarting=$restarting") // 调试标签已隐藏
    }

    override fun onShowInputRequested(flags: Int, configChange: Boolean): Boolean {
        return super.onShowInputRequested(flags, configChange)
    }

    override fun onBindInput() {
        super.onBindInput()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        isWindowShown = true
        getActiveInputView()?.onWindowShown()
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        getActiveInputView()?.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesEnd)
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        isWindowShown = false
        getActiveInputView()?.onWindowHidden()
        dismissSecondary()
    }

    override fun onFinishInput() {
        super.onFinishInput()
        getActiveInputView()?.resetToIdleState()
        dismissSecondary()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        getActiveInputView()?.resetToIdleState()
        dismissSecondary()
    }

    override fun onUnbindInput() {
        super.onUnbindInput()
        getActiveInputView()?.resetToIdleState()
        dismissSecondary()
    }

    fun sendDeleteKeyEvent()
    {
        val eventTime = SystemClock.uptimeMillis()
        sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_DEL)
        sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_DEL)
    }

    private fun sendKeyUpEvent(keyEventCode: Int, eventTime: Long){
        val event = KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, keyEventCode, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0)
        val ic = currentInputConnection
        if(ic!=null) ic.sendKeyEvent(event)
    }

    fun sendEnterKeyEvent(){
        val ic = currentInputConnection
        val info = currentInputEditorInfo
        if (info == null || ic == null) {
            val t = SystemClock.uptimeMillis()
            sendDownKeyEvent(t, KeyEvent.KEYCODE_ENTER)
            sendUpKeyEvent(t, KeyEvent.KEYCODE_ENTER)
            return
        }
        if ((info.inputType and android.text.InputType.TYPE_MASK_CLASS) == android.text.InputType.TYPE_NULL
            || info.imeOptions.hasFlag(EditorInfo.IME_FLAG_NO_ENTER_ACTION)) {
            val t = SystemClock.uptimeMillis()
            sendDownKeyEvent(t, KeyEvent.KEYCODE_ENTER)
            sendUpKeyEvent(t, KeyEvent.KEYCODE_ENTER)
        } else if (!info.actionLabel.isNullOrEmpty() && info.actionId != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(info.actionId)
        } else {
            when (val action = info.imeOptions and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_UNSPECIFIED, EditorInfo.IME_ACTION_NONE -> {
                    val t = SystemClock.uptimeMillis()
                    sendDownKeyEvent(t, KeyEvent.KEYCODE_ENTER)
                    sendUpKeyEvent(t, KeyEvent.KEYCODE_ENTER)
                }
                else -> ic.performEditorAction(action)
            }
        }
    }

    private fun sendDownKeyEvent(eventTime: Long, keyEventCode: Int, metaState: Int = 0){
        val event = KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, keyEventCode, 0, metaState, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0)
        val ic = currentInputConnection
        if(ic!=null) ic.sendKeyEvent(event)
    }

    private fun sendUpKeyEvent(eventTime: Long, keyEventCode: Int, metaState: Int = 0){
        val event = KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, keyEventCode, 0, metaState, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0)
        val ic = currentInputConnection
        if(ic!=null) ic.sendKeyEvent(event)
    }

    fun sendCombinationKeyEvents(keyCode: Int, shift: Boolean = false) {
        val eventTime = SystemClock.uptimeMillis()
        if (shift) sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_SHIFT_LEFT)
        sendDownKeyEvent(eventTime, keyCode)
        sendUpKeyEvent(eventTime, keyCode)
        if (shift) sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_SHIFT_LEFT)
    }

    fun commitText(text: String) {
        val ic: InputConnection? = currentInputConnection
        ic?.commitText(text, 1)
    }

    fun setComposingText(text: CharSequence) {
        currentInputConnection?.setComposingText(text, 1)
    }

    fun finishComposingText() {
        currentInputConnection?.finishComposingText()
    }

    fun forceHideKeyboard() {
        // 收起系统输入法并清理副屏
        try { requestHideSelf(0) } catch (_: Throwable) {}
        isWindowShown = false
        dismissSecondary()
    }

    fun getTextBeforeCursor(length:Int) : String{
        val ic: InputConnection? = currentInputConnection
        return StringUtils.fromCSDString(ic?.getTextBeforeCursor(length, 0)?.toString())
    }

    fun commitTextEditMenu(id:Int){
        val ic: InputConnection? = currentInputConnection
        ic?.performContextMenuAction(id)
    }

    fun performEditorAction(editorAction:Int){
        val ic: InputConnection? = currentInputConnection
        ic?.performEditorAction(editorAction)
    }

    fun deleteSurroundingText(length:Int){
        val ic: InputConnection? = currentInputConnection
        ic?.deleteSurroundingText(length, 0)
    }

    fun setSelection(start: Int, end: Int){
        val ic: InputConnection? = currentInputConnection
        ic?.setSelection(start, end)
    }

    override fun onComputeInsets(outInsets: InputMethodService.Insets) {
        val activeView = getActiveInputView()
        if (activeView == null) {
            super.onComputeInsets(outInsets)
            return
        }
        // 副屏场景：主屏不受输入法影响，使用主屏窗口自身高度（而非已被副屏覆写的 EnvironmentSingleton.mScreenHeight）
        if (secondaryInputView != null) {
            val primaryHeight = (window?.window?.decorView?.height?.takeIf { it > 0 })
                ?: baseContext.resources.displayMetrics.heightPixels
            outInsets.apply {
                contentTopInsets = primaryHeight
                visibleTopInsets = primaryHeight
                touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_CONTENT
                touchableRegion.setEmpty()
            }
            return
        }
        val (x, y) = intArrayOf(0, 0).also { if(activeView.isAddPhrases) activeView.mAddPhrasesLayout.getLocationInWindow(it) else activeView.mSkbRoot.getLocationInWindow(it) }
        outInsets.apply {
            if(EnvironmentSingleton.instance.keyboardModeFloat) {
                contentTopInsets = EnvironmentSingleton.instance.mScreenHeight
                visibleTopInsets = EnvironmentSingleton.instance.mScreenHeight
                touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_REGION
                touchableRegion.set(x, y, x + activeView.mSkbRoot.width, y + activeView.mSkbRoot.height)
            } else {
                contentTopInsets = y
                touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_CONTENT
                touchableRegion.setEmpty()
                visibleTopInsets = y
            }
        }
    }
    
    companion object {
        @Volatile
        private var currentInstance: ImeService? = null

        fun getCurrentInstance(): ImeService? = currentInstance
    }

    override fun onCreate() {
        super.onCreate()
        currentInstance = this

        displayManager = getSystemService(DisplayManager::class.java)
        displayManager?.registerDisplayListener(displayListener, null)
        ThemeManager.addOnChangedListener(onThemeChangeListener)
        clipboardUpdateContent.registerOnChangeListener(clipboardUpdateContentListener)
    }

    override fun onDestroy() {
        dismissSecondary()
        super.onDestroy()
        currentInstance = null

        displayManager?.unregisterDisplayListener(displayListener)
        ThemeManager.removeOnChangedListener(onThemeChangeListener)
        clipboardUpdateContent.unregisterOnChangeListener(clipboardUpdateContentListener)
    }
}