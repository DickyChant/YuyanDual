package com.yuyan.imemodule.service

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.Display
import androidx.annotation.RequiresApi
import com.yuyan.imemodule.ui.activity.TrackpadActivity

/**
 * Quick Settings tile that opens [TrackpadActivity] (preferring a secondary display when available)
 * so any dual-screen Android device can summon the opposite-display trackpad anytime.
 */
@RequiresApi(Build.VERSION_CODES.N)
class TrackpadTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = if (DualScreenPointerService.isRunning) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, TrackpadActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val dm = getSystemService(DisplayManager::class.java)
        val secondary = dm?.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
            ?.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val opts = if (secondary != null) {
                ActivityOptions.makeBasic().setLaunchDisplayId(secondary.displayId).toBundle()
            } else null
            val pi = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                opts
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
