package com.yuyan.imemodule.view.widget

import android.content.Context
import android.view.View
import android.widget.RelativeLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry

open class LifecycleRelativeLayout(context: Context)  : RelativeLayout(context), LifecycleOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        initParentViewModelIfNeeded()
    }

    open fun initParentViewModelIfNeeded() {}

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // Keep CREATED instead of DESTROYED so re-attaching a reused InputView
        // (e.g., returning from secondary Presentation to primary screen) can
        // cleanly transition back to RESUMED without killing LiveData observers.
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (isAttachedToWindow && visibility == VISIBLE) {
            lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        } else {
            lifecycleRegistry.currentState = Lifecycle.State.CREATED
        }
    }

    override val lifecycle: Lifecycle = lifecycleRegistry
}