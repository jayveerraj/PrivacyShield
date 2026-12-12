// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.allow

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.widget.Toast
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.celzero.bravedns.R
import com.celzero.bravedns.database.DnsBlockedHit
import com.celzero.bravedns.database.DnsLogDAO
import com.celzero.bravedns.databinding.ActivityBlockedBinding
import com.celzero.bravedns.databinding.ItemBlockedBinding
import com.celzero.bravedns.databinding.ItemTempAllowBinding
import com.celzero.bravedns.service.DomainRulesManager
import com.celzero.bravedns.service.PersistentState
import com.celzero.bravedns.ui.BaseActivity
import com.celzero.bravedns.util.Constants
import com.celzero.bravedns.util.SnackbarHelper.applyTopInsetOnly
import com.celzero.bravedns.util.Themes
import com.celzero.bravedns.util.Utilities.isAtleastQ
import com.celzero.bravedns.util.handleFrostEffectIfNeeded
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jayveerraj.privacyshield.filterlist.FilterListManager
import com.jayveerraj.privacyshield.trackers.TrackerManager
import dev.androidbroadcast.vbpd.viewBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import java.text.NumberFormat
import java.util.concurrent.TimeUnit

class BlockedActivity : BaseActivity(R.layout.activity_blocked) {
    private val b by viewBinding(ActivityBlockedBinding::bind)
    private val persistentState by inject<PersistentState>()
    private val dnsLogDao by inject<DnsLogDAO>()

    private var rows: List<DnsBlockedHit> = emptyList()
    private var loadJob: Job? = null
    private val nf = NumberFormat.getInstance()
    private val labels = HashMap<Int, String>()

