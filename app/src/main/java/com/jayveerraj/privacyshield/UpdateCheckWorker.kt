// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.celzero.bravedns.BuildConfig
import com.celzero.bravedns.R
import com.celzero.bravedns.util.Logger
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Checks once a day whether a newer signed build is published on GitHub and, if so, shows a
 * notification that opens the download. Every CI build's version code is its run number,
 * published next to the APK as version.txt.
 */
class UpdateCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        private const val TAG = "UpdateCheck"
        private const val WORK = "privacyshield_update_check"
        private const val CHANNEL_ID = "privacyshield_updates"
        private const val NOTIFICATION_ID = 6_999_001
        const val VERSION_URL = "https://github.com/jayveerraj/PrivacyShield/releases/latest/download/version.txt"
        const val APK_URL = "https://github.com/jayveerraj/PrivacyShield/releases/latest/download/PrivacyShield.apk"

        fun schedule(context: Context) {
            val request =
                PeriodicWorkRequestBuilder<UpdateCheckWorker>(1, TimeUnit.DAYS)
                    .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                    .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        internal fun parseVersion(text: String): Int? = text.trim().lineSequence().firstOrNull()?.trim()?.toIntOrNull()
    }

    override suspend fun doWork(): Result {
        val latest = fetchLatest() ?: return Result.success()
        val current = BuildConfig.BASE_VERSION_CODE
        Logger.i(TAG, "installed $current, latest $latest")
        if (latest > current) notifyUpdate()
        return Result.success()
    }

    private fun fetchLatest(): Int? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(VERSION_URL).openConnection() as HttpURLConnection
            conn.connectTimeout = 20_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("User-Agent", "PrivacyShield")
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            parseVersion(conn.inputStream.bufferedReader().use { it.readText() })
        } catch (e: Exception) {
            Logger.w(TAG, "check failed: ${e.message}")
            null
        } finally {
            conn?.disconnect()
        }
    }

    @SuppressLint("MissingPermission") // checked below
    private fun notifyUpdate() {
        val ctx = applicationContext
        if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, ctx.getString(R.string.up_channel), NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
        }
        val open = Intent(Intent.ACTION_VIEW, Uri.parse(APK_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(ctx, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n =
            NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_icon)
                .setContentTitle(ctx.getString(R.string.up_title))
                .setContentText(ctx.getString(R.string.up_text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .build()
        try {
            NotificationManagerCompat.from(ctx).notify(NOTIFICATION_ID, n)
        } catch (e: SecurityException) {
            Logger.w(TAG, "notify failed: ${e.message}")
        }
    }
}
