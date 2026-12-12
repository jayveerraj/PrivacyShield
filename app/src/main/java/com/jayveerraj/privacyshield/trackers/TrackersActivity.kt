// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.trackers

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.celzero.bravedns.R
import com.celzero.bravedns.database.DnsLogDAO
import com.celzero.bravedns.databinding.ActivityTrackersBinding
import com.celzero.bravedns.databinding.ItemTrackerAppBinding
import com.celzero.bravedns.service.PersistentState
import com.celzero.bravedns.ui.BaseActivity
import com.celzero.bravedns.util.SnackbarHelper.applyTopInsetOnly
import com.celzero.bravedns.util.Themes
import com.celzero.bravedns.util.UIUtils
import com.celzero.bravedns.util.Utilities.isAtleastQ
import com.celzero.bravedns.util.handleFrostEffectIfNeeded
import com.jayveerraj.privacyshield.allow.CsvShare
import com.jayveerraj.privacyshield.filterlist.FilterListManager
import com.jayveerraj.privacyshield.insights.Insights
import dev.androidbroadcast.vbpd.viewBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import java.text.NumberFormat
import java.util.concurrent.TimeUnit

class TrackersActivity : BaseActivity(R.layout.activity_trackers) {
    private val b by viewBinding(ActivityTrackersBinding::bind)
    private val persistentState by inject<PersistentState>()
    private val dnsLogDao by inject<DnsLogDAO>()

    private val expanded = mutableSetOf<Int>()
    private var report: List<TrackerReport.AppStat> = emptyList()
    private var loadJob: Job? = null
    private val nf = NumberFormat.getInstance()

