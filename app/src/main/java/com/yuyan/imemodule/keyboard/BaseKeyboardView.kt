package com.yuyan.imemodule.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.TextUtils
import android.view.GestureDetector
import android.view.GestureDetector.SimpleOnGestureListener
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import com.yuyan.imemodule.data.theme.ThemeManager
import com.yuyan.imemodule.entity.keyboard.SoftKey
import com.yuyan.imemodule.entity.keyboard.SoftKeyboard
import com.yuyan.imemodule.manager.InputModeSwitcherManager
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.prefs.behavior.KeyboardSymbolSlideUpMod
import com.yuyan.imemodule.prefs.behavior.PopupMenuMode
import com.yuyan.imemodule.service.DecodingInfo
import com.yuyan.imemodule.singleton.EnvironmentSingleton
import com.yuyan.imemodule.utils.DevicesUtils
import com.yuyan.imemodule.view.popup.PopupComponent
import com.yuyan.imemodule.view.popup.PopupComponent.Companion.get
import android.util.Log
import android.util.SparseArray
import kotlin.math.abs
import kotlin.math.absoluteValue

/**
 * 键盘根布局
 *
 * 由于之前键盘体验问题，当前基于Android内置键盘[android.inputmethodservice.KeyboardView]进行调整开发。
 */
open class BaseKeyboardView(mContext: Context?) : View(mContext) {
    private val popupComponent: PopupComponent = get()
    protected var mSoftKeyboard: SoftKeyboard? = null
    private var mCurrentKey: SoftKey? = null
    private var mGestureDetector: GestureDetector? = null
    private var mLongPressKey = false
    private var mAbortKey = false
    private var mHandler: Handler? = null
    protected var mDrawPending = false
    protected var mService: InputView? = null
    fun setResponseKeyEvent(service: InputView) {
        mService = service
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        initGestureDetector()
        if (mHandler == null) {
            mHandler = object : Handler(Looper.getMainLooper()) {
                override fun handleMessage(msg: Message) {
                    when (msg.what) {
                        MSG_REPEAT -> {
                            Log.d(TAG, "MSG_REPEAT received")
                            if (repeatKey()) {
                                val repeat = Message.obtain(this, MSG_REPEAT)
                                sendMessageDelayed(repeat, REPEAT_INTERVAL)
                            }
                        }

                        MSG_LONGPRESS -> {
                            Log.d(TAG, "MSG_LONGPRESS received")
                            openPopupIfRequired()
                        }
                    }
                }
            }
        }
    }

    private fun initGestureDetector() {
        if (mGestureDetector == null) {
            mGestureDetector = GestureDetector(context, object : SimpleOnGestureListener() {
                override fun onScroll(downEvent: MotionEvent?, currentEvent: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                    if(mLongPressKey && mCurrentKey?.getkeyLabel()?.isNotBlank() == true){
                        popupComponent.changeFocus(currentEvent.x - downEvent!!.x, currentEvent.y - downEvent.y)
                    } else {
                        dispatchGestureEvent(downEvent, currentEvent, distanceX, distanceY)
                    }
                    return true
                }
                override fun onDown(e: MotionEvent): Boolean {
                    currentDistanceY = 0f
                    return super.onDown(e)
                }
            })
            mGestureDetector!!.setIsLongpressEnabled(false)
        }
    }

    fun invalidateKey() {
        mDrawPending = true
        invalidate()
    }

    open fun onBufferDraw() {}
    private fun openPopupIfRequired() {
        Log.d(TAG, "openPopupIfRequired() called")
        if(mCurrentKey != null) {
            val softKey = mCurrentKey!!
            Log.d(TAG, "Current key: code=${softKey.code}, label='${softKey.getkeyLabel()}'")
            val keyboardSymbol = ThemeManager.prefs.keyboardSymbol.getValue()

            if (softKey.getkeyLabel().isNotBlank() && softKey.code != InputModeSwitcherManager.USER_DEF_KEYCODE_EMOJI_8 ) {
                val keyLabel = if (InputModeSwitcherManager.isEnglishLower || InputModeSwitcherManager.isJapaneseLower ||
                    ((InputModeSwitcherManager.isEnglishUpperCase || InputModeSwitcherManager.isJapaneseUpperCase) && !DecodingInfo.isCandidatesListEmpty))
                    softKey.keyLabel.lowercase()  else softKey.keyLabel
                val designPreset = setOf("，", "。", ",", ".")
                val smallLabel = if(designPreset.any { it == keyLabel } || !keyboardSymbol) "" else softKey.getmKeyLabelSmall()
                val bounds = Rect(softKey.mLeft, softKey.mTop, softKey.mRight, softKey.mBottom)
                popupComponent.showKeyboard(keyLabel, smallLabel, bounds)
                mLongPressKey = true
            } else if (softKey.code == InputModeSwitcherManager.USER_DEF_KEYCODE_LANG_2 ||
                softKey.code == InputModeSwitcherManager.USER_DEF_KEYCODE_EMOJI_8 ||
                    softKey.code == InputModeSwitcherManager.USER_DEF_KEYCODE_SHIFT_1 ||
                softKey.code == InputModeSwitcherManager.USER_DEF_KEYCODE_CURSOR_DIRECTION_9 ||
                softKey.code == KeyEvent.KEYCODE_DEL || softKey.code == KeyEvent.KEYCODE_ENTER){
                val bounds = Rect(softKey.mLeft, softKey.mTop, softKey.mRight, softKey.mBottom)
                popupComponent.showKeyboardMenu(softKey, bounds, currentDistanceY)
                mLongPressKey = true
            } else {
                mAbortKey = true
                mCurrentKey?.onReleased()
                popupComponent.dismissPopup()
                invalidateKey()
            }
        } else {
            Log.w(TAG, "mCurrentKey is null in openPopupIfRequired")
        }
    }

