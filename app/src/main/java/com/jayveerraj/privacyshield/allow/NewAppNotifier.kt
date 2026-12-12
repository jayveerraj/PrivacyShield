// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.allow

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.celzero.bravedns.R
import com.celzero.bravedns.util.Logger
import com.jayveerraj.privacyshield.filterlist.InstalledApps

/**
 * When a new app is installed (and new apps aren't blocked by default), tells the user it can
 * use the internet with ads and trackers blocked, with buttons to block its internet or to
 * stop blocking ads in it (useful for banking apps).
 */
object NewAppNotifier {
    private const val TAG = "NewAppNotifier"
    private const val CHANNEL_ID = "privacyshield_new_apps"
    private const val ID_BASE = 6_000_000

    fun notificationId(uid: Int) = ID_BASE + uid

    @SuppressLint("MissingPermission") // checked below
    fun show(context: Context, uid: Int, packageName: String) {
        if (uid < 0 || !NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val pm = context.packageManager
        val label =
            try {
                pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
            } catch (_: Exception) {
                packageName
            }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, context.getString(R.string.na_channel), NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        fun action(a: String, code: Int) =
            PendingIntent.getBroadcast(context, code, BlockNotificationReceiver.intent(context, a, uid, ""), flags)

        val text =
            if (InstalledApps.isSuggested(packageName)) R.string.na_text_banking else R.string.na_text
        val n =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_icon)
                .setContentTitle(context.getString(R.string.na_title, label))
                .setContentText(context.getString(text))
                .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(text)))
                .setAutoCancel(true)
                .addAction(0, context.getString(R.string.na_block), action(BlockNotificationReceiver.ACTION_BLOCK_APP, uid * 2 + 1_000_000))
                .addAction(0, context.getString(R.string.na_no_ads), action(BlockNotificationReceiver.ACTION_EXCLUDE_APP, uid * 2 + 1_000_001))
                .build()
        try {
            NotificationManagerCompat.from(context).notify(notificationId(uid), n)
        } catch (e: SecurityException) {
            Logger.w(TAG, "notify failed: ${e.message}")
        }
    }
}
