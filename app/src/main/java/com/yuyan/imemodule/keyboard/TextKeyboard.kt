package com.yuyan.imemodule.keyboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Paint.FontMetricsInt
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.KeyEvent
import com.yuyan.imemodule.data.theme.Theme
import com.yuyan.imemodule.data.theme.ThemeManager.activeTheme
import com.yuyan.imemodule.data.theme.ThemeManager.prefs
import com.yuyan.imemodule.entity.keyboard.SoftKey
import com.yuyan.imemodule.entity.keyboard.SoftKeyToggle
import com.yuyan.imemodule.entity.keyboard.SoftKeyboard
import com.yuyan.imemodule.manager.InputModeSwitcherManager
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.service.DecodingInfo
import com.yuyan.imemodule.singleton.EnvironmentSingleton.Companion.instance
import kotlin.math.max
import kotlin.math.min
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import com.yuyan.imemodule.entity.keyboard.KeyType
import com.yuyan.imemodule.prefs.behavior.SkbStyleMode

/**
 * 软件盘视图
 */
open class TextKeyboard(context: Context?) : BaseKeyboardView(context){
    private var mKeyboardChanged = false
    private var mBuffer: Bitmap? = null
    private var mCanvas: Canvas? = null
    private var mNormalKeyTextSize = 0   //正常按键的文本大小
    private var mNormalKeyTextSizeSmall = 0  //正常按键的文本大小(小值)
    private val mPaint: Paint = Paint()   //绘制按键的画笔
    private val mFmi: FontMetricsInt
    private var isKeyBorder = false // 启用按键边框
    protected lateinit var mActiveTheme: Theme
    private var keyRadius = 0
    private var keyboardFontBold = false
    private var keyboardSymbol = false
    private var keyboardMnemonic = false
    protected var mDirtyRect = Rect()
    private var skbStyleMode: SkbStyleMode = prefs.skbStyleMode.getValue()

    /**
     * 构造方法
     */
    init {
        mPaint.isAntiAlias = true
        mFmi = mPaint.fontMetricsInt
        keyboardFontBold = prefs.keyboardFontBold.getValue()
        keyboardSymbol = prefs.keyboardSymbol.getValue()
        keyboardMnemonic = AppPrefs.getInstance().keyboardSetting.keyboardMnemonic.getValue()
    }

    /**
     * 设置键盘实体
     *
     * @param softSkb 键盘
     */
    override fun setSoftKeyboard(softSkb: SoftKeyboard) {
        super.setSoftKeyboard(softSkb)
        isKeyBorder = prefs.keyBorder.getValue()
        keyRadius = prefs.keyRadius.getValue()
        mActiveTheme = activeTheme
        mPaint.color = mActiveTheme.keyTextColor
        mKeyboardChanged = true
        invalidateView()
    }

    /**
     * 刷新按键状态
     */
    fun updateStates() {
        try {
            if (InputModeSwitcherManager.isEnglish || InputModeSwitcherManager.isJapanese) {
                var softKey = mSoftKeyboard?.getKeyByCode(KeyEvent.KEYCODE_ENTER) as SoftKeyToggle? ?: return
                softKey.enableToggleState(if (mService!!.isAddPhrases) 4 else InputModeSwitcherManager.mToggleStates.mStateEnter)
                softKey = mSoftKeyboard?.getKeyByCode(InputModeSwitcherManager.USER_DEF_KEYCODE_SHIFT_1) as SoftKeyToggle? ?: return
                var stateId = InputModeSwitcherManager.mToggleStates.charCase
                val isEnglishCell = AppPrefs.getInstance().input.abcSearchEnglishCell.getValue()
                if (isEnglishCell && stateId in 0..2) stateId += 3
                else if (!isEnglishCell && stateId in 3..5) stateId -= 3
                softKey.enableToggleState(stateId)
                invalidateView()
            } else {
                val softKey = mSoftKeyboard?.getKeyByCode(KeyEvent.KEYCODE_ENTER) as SoftKeyToggle? ?: return
                if (softKey.enableToggleState(if (mService!!.isAddPhrases) 4 else InputModeSwitcherManager.mToggleStates.mStateEnter)) {
                    invalidateKey()
                }
            }
        } finally {
            refreshLanguageKeyVisual()
        }
    }

