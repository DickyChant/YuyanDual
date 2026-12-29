package com.yuyan.imemodule.ui.fragment

import android.app.ActivityOptions
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.provider.Settings
import android.view.Display
import android.widget.Toast
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.yuyan.imemodule.R
import com.yuyan.imemodule.prefs.AppPrefs
import com.yuyan.imemodule.service.DualScreenFocusState
import com.yuyan.imemodule.service.DualScreenPointerService
import com.yuyan.imemodule.ui.activity.TrackpadActivity
import com.yuyan.imemodule.ui.fragment.base.ManagedPreferenceFragment

class DualScreenSettingsFragment : ManagedPreferenceFragment(AppPrefs.getInstance().dualScreen) {

    private var pointerServicePref: Preference? = null
    private var diagnosticsPref: Preference? = null

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        val ctx = requireContext()
        val pointerPref = Preference(ctx).apply {
            setTitle(R.string.trackpad_enable_pointer_service)
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } catch (_: Throwable) {}
                true
            }
        }
        pointerServicePref = pointerPref
        screen.addPreference(pointerPref)

        val launchTrackpadPref = Preference(ctx).apply {
            setTitle(R.string.trackpad_launch_standalone)
            setSummary(R.string.trackpad_launch_standalone_tips)
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                val intent = Intent(ctx, TrackpadActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val dm = ctx.getSystemService(DisplayManager::class.java)
                val secondary = dm?.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
                    ?.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && secondary != null) {
                    val opts = ActivityOptions.makeBasic().setLaunchDisplayId(secondary.displayId).toBundle()
                    startActivity(intent, opts)
                } else {
                    startActivity(intent)
                }
                true
            }
        }
        screen.addPreference(launchTrackpadPref)

        val diagPref = Preference(ctx).apply {
            title = "双屏路由诊断（点击复制）"
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                val text = DualScreenFocusState.lastRoutingDiagnostics
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("YuyanDual Diagnostics", text))
                Toast.makeText(ctx, "已复制诊断信息", Toast.LENGTH_SHORT).show()
                true
            }
        }
        diagnosticsPref = diagPref
        screen.addPreference(diagPref)

        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        pointerServicePref?.setSummary(
            if (DualScreenPointerService.isRunning) R.string.trackpad_pointer_service_enabled
            else R.string.trackpad_pointer_service_disabled
        )
        diagnosticsPref?.summary = DualScreenFocusState.lastRoutingDiagnostics
    }
}