    private data class PointerState(
        val key: SoftKey?,
        var longPressed: Boolean = false,
        var aborted: Boolean = false
    )

    private val activePointers = SparseArray<PointerState>()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(me: MotionEvent): Boolean {
        if (me.pointerCount == 1) {
            val gdConsumed = mGestureDetector!!.onTouchEvent(me)
            if (gdConsumed) {
                return true
            }
        }
        when (val action = me.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val actionIndex = me.actionIndex
                val pointerId = me.getPointerId(actionIndex)
                val x = me.getX(actionIndex)
                val y = me.getY(actionIndex)
                val key = getKeyIndices(x.toInt(), y.toInt())
                // If another thumb is already down, cancel its pending long-press/repeat so rapid
                // two-thumb typing never triggers accidental popups.
                if (activePointers.size() > 0) {
                    removeMessages()
                }
                activePointers.put(pointerId, PointerState(key))
                mCurrentKey = key
                mAbortKey = false
                mLongPressKey = false
                if (key != null) {
                    DevicesUtils.tryPlayKeyDown(key.code)
                    DevicesUtils.tryVibrate(this)
                    if (activePointers.size() == 1) {
                        if (key.repeatable()) {
                            val msg = mHandler!!.obtainMessage(MSG_REPEAT)
                            mHandler!!.sendMessageDelayed(msg, REPEAT_START_DELAY)
                        }
                        val timeout = AppPrefs.getInstance().keyboardSetting.longPressTimeout.getValue().toLong()
                        val msg = mHandler!!.obtainMessage(MSG_LONGPRESS)
                        mHandler!!.sendMessageDelayed(msg, timeout)
                    }
                    key.onPressed()
                    showBalloonText(key)
                    invalidateKey()
                } else {
                    popupComponent.dismissPopup()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val actionIndex = me.actionIndex
                val pointerId = me.getPointerId(actionIndex)
                val state = activePointers.get(pointerId)
                activePointers.remove(pointerId)
                removeMessages()
                val releasedKey = state?.key
                val wasLongPress = (state?.longPressed == true) || (mLongPressKey && releasedKey == mCurrentKey)
                val wasAborted = (state?.aborted == true) || (mAbortKey && releasedKey == mCurrentKey)
                if (wasLongPress) {
                    mService?.responseLongKeyEvent(popupComponent.triggerFocused())
                    mLongPressKey = false
                } else if (!wasAborted && releasedKey != null) {
                    mService?.responseKeyEvent(releasedKey)
                }
                releasedKey?.onReleased()
                if (activePointers.size() == 0) {
                    mCurrentKey = null
                    mAbortKey = false
                    mLongPressKey = false
                    popupComponent.dismissPopup()
                    lastEventX = -1f
                } else {
                    // Restore focus to remaining active pointer
                    mCurrentKey = activePointers.valueAt(activePointers.size() - 1).key
                }
                invalidateKey()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeMessages()
                for (i in 0 until activePointers.size()) {
                    activePointers.valueAt(i).key?.onReleased()
                }
                activePointers.clear()
                mCurrentKey = null
                mAbortKey = false
                mLongPressKey = false
                popupComponent.dismissPopup()
                lastEventX = -1f
                invalidateKey()
                return true
            }
            else -> return true
        }
    }

