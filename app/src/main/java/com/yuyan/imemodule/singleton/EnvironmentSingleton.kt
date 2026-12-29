package com.yuyan.imemodule.singleton

import com.yuyan.imemodule.application.Launcher
import com.yuyan.imemodule.data.theme.ThemeManager.prefs
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.utils.DevicesUtils
import kotlin.math.max
import kotlin.math.min
import android.util.DisplayMetrics

class EnvironmentSingleton private constructor() {
    var systemNavbarWindowsBottom = 0 // 导航栏高度
    var mScreenWidth = 0 // 屏幕的宽度
    var mScreenHeight = 0 // 屏幕的高度
    var inputAreaHeight = 0 // 键盘区域高度
    var inputAreaWidth = 0 // 键盘区域宽度
    var skbWidth = 0 // 键盘按键区域、候选词区域宽度
        private set
    var skbHeight = 0 // 键盘按键区高度
        private set
    var holderWidth = 0 // 单手模式下键盘占位区域宽度
        private set
    var heightForCandidatesArea = 0 // 候选词区域的高度
    var heightForcomposing = 0 // 候选词拼音区域的高度
    var heightForCandidates = 0 // 候选词区域的高度
    var heightForFullDisplayBar = 0 // 智能导航栏高度
    var heightForKeyboardMove = 0 // 悬浮键盘移动条高度
    var keyTextSize = 0 // 正常按键中文本的大小
    var keyTextSmallSize = 0 // 正常按键中文本的大小,小值
    var candidateTextSize = 0f // 候选词字体大小
    var composingTextSize = 0f // 候选词字体大小
    var isLandscape = false //键盘是否横屏
    var keyXMargin = 0 //键盘按键水平间距
    var keyYMargin = 0 //键盘按键垂直间距
    private var keyboardHeightRatio = 0f
    var forceFullOnSecondary = false
    private var lastDisplayMetrics: DisplayMetrics? = null
    // 显示状态枚举：新增 LowerPanelCompact，避免在副屏/下屏应用直接输入时遮挡过多画面
    enum class DisplayState {
        PrimaryPortrait,
        SecondaryPortrait,
        SecondaryLandscape,
        SecondaryFullscreen,
        LowerPanelCompact
    }
    var currentDisplayState: DisplayState = DisplayState.PrimaryPortrait

    init {
        initData()
    }

    fun initData() {
        val resources = Launcher.instance.context.resources
        val dm = lastDisplayMetrics ?: resources.displayMetrics
        reinitWithDisplayMetrics(dm)
    }

    fun initDataWithDisplayMetrics(dm: DisplayMetrics) {
        lastDisplayMetrics = dm
        reinitWithDisplayMetrics(dm)
    }

    fun clearDisplayMetricsOverride() {
        lastDisplayMetrics = null
    }