    private fun refreshLanguageKeyVisual() {
        val langKey = mSoftKeyboard?.getKeyByCode(InputModeSwitcherManager.USER_DEF_KEYCODE_LANG_2) ?: return
        langKey.stateId = if (skbStyleMode == SkbStyleMode.Google) {
            2 // Clean Globe icon (matches Gboard); active language is shown on Spacebar
        } else {
            when {
                InputModeSwitcherManager.isChinese -> 0
                InputModeSwitcherManager.isEnglish -> 1
                InputModeSwitcherManager.isJapanese -> 3
                else -> 0
            }
        }
        invalidateKey()
    }

    /**
     * 重置主题
     */
    open fun setTheme(theme: Theme) {
        isKeyBorder = prefs.keyBorder.getValue()
        keyRadius = prefs.keyRadius.getValue()
        mActiveTheme = theme
        mPaint.color = mActiveTheme.keyTextColor
        invalidateView()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        var measuredWidth = 0
        var measuredHeight = 0
        if (null != mSoftKeyboard) {
            measuredWidth = instance.skbWidth +  paddingLeft + paddingRight
            measuredHeight = instance.skbHeight + paddingTop + paddingBottom
        }
        setMeasuredDimension(measuredWidth, measuredHeight)
    }

    private fun invalidateView() {
        requestLayout()
        invalidateKey()
    }

