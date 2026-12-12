// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.allow

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import com.celzero.bravedns.R
import com.celzero.bravedns.service.FirewallManager
import com.jayveerraj.privacyshield.filterlist.FilterListManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Handles the "Allow once" and "Pause 5 min" buttons of [BlockNotifier]'s notifications. */
class BlockNotificationReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_ALLOW = "com.jayveerraj.privacyshield.action.ALLOW_ONCE"
        const val ACTION_PAUSE = "com.jayveerraj.privacyshield.action.PAUSE_APP"
        const val ACTION_BLOCK_APP = "com.jayveerraj.privacyshield.action.BLOCK_APP"
        const val ACTION_EXCLUDE_APP = "com.jayveerraj.privacyshield.action.EXCLUDE_APP"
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
            ACTION_BLOCK_APP -> {
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        FirewallManager.updateFirewallStatus(
                            uid,
                            FirewallManager.FirewallStatus.NONE,
                            FirewallManager.ConnectionStatus.BOTH,
                        )
                    } finally {
                        pending.finish()
                    }
                }
                NotificationManagerCompat.from(context).cancel(NewAppNotifier.notificationId(uid))
                Toast.makeText(context, R.string.na_blocked_done, Toast.LENGTH_LONG).show()
                return
            }
            ACTION_EXCLUDE_APP -> {
                FilterListManager.init(context)
                FilterListManager.setExcludedApps(FilterListManager.state.value.excludedUids + uid)
                NotificationManagerCompat.from(context).cancel(NewAppNotifier.notificationId(uid))
                Toast.makeText(context, R.string.na_excluded_done, Toast.LENGTH_LONG).show()
                return
            }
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
