// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.allow

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.celzero.bravedns.R
import com.celzero.bravedns.util.Constants
import java.util.concurrent.TimeUnit

/** Quick Settings tile: pauses all blocking in every app for 5 minutes, tap again to resume. */
@RequiresApi(Build.VERSION_CODES.N)
class PauseTileService : TileService() {
    companion object {
        val PAUSE_MS = TimeUnit.MINUTES.toMillis(5)

        fun pauseEntry(): TempAllowManager.Entry? = TempAllowManager.active().firstOrNull { it.allApps && it.everything }
    }

    override fun onStartListening() {
        super.onStartListening()
        TempAllowManager.init(this)
        refresh()
    }

    override fun onClick() {
        super.onClick()
        TempAllowManager.init(this)
        val paused = pauseEntry()
        if (paused != null) {
            TempAllowManager.revoke(paused)
        } else {
            TempAllowManager.allow(Constants.UID_EVERYBODY, TempAllowManager.ALL_DOMAINS, PAUSE_MS)
        }
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val paused = pauseEntry()
        tile.state = if (paused != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(if (paused != null) R.string.qs_paused else R.string.qs_pause)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle =
                if (paused != null) {
                    val min = ((paused.until - System.currentTimeMillis() + 59_999) / 60_000).toInt()
                    getString(R.string.bl_min_left, min)
                } else {
                    getString(R.string.qs_pause_sub)
                }
        }
        tile.updateTile()
    }
}