    companion object {
        private const val MAX_ROWS = 300
        private val FIVE_MIN = TimeUnit.MINUTES.toMillis(5)
        private val ONE_HOUR = TimeUnit.HOURS.toMillis(1)
        const val EXTRA_SEARCH = "search"

        fun getIntent(context: Context) = Intent(context, BlockedActivity::class.java)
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

        TempAllowManager.init(this)
        FilterListManager.init(this)
        TrackerManager.init(this)

        b.blPeriodGroup.addOnButtonCheckedListener { _, _, isChecked -> if (isChecked) load() }
        intent.getStringExtra(EXTRA_SEARCH)?.let { b.blSearch.setText(it) }
        b.blSearch.doAfterTextChanged { renderRows() }
        b.blNotifySwitch.isChecked = BlockNotifier.isEnabled(this)
        b.blNotifySwitch.setOnCheckedChangeListener { _, on -> BlockNotifier.setEnabled(this, on) }
        b.blShareBtn.setOnClickListener { shareRows() }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                TempAllowManager.state.collect {
                    renderTemp()
                    renderRows()
                }
            }
        }
        // keeps the "min left" counters and expiry current
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    delay(30_000)
                    renderTemp()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun Context.isDarkThemeOn(): Boolean {
        return resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
    }

    private fun load() {
        val span =
            when (b.blPeriodGroup.checkedButtonId) {
                R.id.bl_period_week -> TimeUnit.DAYS.toMillis(7)
                R.id.bl_period_day -> TimeUnit.DAYS.toMillis(1)
                else -> ONE_HOUR
            }
        val since = System.currentTimeMillis() - span
        loadJob?.cancel()
        loadJob =
            lifecycleScope.launch {
                rows = withContext(Dispatchers.IO) { dnsLogDao.getBlockedSince(since, MAX_ROWS) }
                renderRows()
            }
    }

    private fun renderTemp() {
        val active = TempAllowManager.active()
        b.blTempCard.visibility = if (active.isEmpty()) View.GONE else View.VISIBLE
        b.blTempContainer.removeAllViews()
        val now = System.currentTimeMillis()
        for (e in active) {
            val item = ItemTempAllowBinding.inflate(layoutInflater, b.blTempContainer, false)
            item.taDomain.text = if (e.everything) getString(R.string.bl_everything) else e.domain
            val who = if (e.allApps) getString(R.string.bl_all_apps) else appLabel(e.uid, "", "")
            val minutes = ((e.until - now + 59_999) / 60_000).toInt()
            item.taDetail.text = "$who · " + getString(R.string.bl_min_left, minutes)
            item.taRemove.setOnClickListener { TempAllowManager.revoke(e) }
            b.blTempContainer.addView(item.root)
        }
    }

    private fun renderRows() {
        val q = b.blSearch.text?.toString().orEmpty().trim().lowercase()
        val shown =
            if (q.isEmpty()) {
                rows
            } else {
                rows.filter {
                    it.queryStr.lowercase().contains(q) || appLabel(it.uid, it.appName, it.packageName).lowercase().contains(q)
                }
            }
        b.blSummary.text =
            if (shown.isEmpty()) getString(R.string.bl_empty) else getString(R.string.bl_summary, nf.format(shown.size))

        b.blListContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val now = System.currentTimeMillis()
        for (r in shown) {
            val item = ItemBlockedBinding.inflate(inflater, b.blListContainer, false)
            val domain = r.queryStr.trimEnd('.')
            val app = appLabel(r.uid, r.appName, r.packageName)
            item.blItemDomain.text = domain
            item.blItemApp.text = "$app · ${reason(r.uid, domain)}"
            item.blItemMeta.text =
                getString(
                    R.string.bl_meta,
                    nf.format(r.hits),
                    DateUtils.getRelativeTimeSpanString(r.lastTime, now, DateUtils.MINUTE_IN_MILLIS),
                )
            try {
                item.blItemIcon.setImageDrawable(packageManager.getApplicationIcon(r.packageName))
            } catch (_: Exception) {
                item.blItemIcon.setImageDrawable(packageManager.defaultActivityIcon)
            }

            val always = isAlwaysAllowed(r.uid, domain)
            val temp = TempAllowManager.isAllowed(r.uid, domain)
            item.blItemState.text =
                when {
                    always -> getString(R.string.bl_state_always)
                    temp -> getString(R.string.bl_state_temp)
                    else -> ""
                }
            item.blItemOnce.visibility = if (always || temp) View.GONE else View.VISIBLE
            item.blItemAlways.visibility = if (always) View.GONE else View.VISIBLE
            item.blItemOnce.setOnClickListener { showAllowOnce(r.uid, domain, app) }
            item.blItemAlways.setOnClickListener { showAllowAlways(r.uid, domain, app) }
            b.blListContainer.addView(item.root)
        }
    }

    private fun isKnownApp(uid: Int) = uid >= 0

    private fun shareRows() {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT)
        val data =
            rows.map {
                val d = it.queryStr.trimEnd('.')
                listOf(appLabel(it.uid, it.appName, it.packageName), it.packageName, d, it.hits, fmt.format(it.lastTime), reason(it.uid, d))
            }
        CsvShare.share(this, getString(R.string.bl_title), listOf("app", "package", "domain", "times", "last_blocked", "reason"), data)
    }

    private fun isAlwaysAllowed(uid: Int, domain: String): Boolean {
        val global = DomainRulesManager.status(domain, Constants.UID_EVERYBODY) == DomainRulesManager.Status.TRUST
        return global || (isKnownApp(uid) && DomainRulesManager.status(domain, uid) == DomainRulesManager.Status.TRUST)
    }

    // why it is blocked now; the log does not say which of our lists matched
    private fun reason(uid: Int, domain: String): String {
        val tracker = TrackerManager.lookup(domain)
        return when {
            tracker != null && TrackerManager.isBlocked(uid, domain) -> getString(R.string.bl_reason_tracker, tracker.company)
            FilterListManager.isBlocked(domain) -> getString(R.string.bl_reason_filter)
            else -> getString(R.string.bl_reason_other)
        }
    }

    private fun showAllowOnce(uid: Int, domain: String, app: String) {
        val options = mutableListOf<Pair<String, () -> Unit>>()
        if (isKnownApp(uid)) {
            options += getString(R.string.bl_once_app_5, app) to { TempAllowManager.allow(uid, domain, FIVE_MIN) }
            options += getString(R.string.bl_once_app_60, app) to { TempAllowManager.allow(uid, domain, ONE_HOUR) }
        }
        val all = Constants.UID_EVERYBODY
        options += getString(R.string.bl_once_all_5) to { TempAllowManager.allow(all, domain, FIVE_MIN) }
        options += getString(R.string.bl_once_all_60) to { TempAllowManager.allow(all, domain, ONE_HOUR) }
        MaterialAlertDialogBuilder(this)
            .setTitle(domain)
            .setItems(options.map { it.first }.toTypedArray()) { _, which ->
                options[which].second()
                Toast.makeText(this, R.string.bl_done, Toast.LENGTH_LONG).show()
            }
            .show()
    }

    private fun showAllowAlways(uid: Int, domain: String, app: String) {
        val targets = mutableListOf<Pair<String, Int>>()
        if (isKnownApp(uid)) targets += getString(R.string.bl_always_app, app) to uid
        targets += getString(R.string.bl_always_all) to Constants.UID_EVERYBODY
        MaterialAlertDialogBuilder(this)
            .setTitle(domain)
            .setItems(targets.map { it.first }.toTypedArray()) { _, which ->
                val target = targets[which].second
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        DomainRulesManager.addDomainRule(
                            domain,
                            DomainRulesManager.Status.TRUST,
                            DomainRulesManager.DomainType.DOMAIN,
                            target,
                        )
                    }
                    Toast.makeText(this@BlockedActivity, R.string.bl_done, Toast.LENGTH_LONG).show()
                    renderRows()
                }
            }
            .show()
    }

    private fun appLabel(uid: Int, appName: String, packageName: String): String {
        if (appName.isNotEmpty()) return appName
        labels[uid]?.let { return it }
        val label =
            try {
                val pkg = packageName.ifEmpty { packageManager.getPackagesForUid(uid)?.firstOrNull().orEmpty() }
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            } catch (_: Exception) {
                packageName.ifEmpty { getString(R.string.bl_unknown_app) }
            }
        labels[uid] = label
        return label
    }
}
