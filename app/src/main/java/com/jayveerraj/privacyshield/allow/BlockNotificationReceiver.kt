// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.allow

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import com.celzero.bravedns.R

/** Handles the "Allow once" and "Pause 5 min" buttons of [BlockNotifier]'s notifications. */
class BlockNotificationReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_ALLOW = "com.jayveerraj.privacyshield.action.ALLOW_ONCE"
        const val ACTION_PAUSE = "com.jayveerraj.privacyshield.action.PAUSE_APP"
        private const val EXTRA_UID = "uid"
        private const val EXTRA_DOMAIN = "domain"

        fun intent(context: Context, action: String, uid: Int, domain: String): Intent =
            Intent(context, BlockNotificationReceiver::class.java)
                .setAction(action)
                .putExtra(EXTRA_UID, uid)
                .putExtra(EXTRA_DOMAIN, domain)
    }

    override fun onReceive(context: Context, intent: Intent) {
        val uid = intent.getIntExtra(EXTRA_UID, -1)
        if (uid < 0) return
        TempAllowManager.init(context)
        when (intent.action) {
            ACTION_ALLOW -> {
                val domain = intent.getStringExtra(EXTRA_DOMAIN).orEmpty()
                if (domain.isEmpty()) return
                TempAllowManager.allow(uid, domain, BlockNotifier.ALLOW_MS)
            }
            ACTION_PAUSE -> TempAllowManager.allow(uid, TempAllowManager.ALL_DOMAINS, BlockNotifier.ALLOW_MS)
            else -> return
        }
        NotificationManagerCompat.from(context).cancel(BlockNotifier.notificationId(uid))
        Toast.makeText(context, R.string.bl_done, Toast.LENGTH_LONG).show()
    }
}