    private fun reinitWithDisplayMetrics(dm: DisplayMetrics) {
        mScreenWidth = dm.widthPixels
        mScreenHeight = dm.heightPixels
        isLandscape = mScreenHeight <= mScreenWidth
        val screenWidthVertical = min(dm.widthPixels, dm.heightPixels)

        val targetDensity = dm.density.coerceAtLeast(0.5f)
        // 为左右外缘保留舒适边距（约 4dp），避免外侧按键紧贴屏幕边框/手柄摇杆
        val outerEdgeInset = (4f * targetDensity).toInt()
        inputAreaWidth = if (isLandscape) mScreenWidth else screenWidthVertical
        holderWidth = 0
        skbWidth = (inputAreaWidth - outerEdgeInset * 2).coerceAtLeast(1)

        // 根据显示状态选择独立的高度比例；基于当前实际屏幕高度 mScreenHeight 计算，避免横屏溢出裁切
        val prefsInternal = AppPrefs.getInstance().internal
        val ratio = when (currentDisplayState) {
            DisplayState.PrimaryPortrait -> prefsInternal.heightRatioPrimaryPortrait.getValue()
            DisplayState.SecondaryPortrait -> prefsInternal.heightRatioSecondaryPortrait.getValue()
            DisplayState.SecondaryLandscape -> prefsInternal.heightRatioSecondaryLandscape.getValue()
            DisplayState.LowerPanelCompact -> (AppPrefs.getInstance().dualScreen.lowerPanelCompactRatio.getValue() / 100f).coerceIn(0.25f, 0.65f)
            DisplayState.SecondaryFullscreen -> {
                val pref = prefsInternal.heightRatioSecondaryFullscreen.getValue()
                if (pref > 0f) pref else 0.7f
            }
        }.coerceIn(0.15f, 0.85f)
        keyboardHeightRatio = ratio

        val rawSkbHeight = (mScreenHeight * keyboardHeightRatio).toInt().coerceAtLeast(1)

        // 保证工具栏/候选栏有舒适的触控高度（>= 40dp 紧凑 / >= 44dp 常规），同时不超出屏幕总高
        val minBarPx = ((if (currentDisplayState == DisplayState.LowerPanelCompact) 40f else 44f) * targetDensity).toInt()
        val candidateScale = (AppPrefs.getInstance().keyboardSetting.candidateTextSize.getValue() / 100f).coerceIn(0.45f, 1.0f)
        val scaledBarPx = (rawSkbHeight * 0.22f * (candidateScale / 0.55f).coerceIn(0.8f, 1.35f)).toInt()
        heightForCandidatesArea = max(minBarPx, scaledBarPx).coerceAtMost((mScreenHeight * 0.22f).toInt().coerceAtLeast(minBarPx))
        skbHeight = min(rawSkbHeight, (mScreenHeight - heightForCandidatesArea).coerceAtLeast(1))

        heightForcomposing = (heightForCandidatesArea * 0.34f).toInt().coerceAtLeast(1)
        heightForCandidates = (heightForCandidatesArea - heightForcomposing).coerceAtLeast(1)
        // 使用目标屏幕的 DisplayMetrics density 换算 sp，避免双屏 DPI 不同导致候选字号偏移
        composingTextSize = (heightForcomposing / targetDensity * 0.72f).coerceIn(10f, 18f)
        candidateTextSize = (heightForCandidates / targetDensity * 0.62f).coerceIn(15f, 24f)
        heightForFullDisplayBar = 0
        heightForKeyboardMove = 0

        // 按键主字号占单行高度 ~42%（对标 Gboard 清晰易读），副标占 ~18%
        val keyboardFontSizeRatio = prefs.keyboardFontSize.getValue() / 100f
        keyTextSize = (skbHeight * 0.105f * keyboardFontSizeRatio).toInt().coerceAtLeast((15f * targetDensity).toInt())
        keyTextSmallSize = (skbHeight * 0.044f * keyboardFontSizeRatio).toInt().coerceAtLeast((9f * targetDensity).toInt())
        keyXMargin = ((prefs.keyXMargin.getValue() / 2600f) * skbWidth).toInt().coerceAtLeast((2f * targetDensity).toInt())
        keyYMargin = ((prefs.keyYMargin.getValue() / 1800f) * skbHeight).toInt().coerceAtLeast((3f * targetDensity).toInt())
        inputAreaHeight = min(skbHeight + heightForCandidatesArea, mScreenHeight)
    }

    var keyBoardHeightRatio: Float
        get() = keyboardHeightRatio
        set(keyBoardHeightRatio) {
            keyboardHeightRatio = keyBoardHeightRatio
            val internal = AppPrefs.getInstance().internal
            when (currentDisplayState) {
                DisplayState.PrimaryPortrait -> internal.heightRatioPrimaryPortrait.setValue(keyBoardHeightRatio)
                DisplayState.SecondaryPortrait -> internal.heightRatioSecondaryPortrait.setValue(keyBoardHeightRatio)
                DisplayState.SecondaryLandscape -> internal.heightRatioSecondaryLandscape.setValue(keyBoardHeightRatio)
                DisplayState.LowerPanelCompact -> AppPrefs.getInstance().dualScreen.lowerPanelCompactRatio.setValue((keyBoardHeightRatio * 100f).toInt().coerceIn(25, 65))
                DisplayState.SecondaryFullscreen -> internal.heightRatioSecondaryFullscreen.setValue(keyBoardHeightRatio)
            }
        }

    var keyboardModeFloat:Boolean = false
        set(isFloatMode) {
            field = isFloatMode
        }

    val skbAreaHeight:Int
        get() = instance.inputAreaHeight + AppPrefs.getInstance().internal.keyboardBottomPadding.getValue() + instance.systemNavbarWindowsBottom

    val leftMarginWidth:Int
        get() = (instance.inputAreaWidth - instance.skbWidth)/2

    companion object {
        private var mInstance: EnvironmentSingleton? = null
        @JvmStatic
        val instance: EnvironmentSingleton
            get() {
                if (null == mInstance) {
                    mInstance = EnvironmentSingleton()
                }
                return mInstance!!
            }
    }
}
