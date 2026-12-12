// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.allow

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.celzero.bravedns.R
import com.celzero.bravedns.database.DnsLog
import com.celzero.bravedns.util.Logger
import java.util.concurrent.TimeUnit

/**
 * Shows a quiet notification when something is blocked in an app, with "Allow once" (the
 * latest blocked domain, 5 minutes) and "Pause 5 min" (everything in that app) buttons.
 * One notification per app, updated at most once a minute, so ad-heavy apps don't spam.
 */
object BlockNotifier {
    private const val TAG = "BlockNotifier"
    private const val CHANNEL_ID = "privacyshield_blocked"
    private const val PREFS = "block_notifier"
    private const val KEY_ENABLED = "enabled"
    private const val NOTIFICATION_ID_BASE = 7_000_000
    private const val GROUP = "privacyshield_blocked"
    private val THROTTLE_MS = TimeUnit.MINUTES.toMillis(1)
    val ALLOW_MS = TimeUnit.MINUTES.toMillis(5)

    private val lastShown = HashMap<Int, Long>()
    private val pending = HashMap<Int, Int>()

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
        if (!on) {
            synchronized(this) {
                lastShown.keys.forEach { NotificationManagerCompat.from(context).cancel(notificationId(it)) }
                lastShown.clear()
                pending.clear()
            }
        }
    }

    fun notificationId(uid: Int) = NOTIFICATION_ID_BASE + uid

    /** Called with every batch of DNS log entries written by the tunnel. */
    fun onLogs(context: Context, logs: List<DnsLog>) {
        if (!isEnabled(context)) return
        val myUid = Process.myUid()
        val blocked =
            logs.filter {
                it.isBlocked && it.uid >= 0 && it.uid != myUid && !TempAllowManager.isAllowed(it.uid, it.queryStr)
            }
        if (blocked.isEmpty()) return
        val now = System.currentTimeMillis()
        for ((uid, entries) in blocked.groupBy { it.uid }) {
            // null while throttled: the blocks are counted into the next notification
            val count =
                synchronized(this) {
                    val total = (pending[uid] ?: 0) + entries.size
                    if (now - (lastShown[uid] ?: 0L) < THROTTLE_MS) {
                        pending[uid] = total
                        null
                    } else {
                        lastShown[uid] = now
                        pending.remove(uid)
                        total
                    }
                } ?: continue
            val last = entries.last()
            show(context, uid, last.appName.ifEmpty { last.packageName }, last.queryStr.trimEnd('.'), count)
        }
    }

    @SuppressLint("MissingPermission") // checked in canNotify()
    private fun show(context: Context, uid: Int, app: String, domain: String, count: Int) {
        if (!canNotify(context)) return
        ensureChannel(context)
        val text =
            if (count <= 1) domain else context.getString(R.string.bn_text_more, domain, count - 1)

        val open =
            BlockedActivity.getIntent(context)
                .putExtra(BlockedActivity.EXTRA_SEARCH, app)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openPi = PendingIntent.getActivity(context, uid, open, flags)
        val allowPi =
            PendingIntent.getBroadcast(
                context,
                uid * 2,
                BlockNotificationReceiver.intent(context, BlockNotificationReceiver.ACTION_ALLOW, uid, domain),
                flags,
            )
        val pausePi =
            PendingIntent.getBroadcast(
                context,
                uid * 2 + 1,
                BlockNotificationReceiver.intent(context, BlockNotificationReceiver.ACTION_PAUSE, uid, ""),
                flags,
            )

        val n =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_icon)
                .setContentTitle(context.getString(R.string.bn_title, app))
                .setContentText(text)
                .setContentIntent(openPi)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setGroup(GROUP)
                .setTimeoutAfter(TimeUnit.MINUTES.toMillis(30))
                .addAction(0, context.getString(R.string.bn_allow_once), allowPi)
                .addAction(0, context.getString(R.string.bn_pause), pausePi)
                .build()
        try {
            NotificationManagerCompat.from(context).notify(notificationId(uid), n)
        } catch (e: SecurityException) {
            Logger.w(TAG, "notify failed: ${e.message}")
        }
    }

    private fun canNotify(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel =
            NotificationChannel(CHANNEL_ID, context.getString(R.string.bn_channel), NotificationManager.IMPORTANCE_LOW)
        channel.description = context.getString(R.string.bn_channel_desc)
        channel.setShowBadge(false)
        nm.createNotificationChannel(channel)
    }
}
