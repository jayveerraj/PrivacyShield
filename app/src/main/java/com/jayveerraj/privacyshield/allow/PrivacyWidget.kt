// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.allow

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.celzero.bravedns.R
import com.celzero.bravedns.database.DnsLogDAO
import com.celzero.bravedns.ui.HomeScreenActivity
import com.celzero.bravedns.util.Constants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.text.NumberFormat
import java.util.Calendar

/** Home screen widget: requests blocked today, and a button to pause all blocking for 5 minutes. */
class PrivacyWidget : AppWidgetProvider(), KoinComponent {
    private val dnsLogDao by inject<DnsLogDAO>()

    companion object {
        const val ACTION_TOGGLE_PAUSE = "com.jayveerraj.privacyshield.action.WIDGET_TOGGLE_PAUSE"

        /** Redraws every placed widget, e.g. after pausing or resuming. */
        fun refresh(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, PrivacyWidget::class.java))
            if (ids.isEmpty()) return
            context.sendBroadcast(
                Intent(context, PrivacyWidget::class.java)
                    .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            )
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_TOGGLE_PAUSE) {
            TempAllowManager.init(context)
            val paused = TempAllowManager.active().firstOrNull { it.allApps && it.everything }
            if (paused != null) {
                TempAllowManager.revoke(paused)
            } else {
                TempAllowManager.allow(Constants.UID_EVERYBODY, TempAllowManager.ALL_DOMAINS, BlockNotifier.ALLOW_MS)
            }
            refresh(context)
            return
        }
        super.onReceive(context, intent)
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                TempAllowManager.init(context)
                val midnight =
                    Calendar.getInstance().apply {
                        set(Calendar.HOUR_OF_DAY, 0)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }.timeInMillis
                val blocked =
                    try {
                        dnsLogDao.getCountsSince(midnight).blocked
                    } catch (_: Exception) {
                        0
                    }
                val paused = TempAllowManager.isPaused(Constants.UID_EVERYBODY)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                val toggle =
                    PendingIntent.getBroadcast(
                        context,
                        0,
                        Intent(context, PrivacyWidget::class.java).setAction(ACTION_TOGGLE_PAUSE),
                        flags,
                    )
                val open = PendingIntent.getActivity(context, 0, Intent(context, HomeScreenActivity::class.java), flags)
                for (id in ids) {
                    val v = RemoteViews(context.packageName, R.layout.widget_privacy)
                    v.setTextViewText(R.id.widget_count, NumberFormat.getInstance().format(blocked))
                    v.setTextViewText(
                        R.id.widget_status,
                        context.getString(if (paused) R.string.wg_paused else R.string.wg_blocked_today),
                    )
                    v.setTextViewText(R.id.widget_button, context.getString(if (paused) R.string.wg_resume else R.string.bn_pause))
                    v.setOnClickPendingIntent(R.id.widget_button, toggle)
                    v.setOnClickPendingIntent(R.id.widget_root, open)
                    manager.updateAppWidget(id, v)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
