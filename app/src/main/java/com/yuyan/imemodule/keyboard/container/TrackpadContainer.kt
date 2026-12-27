package com.yuyan.imemodule.keyboard.container

import android.annotation.SuppressLint
import android.content.Context
import android.view.KeyEvent
import com.yuyan.imemodule.entity.keyboard.SoftKey
import com.yuyan.imemodule.keyboard.InputView
import com.yuyan.imemodule.manager.InputModeSwitcherManager
import com.yuyan.imemodule.trackpad.TrackpadView

/**
 * In-IME Trackpad container replacing the legacy arrow-grid TextEdit layout.
 * Supports both zero-permission 2D Text Cursor mode and Opposite-Display Pointer mode.
 */
@SuppressLint("ViewConstructor")
class TrackpadContainer(context: Context, inputView: InputView) : BaseContainer(context, inputView) {

    private val trackpadView: TrackpadView = TrackpadView(
        context = context,
        standalone = false,
        miniStrip = false,
        initialMode = TrackpadView.Mode.CURSOR
    )

    init {
        trackpadView.cursorCallbacks = object : TrackpadView.CursorCallbacks {
            override fun onMoveCursor(keyCode: Int, selecting: Boolean) {
                val prev = inputView.hasSelection
                inputView.hasSelection = selecting
                inputView.responseKeyEvent(SoftKey(code = keyCode))
                inputView.hasSelection = prev
            }

            override fun onSelectModeChanged(selecting: Boolean) {
                inputView.hasSelection = selecting
            }

            override fun onSelectAll() {
                inputView.responseKeyEvent(SoftKey(code = InputModeSwitcherManager.USER_DEF_KEYCODE_SELECT_ALL))
            }

            override fun onCut() {
                inputView.responseKeyEvent(SoftKey(code = InputModeSwitcherManager.USER_DEF_KEYCODE_CUT))
            }

            override fun onCopy() {
                inputView.responseKeyEvent(SoftKey(code = InputModeSwitcherManager.USER_DEF_KEYCODE_COPY))
            }

            override fun onPaste() {
                inputView.responseKeyEvent(SoftKey(code = InputModeSwitcherManager.USER_DEF_KEYCODE_PASTE))
            }

            override fun onMoveStart() {
                inputView.responseKeyEvent(SoftKey(code = InputModeSwitcherManager.USER_DEF_KEYCODE_MOVE_START))
            }

            override fun onMoveEnd() {
                inputView.responseKeyEvent(SoftKey(code = InputModeSwitcherManager.USER_DEF_KEYCODE_MOVE_END))
            }

            override fun onBackspace() {
                inputView.responseKeyEvent(SoftKey(code = KeyEvent.KEYCODE_DEL))
            }

            override fun onEnter() {
                inputView.responseKeyEvent(SoftKey(code = KeyEvent.KEYCODE_ENTER))
            }

            override fun onCloseTrackpad() {
                inputView.hasSelection = false
                InputModeSwitcherManager.switchModeForUserKey(InputModeSwitcherManager.USER_DEF_KEYCODE_RETURN_6)
            }
        }
        addView(trackpadView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun updateSkbLayout() {
        trackpadView.refreshStatus()
    }
}
