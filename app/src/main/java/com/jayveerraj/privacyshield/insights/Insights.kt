// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.insights

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.celzero.bravedns.R
import com.celzero.bravedns.database.ConnectionTrackerDAO
import com.celzero.bravedns.database.DnsLogDAO
import com.celzero.bravedns.util.Logger
import com.jayveerraj.privacyshield.trackers.TrackerManager
import com.jayveerraj.privacyshield.trackers.TrackersActivity
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.text.NumberFormat
import java.util.concurrent.TimeUnit

/**
 * Alerts about unusual app behaviour, from the connection and DNS logs: an app contacting a
 * country it never used before, an app uploading a lot of data, and a weekly privacy summary.
 */
object Insights {
    private const val PREFS = "insights"
    const val KEY_COUNTRY = "alert_country"
    const val KEY_UPLOAD = "alert_upload"
    const val KEY_WEEKLY = "weekly_summary"
    private const val KEY_BASELINE = "country_baseline_done"
    private const val KEY_LAST_WEEKLY = "last_weekly"
    private const val WORK = "privacyshield_insights"
    private const val CHANNEL_ID = "privacyshield_insights"
    private const val ID_COUNTRY = 6_999_101
    private const val ID_WEEKLY = 6_999_102
    private const val ID_UPLOAD_BASE = 6_999_200
    val UPLOAD_THRESHOLD_BYTES = 100L * 1024 * 1024

    fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isOn(context: Context, key: String) = prefs(context).getBoolean(key, true)

    fun set(context: Context, key: String, on: Boolean) = prefs(context).edit().putBoolean(key, on).apply()

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<InsightsWorker>(3, TimeUnit.HOURS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Records countries per app; returns app name -> countries it never used before. */
    internal fun newCountries(context: Context, dao: ConnectionTrackerDAO): Map<String, List<String>> {
        val p = prefs(context)
        val baselineDone = p.getBoolean(KEY_BASELINE, false)
        val window = if (baselineDone) TimeUnit.HOURS.toMillis(4) else TimeUnit.DAYS.toMillis(7)
        val rows = dao.getAppFlagsSince(System.currentTimeMillis() - window)
        val edit = p.edit()
        val result = LinkedHashMap<String, List<String>>()
        for ((uid, flags) in rows.groupBy { it.uid }) {
            if (uid < 0) continue
            val key = "flags_$uid"
            val known = p.getStringSet(key, emptySet()).orEmpty()
            val seen = flags.map { it.flag }.toSet()
            val fresh = seen - known
            if (fresh.isEmpty()) continue
            edit.putStringSet(key, known + seen)
            val name = flags.first().appName.ifEmpty { flags.first().packageName }
            if (baselineDone) result[name] = fresh.toList()
        }
        edit.putBoolean(KEY_BASELINE, true).apply()
        return result
    }

    @SuppressLint("MissingPermission") // checked in canNotify()
    internal fun notify(context: Context, id: Int, title: String, text: String) {
        if (!canNotify(context)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, context.getString(R.string.in_channel), NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
        }
        val open =
            PendingIntent.getActivity(
                context,
                id,
                TrackersActivity.getIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val n =
            NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_icon)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        try {
            NotificationManagerCompat.from(context).notify(id, n)
        } catch (e: SecurityException) {
            Logger.w("Insights", "notify failed: ${e.message}")
        }
    }

    private fun canNotify(context: Context): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    internal fun runChecks(context: Context, ct: ConnectionTrackerDAO, dns: DnsLogDAO) {
        val now = System.currentTimeMillis()
        if (isOn(context, KEY_COUNTRY)) {
            val fresh = newCountries(context, ct)
            if (fresh.isNotEmpty()) {
                val text = fresh.entries.take(6).joinToString("\n") { (app, flags) -> "$app: ${flags.joinToString(" ")}" }
                notify(context, ID_COUNTRY, context.getString(R.string.in_country_title), text)
            }
        }
        if (isOn(context, KEY_UPLOAD)) {
            val p = prefs(context)
            ct.getAppTrafficSince(now - TimeUnit.DAYS.toMillis(1))
                .filter { it.uid >= 0 && it.upload > UPLOAD_THRESHOLD_BYTES }
                .filter { now - p.getLong("upload_${it.uid}", 0L) > TimeUnit.DAYS.toMillis(1) }
                .take(3)
                .forEach {
                    p.edit().putLong("upload_${it.uid}", now).apply()
                    val app = it.appName.ifEmpty { it.packageName }
                    notify(
                        context,
                        ID_UPLOAD_BASE + (it.uid % 1000),
                        context.getString(R.string.in_upload_title, app),
                        context.getString(R.string.in_upload_text, app, Formatter.formatShortFileSize(context, it.upload)),
                    )
                }
        }
        if (isOn(context, KEY_WEEKLY)) {
            val p = prefs(context)
            val last = p.getLong(KEY_LAST_WEEKLY, 0L)
            if (last == 0L) {
                // start counting the week from the first run
                p.edit().putLong(KEY_LAST_WEEKLY, now).apply()
            } else if (now - last >= TimeUnit.DAYS.toMillis(7)) {
                p.edit().putLong(KEY_LAST_WEEKLY, now).apply()
                val s = Summary.compute(dns, now - TimeUnit.DAYS.toMillis(7))
                val nf = NumberFormat.getInstance()
                val text =
                    context.getString(
                        R.string.in_weekly_text,
                        nf.format(s.blocked),
                        nf.format(s.trackerAttempts),
                        nf.format(s.trackerApps),
                        s.topApps.joinToString(", ").ifEmpty { "-" },
                    )
                notify(context, ID_WEEKLY, context.getString(R.string.in_weekly_title), text)
            }
        }
    }
}

class InsightsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params), KoinComponent {
    private val ct by inject<ConnectionTrackerDAO>()
    private val dns by inject<DnsLogDAO>()

    override suspend fun doWork(): Result {
        TrackerManager.init(applicationContext)
        try {
            Insights.runChecks(applicationContext, ct, dns)
        } catch (e: Exception) {
            Logger.w("Insights", "checks failed: ${e.message}")
        }
        return Result.success()
    }
}
