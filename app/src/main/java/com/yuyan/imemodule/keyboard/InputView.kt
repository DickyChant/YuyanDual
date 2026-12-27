package com.yuyan.imemodule.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RelativeLayout
import androidx.core.graphics.drawable.toDrawable
import androidx.core.graphics.scale
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.get
import androidx.core.view.postDelayed
import com.yuyan.imemodule.R
import com.yuyan.imemodule.application.CustomConstant
import com.yuyan.imemodule.callback.CandidateViewListener
import com.yuyan.imemodule.callback.IResponseKeyEvent
import com.yuyan.imemodule.data.emojicon.EmojiconData.SymbolPreset
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.database.DataBaseKT
import com.yuyan.imemodule.database.entry.Phrase
import com.yuyan.imemodule.entity.keyboard.SoftKey
import com.yuyan.imemodule.keyboard.container.CandidatesContainer
import com.yuyan.imemodule.keyboard.container.ClipBoardContainer
import com.yuyan.imemodule.keyboard.container.SymbolContainer
import com.yuyan.imemodule.keyboard.container.T9TextContainer
import com.yuyan.imemodule.manager.InputModeSwitcherManager
import com.yuyan.imemodule.prefs.AppPrefs.Companion.getInstance
import com.yuyan.imemodule.prefs.behavior.PopupMenuMode
import com.yuyan.imemodule.prefs.behavior.SkbMenuMode
import com.yuyan.imemodule.service.DecodingInfo
import com.yuyan.imemodule.service.ImeService
import com.yuyan.imemodule.singleton.EnvironmentSingleton
import com.yuyan.imemodule.utils.DevicesUtils
import com.yuyan.imemodule.utils.InputMethodUtil
import com.yuyan.imemodule.utils.KeyboardLoaderUtil
import com.yuyan.imemodule.utils.LogUtil
import com.yuyan.imemodule.utils.KeyEventUnicodeCompat
import com.yuyan.imemodule.utils.StringUtils
import com.yuyan.imemodule.view.CandidatesBar
import com.yuyan.imemodule.view.EditPhrasesView
import com.yuyan.imemodule.view.popup.PopupComponent
import com.yuyan.imemodule.view.preference.ManagedPreference
import com.yuyan.imemodule.view.widget.LifecycleRelativeLayout
import com.yuyan.inputmethod.CustomEngine
import com.yuyan.inputmethod.core.CandidateListItem
import com.yuyan.inputmethod.core.Kernel
import splitties.views.bottomPadding
import splitties.views.rightPadding
import kotlin.math.absoluteValue

/**
 * 输入法主界面。
 * 包含拼音显示、候选词栏、键盘界面等。
 * 在 该类中处理界面绘制、、输入逻辑等为输入法核心处理类。
 * 注: 所有键盘自定义 View禁用构造方法警告，且不创建含AttributeSet的构造方法。为了实现代码混淆效果。
 */

