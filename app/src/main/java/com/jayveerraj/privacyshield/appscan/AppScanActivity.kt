// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.appscan

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.celzero.bravedns.R
import com.celzero.bravedns.databinding.ActivityAppScanBinding
import com.celzero.bravedns.databinding.ItemAppScanBinding
import com.celzero.bravedns.service.PersistentState
import com.celzero.bravedns.ui.BaseActivity
import com.celzero.bravedns.util.SnackbarHelper.applyTopInsetOnly
import com.celzero.bravedns.util.Themes
import com.celzero.bravedns.util.UIUtils
import com.celzero.bravedns.util.Utilities.isAtleastQ
import com.celzero.bravedns.util.handleFrostEffectIfNeeded
import dev.androidbroadcast.vbpd.viewBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject

class AppScanActivity : BaseActivity(R.layout.activity_app_scan) {
    private val b by viewBinding(ActivityAppScanBinding::bind)
    private val persistentState by inject<PersistentState>()

    companion object {
        fun getIntent(context: Context) = Intent(context, AppScanActivity::class.java)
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
        b.asScanBtn.setOnClickListener { scan() }
        scan()
    }

    private fun Context.isDarkThemeOn(): Boolean {
        return resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
    }

    private fun scan() {
        b.asScanBtn.isEnabled = false
        b.asProgress.visibility = View.VISIBLE
        b.asSummary.text = getString(R.string.as_scanning)
        lifecycleScope.launch {
            val results =
                withContext(Dispatchers.IO) {
                    AppScanner.scan(applicationContext) { done, total ->
                        runOnUiThread {
                            b.asProgress.max = maxOf(total, 1)
                            b.asProgress.setProgressCompat(done, true)
                        }
                    }
                }
            b.asScanBtn.isEnabled = true
            b.asProgress.visibility = View.GONE
            render(results)
        }
    }

    private fun render(results: List<AppScanner.Result>) {
        val withTrackers = results.count { it.trackers.isNotEmpty() }
        b.asSummary.text = getString(R.string.as_summary, results.size, withTrackers, results.sumOf { it.trackers.size })
        b.asList.removeAllViews()
        val good = UIUtils.fetchColor(this, R.attr.accentGood)
        val warn = UIUtils.fetchColor(this, R.attr.accentWarning)
        val bad = UIUtils.fetchColor(this, R.attr.accentBad)
        for (r in results) {
            val item = ItemAppScanBinding.inflate(layoutInflater, b.asList, false)
            item.asItemName.text = r.label
            item.asItemTrackers.text =
                if (r.trackers.isEmpty()) getString(R.string.as_no_trackers)
                else getString(R.string.as_trackers, r.trackers.size, r.trackers.joinToString(", "))
            item.asItemPerms.text =
                if (r.permissions.isEmpty()) getString(R.string.as_no_perms)
                else getString(R.string.as_perms, r.permissions.joinToString(", "))
            val grade = AppScanner.grade(r.score)
            item.asItemGrade.text = grade
            item.asItemGrade.setTextColor(
                when (grade) {
                    "A", "B" -> good
                    "C" -> warn
                    else -> bad
                }
            )
            try {
                item.asItemIcon.setImageDrawable(packageManager.getApplicationIcon(r.packageName))
            } catch (_: Exception) {
                item.asItemIcon.setImageDrawable(packageManager.defaultActivityIcon)
            }
            // opens Android's app settings, where permissions can be revoked
            item.root.setOnClickListener {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", r.packageName, null))
                )
            }
            b.asList.addView(item.root)
        }
    }
}