    private var lastEventX:Float = -1f
    private var lastEventY:Float = -1f
    private var currentDistanceY:Float = 0f
    private var currentDistanceX:Float = 0f
    private var lastEventActionIndex:Int = 0
    // 处理手势滑动
    private fun dispatchGestureEvent(downEvent: MotionEvent?, currentEvent: MotionEvent, distanceX: Float, distanceY: Float) : Boolean {
        var result = false
        val currentX = currentEvent.x
        val currentY = currentEvent.y
        currentDistanceX = distanceX
        currentDistanceY = distanceY
        val keyLableSmall = mCurrentKey?.getmKeyLabelSmall()
        if(currentEvent.pointerCount > 1) return false    // 避免多指触控导致上屏
        if(lastEventX < 0 || lastEventActionIndex != currentEvent.actionIndex) {   // 避免多指触控导致符号上屏
            lastEventX = currentX
            lastEventY = currentY
            lastEventActionIndex = currentEvent.actionIndex
            return false
        }
        val relDiffX = abs(currentX - lastEventX)
        val relDiffY = abs(currentY - lastEventY)
        val isVertical = relDiffX * 1.5 < relDiffY  //横向、竖向滑动距离接近时，优先触发左右滑动
        val symbolSlideUp = EnvironmentSingleton.instance.heightForCandidatesArea / when(ThemeManager.prefs.symbolSlideUpMod.getValue()){
            KeyboardSymbolSlideUpMod.SHORT -> 3;KeyboardSymbolSlideUpMod.MEDIUM -> 2;else -> 1
        }
        val spaceSwipeMoveCursorSpeed = AppPrefs.getInstance().keyboardSetting.spaceSwipeMoveCursorSpeed.getValue()
        if (!isVertical && relDiffX > spaceSwipeMoveCursorSpeed) {  // 左右滑动
            val isSwipeKey = mCurrentKey?.code == KeyEvent.KEYCODE_SPACE || mCurrentKey?.code == KeyEvent.KEYCODE_0
            if(mCurrentKey?.code == KeyEvent.KEYCODE_DEL && distanceX > 20){// 左滑删除
                removeMessages()
                mAbortKey = true
                mService?.responseKeyEvent(SoftKey(KeyEvent.KEYCODE_CLEAR))
            } else if (isSwipeKey && AppPrefs.getInstance().keyboardSetting.spaceSwipeMoveCursor.getValue()) {  // 左右滑动
                removeMessages()
                lastEventX = currentX
                lastEventY = currentY
                mAbortKey = true
                mService!!.responseKeyEvent(SoftKey(code = if (distanceX > 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT))
                result = true
            }
        } else if(keyLableSmall?.isNotBlank() == true){
            if (isVertical && distanceY > 0 && relDiffY > symbolSlideUp && ThemeManager.prefs.keyboardSymbol.getValue()){   // 向上滑动
                lastEventX = currentX
                lastEventY = currentY
                lastEventActionIndex = currentEvent.actionIndex
                mLongPressKey = true
                removeMessages()
                mService?.responseLongKeyEvent(Pair(PopupMenuMode.Text, keyLableSmall))
                result = true
            }
        } else {  // 菜单
            if (isVertical && relDiffY > symbolSlideUp * 2) {   // 向上滑动
                lastEventX = currentX
                lastEventY = currentY
                lastEventActionIndex = currentEvent.actionIndex
                mLongPressKey = true
                popupComponent.onGestureEvent(distanceY)
            } else {
                if(downEvent != null) popupComponent.changeFocus(currentEvent.x - downEvent.x, currentEvent.y - downEvent.y)
            }
        }
        return result
    }

    private fun repeatKey(): Boolean {
        if (mCurrentKey != null && mCurrentKey!!.repeatable()) {
            mService?.responseKeyEvent(
                if(mCurrentKey!!.code == InputModeSwitcherManager.USER_DEF_KEYCODE_CURSOR_DIRECTION_9){
                    SoftKey(if(currentDistanceX.absoluteValue >= currentDistanceY.absoluteValue){
                        if(currentDistanceX > 0)  KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                    } else{
                        if(currentDistanceY < 0)  KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                    })
                } else mCurrentKey!!)
        }
        return true
    }

    private fun removeMessages() {
        if (mHandler != null) {
            mHandler!!.removeMessages(MSG_REPEAT)
            mHandler!!.removeMessages(MSG_LONGPRESS)
            mHandler!!.removeMessages(MSG_SHOW_PREVIEW)
        }
    }

    public override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        closing()
    }

    open fun closing() {
        removeMessages()
        for (i in 0 until activePointers.size()) {
            activePointers.valueAt(i).key?.onReleased()
        }
        activePointers.clear()
        mCurrentKey = null
        mAbortKey = false
        mLongPressKey = false
    }

    private fun showBalloonText(key: SoftKey) {
        val keyboardBalloonShow = AppPrefs.getInstance().keyboardSetting.keyboardBalloonShow.getValue()
        if (keyboardBalloonShow && !TextUtils.isEmpty(key.getkeyLabel())) {
            val bounds = Rect(key.mLeft, key.mTop, key.mRight, key.mBottom)
            popupComponent.showPopup(key.getkeyLabel(), bounds)
        }
    }

    fun getKeyIndices(x: Int, y: Int): SoftKey? {
        return mSoftKeyboard?.mapToKey(x, y)
    }

    open fun setSoftKeyboard(softSkb: SoftKeyboard) {
        mSoftKeyboard = softSkb
    }

    fun getSoftKeyboard(): SoftKeyboard {
        return mSoftKeyboard!!
    }

    companion object {
        private const val TAG = "BaseKeyboardView"
        private const val MSG_SHOW_PREVIEW = 1
        private const val MSG_REPEAT = 3
        private const val MSG_LONGPRESS = 4
        private const val REPEAT_INTERVAL = 50L // ~20 keys per second
        private const val REPEAT_START_DELAY = 400L
    }
}