@SuppressLint("ViewConstructor")
class InputView(
    context: Context,
    service: ImeService,
    private val isSecondary: Boolean = false
) : LifecycleRelativeLayout(context), IResponseKeyEvent {
    private val clipboardItemTimeout = getInstance().clipboard.clipboardItemTimeout.getValue()
    private var chinesePrediction = true
    var isAddPhrases = false
    private var service: ImeService
    private var mImeState = ImeState.STATE_IDLE // 当前的输入法状态
    private var mChoiceNotifier = ChoiceNotifier()
    var mSkbRoot: RelativeLayout
    var mSkbCandidatesBarView: CandidatesBar //候选词栏根View
    private var mHoderLayoutLeft: LinearLayout
    private var mHoderLayoutRight: LinearLayout
    // private lateinit var mOnehandHoderLayout: LinearLayout // 单手模式已移除
    var mAddPhrasesLayout: EditPhrasesView
    private var mLlKeyboardBottomHolder: LinearLayout
    private var mInputKeyboardContainer: RelativeLayout
    private lateinit var mRightPaddingKey: ManagedPreference.PInt
    private lateinit var mBottomPaddingKey: ManagedPreference.PInt
    // private var mFullDisplayKeyboardBar:FullDisplayKeyboardBar? = null // 全面屏工具栏已移除
    var hasSelection = false   // 编辑键盘选择模式
    var hasSelectionAll = false   // 编辑键盘选择模式
    private val directEnglishBuffer = StringBuilder()
    private val isDirectEnglish: Boolean
        get() = InputModeSwitcherManager.isEnglish && !getInstance().input.abcSearchEnglishCell.getValue()
    private var pendingAssociateRunnable: Runnable? = null

    init {
        if (!isSecondary) {
            initNavbarBackground(service)
        }
        this.service = service
        mSkbRoot = LayoutInflater.from(context).inflate(R.layout.sdk_skb_container, this, false) as RelativeLayout
        addView(mSkbRoot)
        mSkbCandidatesBarView = mSkbRoot.findViewById(R.id.candidates_bar)
        mHoderLayoutLeft = mSkbRoot.findViewById(R.id.ll_skb_holder_layout_left)
        mHoderLayoutRight = mSkbRoot.findViewById(R.id.ll_skb_holder_layout_right)
        mInputKeyboardContainer = mSkbRoot.findViewById(R.id.ll_input_keyboard_container)
        mAddPhrasesLayout = EditPhrasesView(context)
        KeyboardManager.instance.setData(mSkbRoot.findViewById(R.id.skb_input_keyboard_view), this)
        mLlKeyboardBottomHolder = mSkbRoot.findViewById(R.id.iv_keyboard_holder)
        attachPopupComponent()
        // Register LiveData observer once per InputView (works in both docked and float mode,
        // and avoids duplicate observer registration when initView() is re-invoked).
        DecodingInfo.candidatesLiveData.observe(this) { _ ->
            updateCandidateBar()
            (KeyboardManager.instance.currentContainer as? CandidatesContainer)?.showCandidatesView()
        }
        initView(context)
    }

    fun attachPopupComponent() {
        PopupComponent.get().attachTo(this, mSkbRoot.id)
    }

    @SuppressLint("ClickableViewAccessibility")
    fun initView(context: Context) {
        if(isAddPhrases){
            if(mAddPhrasesLayout.parent == null) {
                addView(mAddPhrasesLayout, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    addRule(ABOVE, mSkbRoot.id)
                    addRule(ALIGN_LEFT, mSkbRoot.id)
                })
                mAddPhrasesLayout.handleAddPhrasesView()
            }
        } else {
            removeView(mAddPhrasesLayout)
        }
        mSkbCandidatesBarView.initialize(mChoiceNotifier)
        // 单手模式相关逻辑移除
        // val oneHandedModSwitch = getInstance().keyboardSetting.oneHandedModSwitch.getValue()
        // val oneHandedMod = getInstance().keyboardSetting.oneHandedMod.getValue()
        // if(::mOnehandHoderLayout.isInitialized)mOnehandHoderLayout.visibility = GONE
        // if (oneHandedModSwitch) { /* removed */ }

        mLlKeyboardBottomHolder.removeAllViews()
        mLlKeyboardBottomHolder.layoutParams.width = EnvironmentSingleton.instance.inputAreaWidth
        mInputKeyboardContainer.layoutParams.width = EnvironmentSingleton.instance.inputAreaWidth
        val enableFloat = when (EnvironmentSingleton.instance.currentDisplayState) {
            EnvironmentSingleton.DisplayState.SecondaryFullscreen -> getInstance().internal.keyboardModeFloatFullscreen.getValue()
            EnvironmentSingleton.DisplayState.SecondaryLandscape -> getInstance().internal.keyboardModeFloatLandscape.getValue()
            else -> getInstance().internal.keyboardModeFloat.getValue()
        }
        EnvironmentSingleton.instance.keyboardModeFloat = enableFloat
        
        val prefsInternal = getInstance().internal
        if(EnvironmentSingleton.instance.keyboardModeFloat){
            mBottomPaddingKey = when (EnvironmentSingleton.instance.currentDisplayState) {
                EnvironmentSingleton.DisplayState.PrimaryPortrait -> prefsInternal.bottomPaddingPrimaryPortrait
                EnvironmentSingleton.DisplayState.SecondaryPortrait -> prefsInternal.bottomPaddingSecondaryPortrait
                EnvironmentSingleton.DisplayState.SecondaryLandscape,
                EnvironmentSingleton.DisplayState.LowerPanelCompact -> prefsInternal.bottomPaddingSecondaryLandscape
                EnvironmentSingleton.DisplayState.SecondaryFullscreen -> prefsInternal.bottomPaddingSecondaryFullscreen
            }
            mRightPaddingKey = when (EnvironmentSingleton.instance.currentDisplayState) {
                EnvironmentSingleton.DisplayState.PrimaryPortrait -> prefsInternal.rightPaddingPrimaryPortrait
                EnvironmentSingleton.DisplayState.SecondaryPortrait -> prefsInternal.rightPaddingSecondaryPortrait
                EnvironmentSingleton.DisplayState.SecondaryLandscape,
                EnvironmentSingleton.DisplayState.LowerPanelCompact -> prefsInternal.rightPaddingSecondaryLandscape
                EnvironmentSingleton.DisplayState.SecondaryFullscreen -> prefsInternal.rightPaddingSecondaryFullscreen
            }
            bottomPadding = mBottomPaddingKey.getValue()
            rightPadding = mRightPaddingKey.getValue()
            mSkbRoot.bottomPadding = 0
            mSkbRoot.rightPadding = 0
            mLlKeyboardBottomHolder.minimumHeight = EnvironmentSingleton.instance.heightForKeyboardMove
            val mIvKeyboardMove = ImageView(context).apply {
                setImageResource(R.drawable.ic_horizontal_line)
                isClickable = true
                isEnabled = true
            }
            mLlKeyboardBottomHolder.addView(mIvKeyboardMove)
            mIvKeyboardMove.setOnTouchListener { _, event -> onMoveKeyboardEvent(event) }
        } else {
            mLlKeyboardBottomHolder.minimumHeight = EnvironmentSingleton.instance.systemNavbarWindowsBottom
            bottomPadding = 0
            rightPadding = 0
            val prefsInternal = getInstance().internal
            mBottomPaddingKey = when (EnvironmentSingleton.instance.currentDisplayState) {
                EnvironmentSingleton.DisplayState.PrimaryPortrait -> prefsInternal.bottomPaddingPrimaryPortrait
                EnvironmentSingleton.DisplayState.SecondaryPortrait -> prefsInternal.bottomPaddingSecondaryPortrait
                EnvironmentSingleton.DisplayState.SecondaryLandscape,
                EnvironmentSingleton.DisplayState.LowerPanelCompact -> prefsInternal.bottomPaddingSecondaryLandscape
                EnvironmentSingleton.DisplayState.SecondaryFullscreen -> prefsInternal.bottomPaddingSecondaryFullscreen
            }
            mRightPaddingKey = when (EnvironmentSingleton.instance.currentDisplayState) {
                EnvironmentSingleton.DisplayState.PrimaryPortrait -> prefsInternal.rightPaddingPrimaryPortrait
                EnvironmentSingleton.DisplayState.SecondaryPortrait -> prefsInternal.rightPaddingSecondaryPortrait
                EnvironmentSingleton.DisplayState.SecondaryLandscape,
                EnvironmentSingleton.DisplayState.LowerPanelCompact -> prefsInternal.rightPaddingSecondaryLandscape
                EnvironmentSingleton.DisplayState.SecondaryFullscreen -> prefsInternal.rightPaddingSecondaryFullscreen
            }
            mSkbRoot.bottomPadding = mBottomPaddingKey.getValue()
            mSkbRoot.rightPadding = mRightPaddingKey.getValue()
        }
        updateTheme()
    }

    // 刷新主题
    fun updateTheme() {
        setBackgroundResource(android.R.color.transparent)
        val keyTextColor = ThemeManager.activeTheme.keyTextColor
        val backgrounde = ThemeManager.activeTheme.backgroundDrawable(ThemeManager.prefs.keyBorder.getValue())
        mSkbRoot.background = if(backgrounde is BitmapDrawable) backgrounde.bitmap.scale(EnvironmentSingleton.instance.inputAreaWidth, EnvironmentSingleton.instance.inputAreaHeight).toDrawable(context.resources) else backgrounde
        mSkbCandidatesBarView.updateTheme(keyTextColor)
        // 单手模式按钮着色已移除
        // mFullDisplayKeyboardBar?.updateTheme(keyTextColor) // 全面屏工具栏已移除
        mAddPhrasesLayout.updateTheme(ThemeManager.activeTheme)
    }

    private fun onClick(view: View) {
        // 单手模式已移除：忽略点击
    }

    private var initialTouchX = 0f
    private var initialTouchY = 0f
    private var rightPaddingValue = 0  // 右侧边距
    private var bottomPaddingValue = 0  // 底部边距
    private fun onMoveKeyboardEvent(event: MotionEvent?): Boolean {
        when (event?.action) {
            MotionEvent.ACTION_DOWN -> {
                bottomPaddingValue = mBottomPaddingKey.getValue()
                rightPaddingValue = mRightPaddingKey.getValue()
                initialTouchX = event.rawX
                initialTouchY = event.rawY
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx: Float = event.rawX - initialTouchX
                val dy: Float = event.rawY - initialTouchY
                if(dx.absoluteValue > 10) {
                    rightPaddingValue -= dx.toInt()
                    rightPaddingValue = if(rightPaddingValue < 0) 0
                    else if(rightPaddingValue > EnvironmentSingleton.instance.mScreenWidth - mSkbRoot.width) {
                        EnvironmentSingleton.instance.mScreenWidth - mSkbRoot.width
                    } else rightPaddingValue
                    initialTouchX = event.rawX
                    mSkbRoot.rightPadding = rightPaddingValue
                }
                if(dy.absoluteValue > 10){
                    bottomPaddingValue -= dy.toInt()
                    bottomPaddingValue = if(bottomPaddingValue < 0) 0 else bottomPaddingValue
                    initialTouchY = event.rawY
                    mSkbRoot.bottomPadding = bottomPaddingValue
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                mBottomPaddingKey.setValue(mSkbRoot.bottomPadding)
                mRightPaddingKey.setValue(mSkbRoot.rightPadding)
                return true
            }
            else -> return false
        }
    }

    // updateTheme duplicate removed

    // onClick duplicate removed

    /**
     * 响应软键盘按键的处理函数。在软键盘集装箱SkbContainer中responseKeyEvent（）的调用。
     * 软键盘集装箱SkbContainer的responseKeyEvent（）在自身类中调用。
     */
    override fun responseKeyEvent(sKey: SoftKey) {
        val keyCode = sKey.code
        if (sKey.isKeyCodeKey) {  // 系统的keycode,单独处理
            mImeState = ImeState.STATE_INPUT
            val rimeSchema = Kernel.getCurrentRimeSchema()
            val metaState = if(rimeSchema in  listOf(CustomConstant.SCHEMA_ZH_T9, CustomConstant.SCHEMA_ZH_STROKE,
                    CustomConstant.SCHEMA_ZH_DOUBLE_LX17))KeyEvent.META_CAPS_LOCK_ON else 0
            val keyEvent = KeyEvent(0, 0, KeyEvent.ACTION_UP, keyCode, 0, metaState, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_SOFT_KEYBOARD)
            processKey(keyEvent)
        } else if (sKey.isUserDefKey || sKey.isUniStrKey) { // 是用户定义的keycode
            if (isDirectEnglish) {
                directEnglishBuffer.setLength(0)
                if (!DecodingInfo.isCandidatesListEmpty) resetToIdleState()
            } else if (!DecodingInfo.isAssociate && !DecodingInfo.isCandidatesListEmpty) {
                // Commit active candidate cleanly across CN/EN/JP without trailing space before punctuation
                chooseAndUpdate(appendAutoSpace = false)
            }
            if (InputModeSwitcherManager.USER_DEF_KEYCODE_SYMBOL_3 == keyCode) {  // 点击标点按钮
                KeyboardManager.instance.switchKeyboard(KeyboardManager.KeyboardType.SYMBOL)
                (KeyboardManager.instance.currentContainer as? SymbolContainer)?.setSymbolsView()
            } else  if (InputModeSwitcherManager.USER_DEF_KEYCODE_EMOJI_4 == keyCode) {  // 点击表情按钮
                onSettingsMenuClick(SkbMenuMode.Emojicon)
            } else  if (InputModeSwitcherManager.USER_DEF_KEYCODE_SHIFT_1 == keyCode) {
                if(InputModeSwitcherManager.isChineseT9){
                    InputModeSwitcherManager.switchModeForUserKey(InputModeSwitcherManager.USER_DEF_KEYCODE_NUMBER_5)
                } else  if(InputModeSwitcherManager.isNumberSkb){
                    InputModeSwitcherManager.switchModeForUserKey(InputModeSwitcherManager.USER_DEF_KEYCODE_RETURN_6)
                } else {
                    InputModeSwitcherManager.switchModeForUserKey(keyCode)
                }
            } else if ( keyCode in InputModeSwitcherManager.USER_DEF_KEYCODE_RETURN_6 .. InputModeSwitcherManager.USER_DEF_KEYCODE_SHIFT_1) {
                InputModeSwitcherManager.switchModeForUserKey(keyCode)
            } else if ( keyCode in InputModeSwitcherManager.USER_DEF_KEYCODE_PASTE .. InputModeSwitcherManager.USER_DEF_KEYCODE_CUT) {
                commitTextEditMenu(KeyPreset.textEditMenuPreset[keyCode])
            } else if ( keyCode == InputModeSwitcherManager.USER_DEF_KEYCODE_MOVE_START) {
                service.setSelection(0, if(hasSelection) selEnd else 0)
            } else if ( keyCode == InputModeSwitcherManager.USER_DEF_KEYCODE_MOVE_END) {
                if(hasSelection) {
                    val start =  selStart
                    commitTextEditMenu(KeyPreset.textEditMenuPreset[InputModeSwitcherManager.USER_DEF_KEYCODE_SELECT_ALL])
                    this.postDelayed(50) { service.setSelection(start, selEnd) }
                } else {
                    commitTextEditMenu(KeyPreset.textEditMenuPreset[InputModeSwitcherManager.USER_DEF_KEYCODE_SELECT_ALL])
                    service.sendCombinationKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT)
                }
            } else if ( keyCode == InputModeSwitcherManager.USER_DEF_KEYCODE_SELECT_MODE) {
                hasSelection = !hasSelection
                if(!hasSelection)service.sendCombinationKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT)
            } else if ( keyCode == InputModeSwitcherManager.USER_DEF_KEYCODE_SELECT_ALL) {
                hasSelectionAll = !hasSelectionAll
                if(!hasSelectionAll) service.sendCombinationKeyEvents(KeyEvent.KEYCODE_DPAD_RIGHT)
                else commitTextEditMenu(KeyPreset.textEditMenuPreset[keyCode])
            }else if(sKey.keyLabel.isNotBlank()){
                if(SymbolPreset.containsKey(sKey.keyLabel))commitPairSymbol(sKey.keyLabel)
                else commitText(sKey.keyLabel)
            }
            if(mImeState != ImeState.STATE_IDLE) resetToIdleState()
        }
    }


    private var textBeforeCursor:String = ""

    /**
     * 响应软键盘长按键的处理函数。在软键盘集装箱SkbContainer中responseKeyEvent（）的调用。
     * 软键盘集装箱SkbContainer的responseKeyEvent（）在自身类中调用。
     */
    override fun responseLongKeyEvent(result:Pair<PopupMenuMode, String>) {
        if (result.first != PopupMenuMode.None) {
            if (isDirectEnglish) {
                directEnglishBuffer.setLength(0)
                if (!DecodingInfo.isCandidatesListEmpty) resetToIdleState()
            } else if (!DecodingInfo.isAssociate && !DecodingInfo.isCandidatesListEmpty) {
                chooseAndUpdate(appendAutoSpace = false)
            }
        }
        when(result.first){
            PopupMenuMode.Text -> {
                if(SymbolPreset.containsKey(result.second))commitPairSymbol(result.second)
                else commitText(result.second)
            }
            PopupMenuMode.SwitchIME -> InputMethodUtil.showPicker(service)
            PopupMenuMode.EMOJI -> {
                onSettingsMenuClick(SkbMenuMode.Emojicon)
            }
            PopupMenuMode.EnglishCell -> {
                getInstance().input.abcSearchEnglishCell.setValue(!getInstance().input.abcSearchEnglishCell.getValue())
                KeyboardManager.instance.switchKeyboard()
            }
            PopupMenuMode.Clear -> {
                if(isAddPhrases) mAddPhrasesLayout.clearPhrasesContent()
                else {
                    val clearText = service.getTextBeforeCursor(1).toString()
                    if(clearText.isNotEmpty()){
                        textBeforeCursor = clearText
                        service.deleteSurroundingText(1000)
                    }
                }
            }
            PopupMenuMode.Revertl -> {
                commitText(textBeforeCursor)
                textBeforeCursor = ""
            }
            PopupMenuMode.Enter ->  commitText("\n") // 长按回车键
            else -> {}
        }
        if(result.first == PopupMenuMode.Text && mImeState != ImeState.STATE_PREDICT) resetToPredictState()
        else if(result.first != PopupMenuMode.None && mImeState != ImeState.STATE_IDLE) resetToIdleState()
    }

    override fun responseHandwritingResultEvent(words: Array<CandidateListItem>) {
        DecodingInfo.isAssociate = false
        DecodingInfo.cacheCandidates(words)
        mImeState = ImeState.STATE_INPUT
        updateCandidateBar()
    }

    /**
     * 按键处理函数
     */
    fun processKey(event: KeyEvent): Boolean {
        // 功能键处理
        if (processFunctionKeys(event)) return true
        val result = if (isDirectEnglish) {
            processDirectEnglishKey(event)
        } else if (InputModeSwitcherManager.isEnglish || InputModeSwitcherManager.isChinese || InputModeSwitcherManager.isJapanese) { // 中文、英语(Rime)、日语(Rime)输入模式
            processInput(event)
        } else { // 数字、符号处理
            processEnglishKey(event)
        }
        return result
    }

    /**
     * Direct English mode: letters commit immediately (zero modal composing lock-in),
     * while non-blocking dictionary suggestions appear in the candidate bar.
     */
    private fun processDirectEnglishKey(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        var keyChar = KeyEventUnicodeCompat.resolveUnicodeChar(event)
        val label = keyChar.toChar().toString()
        if (keyCode == KeyEvent.KEYCODE_DEL) {
            sendKeyEvent(keyCode)
            if (directEnglishBuffer.isNotEmpty()) {
                directEnglishBuffer.deleteCharAt(directEnglishBuffer.length - 1)
                if (directEnglishBuffer.isEmpty()) {
                    resetToIdleState()
                } else {
                    DecodingInfo.deleteAction()
                    DecodingInfo.updateDecodingCandidate()
                    updateCandidateBar()
                }
            } else if (mImeState != ImeState.STATE_IDLE) {
                resetToIdleState()
            }
            return true
        } else if (keyCode in (KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z)) {
            val isUpper = !InputModeSwitcherManager.isEnglishLower
            val lowerChar = (keyCode - KeyEvent.KEYCODE_A + 'a'.code).toChar()
            val outChar = if (isUpper) lowerChar.uppercaseChar() else lowerChar
            commitText(outChar.toString())
            directEnglishBuffer.append(outChar)
            val suggestionEvent = KeyEvent(
                event.downTime, event.eventTime, KeyEvent.ACTION_UP, keyCode, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_SOFT_KEYBOARD
            )
            DecodingInfo.inputAction(suggestionEvent)
            DecodingInfo.updateDecodingCandidate()
            mImeState = ImeState.STATE_INPUT
            updateCandidateBar()
            InputModeSwitcherManager.unshiftIfTemporaryUpper()
            return true
        } else if (keyCode == KeyEvent.KEYCODE_APOSTROPHE && directEnglishBuffer.isNotEmpty()) {
            commitText("'")
            directEnglishBuffer.append('\'')
            return true
        } else {
            directEnglishBuffer.setLength(0)
            if (mImeState != ImeState.STATE_IDLE || !DecodingInfo.isCandidatesListEmpty) {
                resetToIdleState()
            }
            return if (keyCode != 0) {
                sendKeyEvent(keyCode)
                true
            } else if (label.isNotEmpty()) {
                if (SymbolPreset.containsKey(label)) commitPairSymbol(label)
                else commitText(label)
                true
            } else false
        }
    }

    /**
     * 英文/数字非智能直输处理函数
     */
    private fun processEnglishKey(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        var keyChar = KeyEventUnicodeCompat.resolveUnicodeChar(event)
        val lable = keyChar.toChar().toString()
        if (keyCode == KeyEvent.KEYCODE_DEL) {
            sendKeyEvent(keyCode)
            if(mImeState != ImeState.STATE_IDLE) resetToIdleState()
            return true
        } else if(keyCode in (KeyEvent.KEYCODE_A .. KeyEvent.KEYCODE_Z) ){
            if (!InputModeSwitcherManager.isEnglishLower && !InputModeSwitcherManager.isJapaneseLower) keyChar = keyChar - 'a'.code + 'A'.code
            commitText(keyChar.toChar().toString())
            InputModeSwitcherManager.unshiftIfTemporaryUpper()
            return true
        } else if (keyCode != 0) {
            sendKeyEvent(keyCode)
            if(mImeState != ImeState.STATE_IDLE) resetToIdleState()
            return true
        } else if (lable.isNotEmpty()) {
            if(SymbolPreset.containsKey(lable))commitPairSymbol(lable)
            else commitText(lable)
            return true
        }
        return false
    }

    /**
     * 功能键处理函数
     */
    private fun processFunctionKeys(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (service.isInputViewShown) {
                requestHideSelf()
                return true
            }
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_SPACE) {
            if (isDirectEnglish) {
                directEnglishBuffer.setLength(0)
                if (mImeState != ImeState.STATE_IDLE || !DecodingInfo.isCandidatesListEmpty) resetToIdleState()
                sendKeyEvent(keyCode)
                return true
            }
            when {
                DecodingInfo.isFinish -> {
                    sendKeyEvent(keyCode)
                    if (mImeState != ImeState.STATE_IDLE) resetToIdleState()
                }
                DecodingInfo.isAssociate -> {
                    if (mSkbCandidatesBarView.isActiveCand() && !DecodingInfo.isCandidatesListEmpty) {
                        chooseAndUpdate()
                    } else {
                        sendKeyEvent(keyCode)
                    }
                    if (mImeState != ImeState.STATE_IDLE) resetToIdleState()
                }
                else -> chooseAndUpdate(appendAutoSpace = true)
            }
            return true
        } else if (keyCode == KeyEvent.KEYCODE_CLEAR) {
            directEnglishBuffer.setLength(0)
            if(mImeState != ImeState.STATE_IDLE || !DecodingInfo.isCandidatesListEmpty) resetToIdleState()
            return true
        } else if (keyCode == KeyEvent.KEYCODE_ENTER) {
            if (isDirectEnglish) {
                directEnglishBuffer.setLength(0)
                if (mImeState != ImeState.STATE_IDLE || !DecodingInfo.isCandidatesListEmpty) resetToIdleState()
                sendKeyEvent(keyCode)
                return true
            }
            if (DecodingInfo.isFinish || DecodingInfo.isAssociate) {
                sendKeyEvent(keyCode)
            } else if (!DecodingInfo.isCandidatesListEmpty && getInstance().input.compositionEnterSelectsFirstCandidate.getValue()) {
                chooseAndUpdate(mSkbCandidatesBarView.getActiveCandNo(), appendAutoSpace = false)
            } else {
                commitDecInfoText(DecodingInfo.composingStrForCommit, appendAutoSpace = false)
            }
            if(mImeState != ImeState.STATE_IDLE) resetToIdleState()
            return true
        } else if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (!isDirectEnglish && !DecodingInfo.isFinish && !DecodingInfo.isAssociate && !DecodingInfo.isCandidatesListEmpty) {
                // Cycle active candidate during composing (works for both Spacebar swipe and hardware D-pad)
                mSkbCandidatesBarView.updateActiveCandidateNo(keyCode)
            } else {
                if (isDirectEnglish) {
                    directEnglishBuffer.setLength(0)
                    if (mImeState != ImeState.STATE_IDLE || !DecodingInfo.isCandidatesListEmpty) resetToIdleState()
                }
                sendKeyEvent(keyCode)
            }
            return true
        }
        return false
    }

    /**
     * 按键处理函数
     */
    private fun processInput(event: KeyEvent): Boolean {
        val keyCode = event.keyCode
        val keyChar = KeyEventUnicodeCompat.resolveUnicodeChar(event)
        val lable = keyChar.toChar().toString()
        if (keyCode == KeyEvent.KEYCODE_DEL) {
            if (DecodingInfo.isFinish || DecodingInfo.isAssociate) {
                sendKeyEvent(keyCode)
                if(mImeState != ImeState.STATE_IDLE) resetToIdleState()
            } else {
                DecodingInfo.deleteAction()
                updateCandidate()
            }
            return true
        } else if (keyCode in KeyEvent.KEYCODE_1..KeyEvent.KEYCODE_9 &&
            !DecodingInfo.isCandidatesListEmpty &&
            !DecodingInfo.isAssociate &&
            Kernel.getCurrentRimeSchema() !in listOf(
                CustomConstant.SCHEMA_ZH_T9,
                CustomConstant.SCHEMA_ZH_STROKE,
                CustomConstant.SCHEMA_ZH_DOUBLE_LX17
            )
        ) {
            val candIdx = keyCode - KeyEvent.KEYCODE_1
            if (candIdx < DecodingInfo.candidateSize) {
                chooseAndUpdate(candIdx, appendAutoSpace = InputModeSwitcherManager.isEnglish)
                return true
            }
        }
        if ((Character.isLetterOrDigit(keyChar) && keyCode != KeyEvent.KEYCODE_0) || keyCode == KeyEvent.KEYCODE_APOSTROPHE || keyCode == KeyEvent.KEYCODE_SEMICOLON){
            DecodingInfo.inputAction(event)
            updateCandidate()
            return true
        } else if (keyCode != 0) {
            if (!DecodingInfo.isCandidatesListEmpty && !DecodingInfo.isAssociate) {
                chooseAndUpdate(appendAutoSpace = false)
            }
            sendKeyEvent(keyCode)
            if(mImeState != ImeState.STATE_IDLE) resetToIdleState()
            return true
        } else if(lable.isNotEmpty()) {
            if (!DecodingInfo.isCandidatesListEmpty && !DecodingInfo.isAssociate) {
                chooseAndUpdate(appendAutoSpace = false)
            }
            if(SymbolPreset.containsKey(lable))commitPairSymbol(lable)
            else commitText(lable)
            return true
        }
        return false
    }

    /**
     * 重置到空闲状态
     */
    fun resetToIdleState() {
        directEnglishBuffer.setLength(0)
        pendingAssociateRunnable?.let { removeCallbacks(it) }
        pendingAssociateRunnable = null
        resetCandidateWindow()
        if(hasSelectionAll) hasSelectionAll = false
        mImeState = ImeState.STATE_IDLE
    }

    /**
     * 切换到联想状态
     */
    private fun resetToPredictState() {
        directEnglishBuffer.setLength(0)
        resetCandidateWindow()
        mImeState = ImeState.STATE_PREDICT
    }

    /**
     * 选择候选词，并根据条件是否进行下一步的预报。
     * @param candId 选择索引
     */
    fun chooseAndUpdate(candId: Int = mSkbCandidatesBarView.getActiveCandNo(), appendAutoSpace: Boolean = true) {
        val candidate = DecodingInfo.getCandidate(candId)
        if (isDirectEnglish && candidate != null) {
            val typed = directEnglishBuffer.toString()
            if (typed.isNotEmpty()) {
                val before = service.getTextBeforeCursor(typed.length)
                if (before.endsWith(typed)) {
                    service.deleteSurroundingText(typed.length)
                }
            }
            val replacement = if (typed.isNotEmpty() && typed[0].isUpperCase() && typed.drop(1).all { it.isLowerCase() }) {
                candidate.text.replaceFirstChar { it.uppercaseChar() }
            } else if (typed.length > 1 && typed.all { it.isUpperCase() }) {
                candidate.text.uppercase()
            } else {
                candidate.text
            }
            commitText(replacement)
            if (appendAutoSpace && getInstance().input.abcSpaceAuto.getValue() && StringUtils.isEnglishWord(replacement)) {
                service.commitText(" ")
            }
            directEnglishBuffer.setLength(0)
            resetToIdleState()
            return
        }
        if(candidate?.comment == "📋"){  // 处理剪贴板、常用语或英文原始词
            commitDecInfoText(candidate.text, appendAutoSpace = appendAutoSpace, forceAutoSpaceEligible = true)
            if(mImeState != ImeState.STATE_PREDICT)resetToPredictState()
        } else {
            val choice = DecodingInfo.chooseDecodingCandidate(candId)
            if (DecodingInfo.isEngineFinish || DecodingInfo.isAssociate) {  // 选择的候选词上屏
                commitDecInfoText(choice, appendAutoSpace = appendAutoSpace)
                KeyboardManager.instance.switchKeyboard(InputModeSwitcherManager.skbLayout)
                (KeyboardManager.instance.currentContainer as? T9TextContainer)?.updateSymbolListView()
                if(mImeState != ImeState.STATE_PREDICT)resetToPredictState()
            } else {  // 不上屏，继续选择
                if (!DecodingInfo.isFinish) {
                    if ((InputModeSwitcherManager.isEnglish && !isDirectEnglish) || InputModeSwitcherManager.isJapanese) {
                        setComposingText(DecodingInfo.composingStrForCommit)
                    }
                    updateCandidateBar()
                    (KeyboardManager.instance.currentContainer as? T9TextContainer)?.updateSymbolListView()
                } else {
                    if(mImeState != ImeState.STATE_IDLE) resetToIdleState()
                }
            }
        }
    }

    /**
     * 刷新候选词，重新从词库进行获取。
     */
    private fun updateCandidate() {
        DecodingInfo.updateDecodingCandidate()
        if (!DecodingInfo.isFinish) {
            updateCandidateBar()
            (KeyboardManager.instance.currentContainer as? T9TextContainer)?.updateSymbolListView()
        } else {
            if(mImeState != ImeState.STATE_IDLE) resetToIdleState()
        }
        if ((InputModeSwitcherManager.isEnglish && !isDirectEnglish) || InputModeSwitcherManager.isJapanese) {
            setComposingText(DecodingInfo.composingStrForCommit)
        }
    }

    /**
     * 显示候选词视图
     */
    fun updateCandidateBar() {
        mSkbCandidatesBarView.showCandidates()
    }

    /**
     * 重置候选词区域
     */
    private fun resetCandidateWindow() {
        DecodingInfo.reset()
        updateCandidateBar()
        (KeyboardManager.instance.currentContainer as? T9TextContainer)?.updateSymbolListView()
    }

    /**
     * 当用户选择了候选词或者在候选词视图滑动了手势时的通知输入法。实现了候选词视图的监听器CandidateViewListener，
     * 有选择候选词的处理函数、隐藏键盘的事件
     */
    inner class ChoiceNotifier internal constructor() : CandidateViewListener {
        override fun onClickChoice(choiceId: Int) {
            DevicesUtils.tryPlayKeyDown()
            DevicesUtils.tryVibrate(KeyboardManager.instance.currentContainer)
            chooseAndUpdate(choiceId)
        }

        override fun onClickMore(level: Int) {
            if (level == 0) {
                onSettingsMenuClick(SkbMenuMode.CandidatesMore)
            } else {
                KeyboardManager.instance.switchKeyboard()
                (KeyboardManager.instance.currentContainer as? T9TextContainer)?.updateSymbolListView()
            }
        }

        override fun onClickMenu(skbMenuMode: SkbMenuMode) {
            onSettingsMenuClick(skbMenuMode)
        }

        override fun onClickClearCandidate() {
            if(mImeState != ImeState.STATE_IDLE) resetToIdleState()
            KeyboardManager.instance.switchKeyboard()
        }

        override fun onClickClearClipBoard() {
            DataBaseKT.instance.clipboardDao().deleteAll()
            (KeyboardManager.instance.currentContainer as? ClipBoardContainer)?.showClipBoardView(SkbMenuMode.ClipBoard)
        }

        override fun onClickComposing() {
            val raw = DecodingInfo.composingStrForCommit
            if (raw.isNotEmpty() && !isDirectEnglish) {
                DevicesUtils.tryPlayKeyDown()
                DevicesUtils.tryVibrate(KeyboardManager.instance.currentContainer)
                commitDecInfoText(raw, appendAutoSpace = false)
                resetToIdleState()
            }
        }
    }

    fun onSettingsMenuClick(skbMenuMode: SkbMenuMode, extra:Phrase? = null) {
        when (skbMenuMode) {
            SkbMenuMode.AddPhrases -> {
                isAddPhrases = true
                KeyboardManager.instance.switchKeyboard(InputModeSwitcherManager.skbImeLayout)
                initView(context)
                if(extra != null) {
                    DataBaseKT.instance.phraseDao().deleteByContent(extra.content)
                    mAddPhrasesLayout.setExtraData(extra)
                }
            }
            else ->onSettingsMenuClick(this, skbMenuMode)
        }
        mSkbCandidatesBarView.initMenuView()
    }


    /**
     * 输入法状态: 空闲，输入，联想
     */
    enum class ImeState {
        STATE_IDLE, STATE_INPUT, STATE_PREDICT
    }

    /**
     * 选择拼音
     */
    fun selectPrefix(position: Int) {
        // 播放按键声音和震动
        DevicesUtils.tryPlayKeyDown()
        DevicesUtils.tryVibrate(this)
        DecodingInfo.selectPrefix(position)
        updateCandidate()
    }

    //常用符号、剪切板
    fun showSymbols(symbols: Array<String>) {
        mImeState = ImeState.STATE_INPUT
        val list = symbols.map { symbol-> CandidateListItem("📋", symbol) }.toTypedArray()
        DecodingInfo.cacheCandidates(list)
        DecodingInfo.isAssociate = true
        updateCandidateBar()
    }

    fun requestHideSelf() {
        // 同步请求系统收起，并确保副屏窗口被关闭
        service.forceHideKeyboard()
    }

    fun requestDualScreenPlacementRefresh() {
        service.requestRefreshKeyboardPlacement()
    }

    /**
     * 模拟按键点击
     */
    private fun sendKeyEvent(keyCode: Int) {
        if(isAddPhrases){
            mAddPhrasesLayout.sendKeyEvent(keyCode)
            when(keyCode){
                KeyEvent.KEYCODE_ENTER ->{
                    isAddPhrases = false
                    initView(context)
                    onSettingsMenuClick(SkbMenuMode.Phrases)
                }
            }
        } else if(keyCode == KeyEvent.KEYCODE_ENTER) {
            service.sendEnterKeyEvent()
        } else if(keyCode in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) {
            service.sendCombinationKeyEvents(keyCode, shift = hasSelection)
            if(hasSelectionAll) hasSelectionAll = false
        } else {
            service.sendCombinationKeyEvents(keyCode)
        }
    }

    /**
     * 向输入框提交预选词
     */
    private fun setComposingText(text: CharSequence) {
        if(!isAddPhrases)service.setComposingText(text)
    }

    /**
     * 发送字符串给编辑框
     */
    private fun commitText(text: String) {
        if(isAddPhrases) mAddPhrasesLayout.commitText(text)
        else service.commitText(StringUtils.converted2FlowerTypeface(text))
    }

    /**
     * 发送成对符号给编辑框
     */
    private fun commitPairSymbol(text: String) {
        if(isAddPhrases) {
            mAddPhrasesLayout.commitText(text)
        } else {
            if(getInstance().input.symbolPairInput.getValue()) {
                service.commitText(text + SymbolPreset[text]!!)
                service.sendCombinationKeyEvents(KeyEvent.KEYCODE_DPAD_LEFT)
            } else service.commitText(text)
        }
    }

    /**
     * 发送成对符号给编辑框
     */
    private fun commitTextEditMenu(id:Int?) {
        if(id != null)service.commitTextEditMenu(id)
    }

    /**
     * 发送指令给编辑框
     */
    fun performEditorAction(editorAction:Int) {
        service.performEditorAction(editorAction)
    }


    /**
     * 发送候选词字符串给编辑框
     */
    private fun commitDecInfoText(
        resultText: String?,
        appendAutoSpace: Boolean = true,
        forceAutoSpaceEligible: Boolean = false
    ) {
        if(resultText == null) return
        if(isAddPhrases){
            mAddPhrasesLayout.commitText(resultText)
        } else {
            service.commitText(StringUtils.converted2FlowerTypeface(resultText))
            if (appendAutoSpace &&
                InputModeSwitcherManager.isEnglish &&
                (DecodingInfo.isEngineFinish || forceAutoSpaceEligible) &&
                getInstance().input.abcSpaceAuto.getValue() &&
                StringUtils.isEnglishWord(resultText)
            ) {
                service.commitText(" ")
            }
        }
    }

    private fun initNavbarBackground(service: ImeService) {
        // 仅在主屏 IME 窗口上调整系统栏位，避免副屏 Presentation 误改主屏窗口或覆写主屏导航栏高度
        service.window?.window?.also {
            WindowCompat.setDecorFitsSystemWindows(it, false)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R){
                @Suppress("DEPRECATION")
                it.navigationBarColor = Color.TRANSPARENT
            } else {
                it.insetsController?.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                it.insetsController?.hide(WindowInsets.Type.navigationBars())
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) it.isNavigationBarContrastEnforced = false
        }
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            if (!isSecondary) {
                EnvironmentSingleton.instance.systemNavbarWindowsBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
                val fullDisplayKeyboardEnable = getInstance().internal.fullDisplayKeyboardEnable.getValue()
                mLlKeyboardBottomHolder.minimumHeight = if(EnvironmentSingleton.instance.keyboardModeFloat)  0
                else if(fullDisplayKeyboardEnable) EnvironmentSingleton.instance.heightForFullDisplayBar + EnvironmentSingleton.instance.systemNavbarWindowsBottom
                else  EnvironmentSingleton.instance.systemNavbarWindowsBottom
            }
            insets
        }
    }

    @SuppressLint("SimpleDateFormat")
    fun onStartInputView(editorInfo: EditorInfo, restarting: Boolean) {
        InputModeSwitcherManager.requestInputWithSkb(editorInfo)
        KeyboardManager.instance.switchKeyboard()
        resetToIdleState()
        if(!restarting) {
            if (getInstance().clipboard.clipboardSuggestion.getValue()) {
                val lastClipboardTime = getInstance().internal.clipboardUpdateTime.getValue()
                if (System.currentTimeMillis() - lastClipboardTime <= clipboardItemTimeout * 1000) {
                    val lastClipboardContent = getInstance().internal.clipboardUpdateContent.getValue()
                    if (lastClipboardContent.isNotBlank()) {
                        showSymbols(arrayOf(lastClipboardContent))
                        getInstance().internal.clipboardUpdateTime.setValue(0L)
                    }
                }
            }
        }
    }

    fun onWindowShown() {
        chinesePrediction = getInstance().input.chinesePrediction.getValue()
    }

    fun onWindowHidden() {
        if(isAddPhrases){
            isAddPhrases = false
            mAddPhrasesLayout.addPhrasesHandle()
            initView(context)
        }
        if(mImeState != ImeState.STATE_IDLE) resetToIdleState()
    }

    private var selStart = 0
    private var selEnd = 0
    private var oldCandidatesEnd = 0
    fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesEnd: Int) {
        selStart = newSelStart; selEnd = newSelEnd
        // In Direct English, clear suggestion buffer if user moved selection externally
        if (isDirectEnglish && directEnglishBuffer.isNotEmpty()) {
            if (newSelStart != newSelEnd) {
                resetToIdleState()
            } else {
                val before = service.getTextBeforeCursor(directEnglishBuffer.length)
                if (!before.endsWith(directEnglishBuffer.toString())) {
                    resetToIdleState()
                }
            }
        }
        // Only abort English/Japanese Rime composing when the editor actually tracks composing spans
        // (candidatesEnd >= 0) and the cursor jumped externally; ignore -1 reported by WebView/terminals.
        if (candidatesEnd >= 0 &&
            oldCandidatesEnd == candidatesEnd &&
            (newSelStart != oldSelStart || newSelEnd != oldSelEnd) &&
            ((InputModeSwitcherManager.isEnglish && !isDirectEnglish) || InputModeSwitcherManager.isJapanese) &&
            !DecodingInfo.isCandidatesListEmpty &&
            !DecodingInfo.isAssociate
        ) {
            service.finishComposingText()
            resetToPredictState()
        }
        if(oldSelStart != oldSelEnd || newSelStart != newSelEnd)return
        oldCandidatesEnd = candidatesEnd
        if ((chinesePrediction && InputModeSwitcherManager.isChinese && mImeState != ImeState.STATE_IDLE) || InputModeSwitcherManager.isNumberSkb) {
            pendingAssociateRunnable?.let { removeCallbacks(it) }
            val runnable = Runnable {
                val textBeforeCursor = service.getTextBeforeCursor(100)
                if (textBeforeCursor.isNotBlank()) {
                    val expressionEnd = CustomEngine.parseExpressionAtEnd(textBeforeCursor)
                    if (!expressionEnd.isNullOrBlank()) {
                        if (expressionEnd.length < 100) {
                            val result = CustomEngine.expressionCalculator(textBeforeCursor, expressionEnd)
                            if (result.isNotEmpty()) showSymbols(result)
                        }
                    } else if (StringUtils.isChineseEnd(textBeforeCursor)) {
                        DecodingInfo.isAssociate = true
                        DecodingInfo.getAssociateWord(
                            if (textBeforeCursor.length > 10) textBeforeCursor.substring(textBeforeCursor.length - 10) else textBeforeCursor
                        )
                        updateCandidate()
                        updateCandidateBar()
                    }
                }
            }
            pendingAssociateRunnable = runnable
            postDelayed(runnable, 60L)
        }
    }
}