    companion object {
        fun getIntent(context: Context) = Intent(context, TrackersActivity::class.java)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        theme.applyStyle(Themes.getCurrentTheme(isDarkThemeOn(), persistentState.theme), true)
        super.onCreate(savedInstanceState)
        b.root.applyTopInsetOnly()
        handleFrostEffectIfNeeded(persistentState.theme)
        if (isAtleastQ()) {
            val controller = WindowInsetsControllerCompat(window, window.decorView)
            controller.isAppearanceLightNavigationBars =
                Themes.isActivityLightTheme(isDarkThemeOn(), persistentState.theme)
            window.isNavigationBarContrastEnforced = false
        }

        FilterListManager.init(this)
        TrackerManager.init(this)

        // setters are idempotent, so re-setting the same value from renderSettings() is harmless
        b.trMasterSwitch.setOnCheckedChangeListener { _, on -> TrackerManager.setEnabled(on) }
        b.trStrictSwitch.setOnCheckedChangeListener { _, on -> TrackerManager.setStrict(on) }
        b.trUpdateBtn.setOnClickListener { FilterListManager.updateNow() }
        b.trPeriodGroup.addOnButtonCheckedListener { _, _, isChecked -> if (isChecked) loadReport() }
        b.trShareBtn.setOnClickListener { shareReport() }
        mapOf(
            b.trAlertCountry to Insights.KEY_COUNTRY,
            b.trAlertUpload to Insights.KEY_UPLOAD,
            b.trAlertWeekly to Insights.KEY_WEEKLY,
        ).forEach { (sw, key) ->
            sw.isChecked = Insights.isOn(this, key)
            sw.setOnCheckedChangeListener { _, on -> Insights.set(this, key, on) }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                TrackerManager.state.collect { renderSettings(it) }
            }
        }
        NetworkProfile.init(this)
        b.trWifiSwitch.setOnCheckedChangeListener { _, on -> NetworkProfile.setEnabled(on) }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                NetworkProfile.state.collect { renderWifi(it) }
            }
        }
    }

    private fun renderWifi(s: NetworkProfile.State) {
        b.trWifiSwitch.isChecked = s.enabled
        val ssid = s.ssid
        if (ssid == null) {
            b.trWifiStatus.text = getString(R.string.tr_wifi_unknown)
            b.trWifiTrust.visibility = View.GONE
            return
        }
        val trusted = ssid in s.trusted
        b.trWifiStatus.text =
            getString(R.string.tr_wifi_current, ssid, getString(if (trusted) R.string.tr_wifi_trusted else R.string.tr_wifi_untrusted))
        b.trWifiTrust.visibility = View.VISIBLE
        b.trWifiTrust.text = getString(if (trusted) R.string.tr_wifi_untrust else R.string.tr_wifi_trust)
        b.trWifiTrust.setOnClickListener { NetworkProfile.setTrusted(ssid, !trusted) }
    }

    override fun onResume() {
        super.onResume()
        loadReport()
    }

    private fun Context.isDarkThemeOn(): Boolean {
        return resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
    }

    private var lastTrackerCount = -1

    private fun renderSettings(s: TrackerManager.State) {
        b.trMasterSwitch.isChecked = s.enabled
        b.trStrictSwitch.isChecked = s.strict
        b.trStrictSwitch.isEnabled = s.enabled
        b.trUpdateBtn.isEnabled = !s.updating
        b.trDbStatus.text =
            if (s.trackerCount == 0) {
                getString(R.string.tr_db_missing)
            } else {
                val ago =
                    if (s.updated > 0) {
                        DateUtils.getRelativeTimeSpanString(s.updated, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                    } else {
                        "-"
                    }
                getString(R.string.tr_db_status, nf.format(s.trackerCount), ago)
            }
        // the report depends on the database; redo it once the database is (re)loaded
        if (s.trackerCount != lastTrackerCount) {
            lastTrackerCount = s.trackerCount
            loadReport()
        } else {
            renderApps()
        }
    }

    private fun loadReport() {
        val days = if (b.trPeriodGroup.checkedButtonId == R.id.tr_period_day) 1L else 7L
        val since = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(days)
        loadJob?.cancel()
        loadJob =
            lifecycleScope.launch {
                report =
                    withContext(Dispatchers.IO) {
                        TrackerReport.build(dnsLogDao.getDomainHitsSince(since), TrackerManager::lookup)
                    }
                renderApps()
            }
    }

    private fun renderApps() {
        val apps = report
        val companies = apps.flatMap { a -> a.companies.map { it.company } }.toSet().size
        b.trSummary.text =
            if (apps.isEmpty()) {
                getString(R.string.tr_empty)
            } else {
                getString(
                    R.string.tr_summary,
                    nf.format(apps.sumOf { it.attempts }),
                    nf.format(apps.size),
                    nf.format(companies),
                    nf.format(apps.sumOf { it.blocked }),
                )
            }

        b.trAppContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val exempt = TrackerManager.state.value.exemptUids
        for (app in apps) {
            val item = ItemTrackerAppBinding.inflate(inflater, b.trAppContainer, false)
            item.trItemName.text =
                app.appName.ifEmpty { app.packageName }.ifEmpty { getString(R.string.tr_unknown_app, app.uid) }
            item.trItemStats.text =
                getString(R.string.tr_app_stats, nf.format(app.attempts), nf.format(app.companies.size), nf.format(app.blocked))
            item.trItemCompanies.text = app.companies.joinToString(", ") { it.company }
            try {
                item.trItemIcon.setImageDrawable(packageManager.getApplicationIcon(app.packageName))
            } catch (_: Exception) {
                item.trItemIcon.setImageDrawable(packageManager.defaultActivityIcon)
            }

            item.trItemBlockSwitch.isChecked = app.uid !in exempt
            item.trItemBlockSwitch.setOnCheckedChangeListener { _, on -> TrackerManager.setExempt(app.uid, !on) }

            if (app.uid in expanded) showDetails(item, app)
            item.trItemHeader.setOnClickListener {
                if (app.uid in expanded) {
                    expanded -= app.uid
                    item.trItemDetails.visibility = View.GONE
                } else {
                    expanded += app.uid
                    showDetails(item, app)
                }
            }
            b.trAppContainer.addView(item.root)
        }
    }

    private fun showDetails(item: ItemTrackerAppBinding, app: TrackerReport.AppStat) {
        item.trItemDetails.visibility = View.VISIBLE
        item.trItemCompanyList.removeAllViews()
        val titleColor = UIUtils.fetchColor(this, R.attr.primaryTextColor)
        val subColor = UIUtils.fetchColor(this, R.attr.primaryLightColorText)
        val blockedColor = UIUtils.fetchColor(this, R.attr.accentGood)
        val pad = (6 * resources.displayMetrics.density).toInt()
        for (c in app.companies) {
            val title = AppCompatTextView(this)
            title.setPadding(0, pad, 0, 0)
            title.setTextColor(titleColor)
            title.text = "${c.company} · ${categoryLabel(c.category)}"
            val stats = AppCompatTextView(this)
            stats.setTextColor(if (c.blocked > 0) blockedColor else subColor)
            stats.text = getString(R.string.tr_company_stats, nf.format(c.attempts), nf.format(c.blocked))
            val domains = AppCompatTextView(this)
            domains.setTextColor(subColor)
            domains.textSize = 12f
            domains.text = c.domains.joinToString("\n") { d -> "${d.domain}  (${d.attempts})" }
            item.trItemCompanyList.addView(title)
            item.trItemCompanyList.addView(stats)
            item.trItemCompanyList.addView(domains)
        }
    }

    private fun shareReport() {
        val data =
            report.flatMap { a ->
                a.companies.flatMap { c ->
                    c.domains.map { d ->
                        listOf(a.appName.ifEmpty { a.packageName }, a.packageName, c.company, c.category, d.domain, d.attempts, d.blocked)
                    }
                }
            }
        CsvShare.share(
            this,
            getString(R.string.tr_title),
            listOf("app", "package", "company", "category", "domain", "attempts", "blocked"),
            data,
        )
    }

    // "FingerprintingInvasive" -> "Fingerprinting (invasive)"
    private fun categoryLabel(c: String): String =
        when (c) {
            "FingerprintingInvasive" -> "Fingerprinting (invasive)"
            "FingerprintingGeneral" -> "Fingerprinting"
            "EmailAggressive" -> "Email tracking"
            "Email" -> "Email tracking"
            else -> c
        }
}