    public override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        mBuffer = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        mDirtyRect.union(0, 0, width, height)
        if (mDrawPending || mBuffer == null || mKeyboardChanged) {
            onBufferDraw()
        }
        canvas.drawBitmap(mBuffer!!, 0f, 0f, null)
    }

    override fun onBufferDraw() {
        if (mBuffer == null || mKeyboardChanged) {
            if (mBuffer == null || mBuffer!!.width != width || mBuffer!!.height != height) {
                val width = max(1.0, width.toDouble()).toInt()
                val height = max(1.0, height.toDouble()).toInt()
                mBuffer = createBitmap(width, height)
                mCanvas = Canvas(mBuffer!!)
            }
            invalidateKey()
            mKeyboardChanged = false
        }
        if (mSoftKeyboard == null) return
        mCanvas!!.withSave {
            val canvas = mCanvas
            canvas?.clipRect(mDirtyRect)
            canvas?.drawColor(0x00000000, PorterDuff.Mode.CLEAR)
            val env = instance
            mNormalKeyTextSize = env.keyTextSize
            mNormalKeyTextSizeSmall = env.keyTextSmallSize
            val keyXMargin = mSoftKeyboard!!.keyXMargin
            val keyYMargin = mSoftKeyboard!!.keyYMargin
            for (softKeys in mSoftKeyboard!!.mKeyRows) {
                for (softKey in softKeys) {
                    canvas?.let { drawSoftKey(it, softKey, keyXMargin, keyYMargin) }
                }
            }
            mCanvas!!
        }
        mDrawPending = false
        mDirtyRect.setEmpty()
    }

    private fun isFunctionStyleKey(code: Int): Boolean {
        return code == KeyEvent.KEYCODE_DEL ||
            code == InputModeSwitcherManager.USER_DEF_KEYCODE_SHIFT_1 ||
            code == InputModeSwitcherManager.USER_DEF_KEYCODE_SYMBOL_3 ||
            code == InputModeSwitcherManager.USER_DEF_KEYCODE_NUMBER_5 ||
            code == InputModeSwitcherManager.USER_DEF_KEYCODE_EMOJI_4 ||
            code == InputModeSwitcherManager.USER_DEF_KEYCODE_EMOJI_8 ||
            code == InputModeSwitcherManager.USER_DEF_KEYCODE_LANG_2 ||
            code == InputModeSwitcherManager.USER_DEF_KEYCODE_RETURN_6 ||
            code == InputModeSwitcherManager.USER_DEF_KEYCODE_LEFT_COMMA_13 ||
            code == InputModeSwitcherManager.USER_DEF_KEYCODE_LEFT_PERIOD_14 ||
            code == KeyEvent.KEYCODE_APOSTROPHE
    }

    private fun resolveSpacebarLabel(): String {
        return when {
            InputModeSwitcherManager.isChinese -> "拼音"
            InputModeSwitcherManager.isEnglish -> "English"
            InputModeSwitcherManager.isJapanese -> {
                val id = AppPrefs.getInstance().internal.activeExtraRimeSchema.getValue()
                if (id == "nihongo_romaji" || id.isBlank()) "日本語" else id
            }
            else -> ""
        }
    }

    /**
     * 在画布上画一个按键
     *
     * @param canvas     画布
     * @param softKey    需绘制的按键
     * @param keyXMargin 按键左右边间距
     * @param keyYMargin 按键上下边间距
     */
    private fun drawSoftKey(canvas: Canvas, softKey: SoftKey, keyXMargin: Int, keyYMargin: Int) {
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val keyLeft = softKey.mLeft + keyXMargin
        val keyTop = softKey.mTop + keyYMargin
        val keyRight = softKey.mRight - keyXMargin
        val keyBottom = softKey.mBottom - keyYMargin
        val keyW = (keyRight - keyLeft).coerceAtLeast(1)
        val keyH = (keyBottom - keyTop).coerceAtLeast(1)

        val bg = GradientDrawable()
        bg.shape = GradientDrawable.RECTANGLE
        val radiusPx = (keyRadius * density).coerceAtMost(keyH * 0.45f)
        val isEnterKey = softKey.code == KeyEvent.KEYCODE_ENTER
        bg.cornerRadius = if (isEnterKey && skbStyleMode == SkbStyleMode.Google) keyH * 0.45f else radiusPx
        bg.setBounds(keyLeft, keyTop, keyRight, keyBottom)
        if (softKey.pressed || (mService?.hasSelection == true && softKey.code == InputModeSwitcherManager.USER_DEF_KEYCODE_SELECT_MODE)) {
            bg.setColor(mActiveTheme.keyPressHighlightColor)
            bg.draw(canvas)
        } else if (isKeyBorder) {
            val background = when {
                isEnterKey -> mActiveTheme.accentKeyBackgroundColor
                isFunctionStyleKey(softKey.code) -> mActiveTheme.functionKeyBackgroundColor
                else -> mActiveTheme.keyBackgroundColor
            }
            bg.setColor(background)
            bg.draw(canvas)
        } else if (isEnterKey) {
            bg.setColor(mActiveTheme.accentKeyBackgroundColor)
            bg.cornerRadius = keyH * 0.45f
            bg.draw(canvas)
        }

        val isSpaceKey = softKey.code == KeyEvent.KEYCODE_SPACE
        val rawLabel = when {
            isSpaceKey && skbStyleMode == SkbStyleMode.Google -> resolveSpacebarLabel()
            softKey.code == InputModeSwitcherManager.USER_DEF_KEYCODE_NUMBER_5 && skbStyleMode == SkbStyleMode.Google -> "?123"
            else -> softKey.keyLabel
        }
        val keyLabel = if (mService != null && rawLabel.length == 1 && rawLabel[0] in 'A'..'Z') {
            val keepUpper = (InputModeSwitcherManager.isEnglishUpperCase ||
                InputModeSwitcherManager.isEnglishUpperLockCase ||
                InputModeSwitcherManager.isJapaneseUpperCase ||
                InputModeSwitcherManager.isJapaneseUpperLockCase) &&
                !( (InputModeSwitcherManager.isEnglishUpperCase || InputModeSwitcherManager.isJapaneseUpperCase) && !DecodingInfo.isCandidatesListEmpty )
            if (keepUpper) rawLabel else rawLabel.lowercase()
        } else rawLabel

        val keyLabelSmall = softKey.getmKeyLabelSmall()
        val keyMnemonic = softKey.keyMnemonic
        val keyIcon = if (skbStyleMode == SkbStyleMode.Google && isSpaceKey) null else softKey.keyIcon
        val textColor = if (isEnterKey) mActiveTheme.accentKeyTextColor else mActiveTheme.keyTextColor

        // Top-right corner sub-label (subtle, like Gboard's superscript 1..0 & symbols)
        if (keyboardSymbol && !TextUtils.isEmpty(keyLabelSmall)) {
            mPaint.color = textColor
            mPaint.alpha = if (skbStyleMode == SkbStyleMode.Yuyan) 165 else 135
            mPaint.typeface = Typeface.DEFAULT
            mPaint.textSize = mNormalKeyTextSizeSmall.toFloat()
            val subFm = mPaint.fontMetrics
            val subW = mPaint.measureText(keyLabelSmall)
            val padH = (4f * density)
            val padTop = (2.5f * density)
            val x = when (skbStyleMode) {
                SkbStyleMode.Yuyan -> keyLeft + (keyW - subW) / 2.0f
                SkbStyleMode.Samsung, SkbStyleMode.Google -> (keyRight - padH - subW).coerceAtLeast(keyLeft + padH)
            }
            val y = keyTop + padTop - subFm.ascent
            canvas.drawText(keyLabelSmall, x, y, mPaint)
            mPaint.alpha = 255
        }

        if (null != keyIcon) {
            val maxIconH = (keyH * 0.48f).toInt().coerceAtLeast(1)
            val maxIconW = (keyW * 0.56f).toInt().coerceAtLeast(1)
            val iw = keyIcon.intrinsicWidth.coerceAtLeast(1)
            val ih = keyIcon.intrinsicHeight.coerceAtLeast(1)
            val scale = min(maxIconW.toFloat() / iw, maxIconH.toFloat() / ih).coerceAtMost(1.35f)
            val drawW = (iw * scale).toInt().coerceAtLeast(1)
            val drawH = (ih * scale).toInt().coerceAtLeast(1)
            val iconLeft = keyLeft + (keyW - drawW) / 2
            val iconTop = keyTop + (keyH - drawH) / 2
            keyIcon.setTint(textColor)
            keyIcon.setBounds(iconLeft, iconTop, iconLeft + drawW, iconTop + drawH)
            keyIcon.draw(canvas)
        } else if (!TextUtils.isEmpty(keyLabel)) {
            mPaint.color = textColor
            mPaint.alpha = if (isSpaceKey) 175 else 255
            mPaint.typeface = if (keyboardFontBold && !isSpaceKey) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            val baseSize = when {
                isSpaceKey -> mNormalKeyTextSize * 0.66f
                keyLabel.length > 1 -> mNormalKeyTextSize * 0.72f
                else -> mNormalKeyTextSize.toFloat()
            }
            mPaint.textSize = baseSize
            val maxLabelWidth = (keyW - 6f * density).coerceAtLeast(8f)
            while (mPaint.measureText(keyLabel) > maxLabelWidth && mPaint.textSize > 9f * density) {
                mPaint.textSize *= 0.9f
            }
            val fm = mPaint.fontMetrics
            val x = keyLeft + (keyW - mPaint.measureText(keyLabel)) / 2.0f
            val centerY = (keyTop + keyBottom) / 2.0f
            val y = centerY - (fm.ascent + fm.descent) / 2.0f
            canvas.drawText(keyLabel, x, y, mPaint)
            mPaint.alpha = 255
        }
        if (keyboardMnemonic && !TextUtils.isEmpty(keyMnemonic)) {  //助记符位于中下方
            mPaint.color = textColor
            mPaint.alpha = 150
            mPaint.typeface = Typeface.DEFAULT
            mPaint.textSize = mNormalKeyTextSizeSmall.toFloat() * 0.75f
            val mnFm = mPaint.fontMetrics
            val x = keyLeft + (keyW - mPaint.measureText(keyMnemonic)) / 2.0f
            val y = keyBottom - (2f * density) - mnFm.descent
            canvas.drawText(keyMnemonic, x, y, mPaint)
            mPaint.alpha = 255
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        closing()
    }

    override fun closing() {
        super.closing()
        mBuffer = null
        mCanvas = null
    }
}
