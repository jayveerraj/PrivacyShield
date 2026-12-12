// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.filterlist

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.celzero.bravedns.R
import com.celzero.bravedns.databinding.ActivityFilterListsBinding
import com.celzero.bravedns.databinding.DialogFilterListBinding
import com.celzero.bravedns.databinding.ItemFilterListBinding
import com.celzero.bravedns.service.PersistentState
import com.celzero.bravedns.ui.BaseActivity
import com.celzero.bravedns.util.SnackbarHelper.applyTopInsetOnly
import com.celzero.bravedns.util.Themes
import com.celzero.bravedns.util.UIUtils
import com.celzero.bravedns.util.Utilities.isAtleastQ
import com.celzero.bravedns.util.handleFrostEffectIfNeeded
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.androidbroadcast.vbpd.viewBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.android.ext.android.inject
import java.text.NumberFormat

class FilterListsActivity : BaseActivity(R.layout.activity_filter_lists) {
    private val b by viewBinding(ActivityFilterListsBinding::bind)
    private val persistentState by inject<PersistentState>()

    companion object {
        fun getIntent(context: Context) = Intent(context, FilterListsActivity::class.java)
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
        setupListeners()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                FilterListManager.state.collect { render(it) }
            }
        }
    }

    private fun Context.isDarkThemeOn(): Boolean {
        return resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
    }

    private fun setupListeners() {
        // setters are idempotent, so re-setting the same value from render() is harmless
        b.flMasterSwitch.setOnCheckedChangeListener { _, checked -> FilterListManager.setEnabled(checked) }
        b.flWifiSwitch.setOnCheckedChangeListener { _, checked -> FilterListManager.setWifiOnly(checked) }
        b.flIntervalRow.setOnClickListener { showIntervalDialog() }
        b.flUpdateBtn.setOnClickListener { FilterListManager.updateNow() }
        b.flAddBtn.setOnClickListener { showEditDialog(null) }
        b.flExcludeBtn.setOnClickListener { showExcludedApps() }
        SafeSearch.init(this)
        b.flSafesearchSwitch.isChecked = SafeSearch.isEnabled()
        b.flSafesearchSwitch.setOnCheckedChangeListener { _, on -> SafeSearch.setEnabled(this, on) }
    }

    private fun showLocalEditor(list: FilterList) {
        val d = DialogFilterListBinding.inflate(layoutInflater)
        // reuses the add-list dialog: the name field is hidden, the URL field holds the domains
        d.flDialogNameLayout.visibility = View.GONE
        d.flDialogUrlLayout.hint = getString(R.string.fl_local_domains)
        d.flDialogUrlLayout.helperText = getString(R.string.fl_local_help)
        d.flDialogUrl.inputType =
            android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        d.flDialogUrl.maxLines = 12
        d.flDialogUrl.minLines = 6
        d.flDialogUrl.setText(FilterListManager.readLocal(list.id))
        MaterialAlertDialogBuilder(this)
            .setTitle(list.name)
            .setView(d.root)
            .setPositiveButton(R.string.fl_save) { _, _ ->
                FilterListManager.saveLocal(list.id, d.flDialogUrl.text?.toString().orEmpty())
            }
            .setNegativeButton(R.string.fl_cancel, null)
            .show()
    }

    private fun showExcludedApps() {
        lifecycleScope.launch {
            val apps = withContext(Dispatchers.IO) { InstalledApps.load(this@FilterListsActivity) }
            val excluded = FilterListManager.state.value.excludedUids.toMutableSet()
            val labels =
                apps.map { if (it.suggested) getString(R.string.fl_exclude_suggested, it.label) else it.label }
            val checked = apps.map { it.uid in excluded }.toBooleanArray()
            MaterialAlertDialogBuilder(this@FilterListsActivity)
                .setTitle(R.string.fl_exclude_title)
                .setMultiChoiceItems(labels.toTypedArray(), checked) { _, which, isChecked ->
                    if (isChecked) excluded += apps[which].uid else excluded -= apps[which].uid
                }
                .setPositiveButton(R.string.fl_save) { _, _ -> FilterListManager.setExcludedApps(excluded) }
                .setNegativeButton(R.string.fl_cancel, null)
                .show()
        }
    }

    private fun render(s: FilterListManager.State) {
        b.flMasterSwitch.isChecked = s.enabled
        b.flWifiSwitch.isChecked = s.wifiOnly
        b.flProgress.visibility = if (s.updating) View.VISIBLE else View.GONE
        b.flUpdateBtn.isEnabled = !s.updating

        val labels = resources.getStringArray(R.array.fl_interval_labels)
        val idx = FilterListManager.INTERVAL_CHOICES_HOURS.indexOf(s.intervalHours)
        b.flIntervalValue.text = labels.getOrElse(idx) { "${s.intervalHours} h" }

        val count = NumberFormat.getInstance().format(s.blockedDomains)
        b.flSummary.text =
            when {
                s.updating -> getString(R.string.fl_updating)
                s.lastUpdateRun > 0 -> getString(R.string.fl_summary_last_run, count, ago(s.lastUpdateRun))
                else -> getString(R.string.fl_summary, count)
            }

        b.flListContainer.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val errorColor = UIUtils.fetchColor(this, R.attr.accentBad)
        val normalColor = b.flSummary.currentTextColor
        for (list in s.lists) {
            val item = ItemFilterListBinding.inflate(inflater, b.flListContainer, false)
            item.flItemName.text = list.name
            item.flItemUrl.text = if (list.isLocal) getString(R.string.fl_local_hint) else list.url
            when {
                list.isLocal -> {
                    item.flItemStatus.text =
                        if (list.ruleCount == 0) {
                            getString(R.string.fl_local_empty)
                        } else {
                            getString(R.string.fl_rules, NumberFormat.getInstance().format(list.ruleCount))
                        }
                    item.flItemStatus.setTextColor(normalColor)
                }
                list.lastError.isNotEmpty() -> {
                    item.flItemStatus.text = getString(R.string.fl_error, list.lastError)
                    item.flItemStatus.setTextColor(errorColor)
                }
                list.lastUpdated == 0L -> {
                    item.flItemStatus.text = getString(R.string.fl_not_downloaded)
                    item.flItemStatus.setTextColor(normalColor)
                }
                else -> {
                    item.flItemStatus.text =
                        getString(
                            R.string.fl_rules_updated,
                            NumberFormat.getInstance().format(list.ruleCount),
                            ago(list.lastUpdated),
                        )
                    item.flItemStatus.setTextColor(normalColor)
                }
            }
            item.flItemSwitch.isChecked = list.enabled
            item.flItemSwitch.setOnCheckedChangeListener { _, checked ->
                FilterListManager.setListEnabled(list.id, checked)
            }
            item.root.setOnClickListener { if (list.isLocal) showLocalEditor(list) else showListActions(list) }
            b.flListContainer.addView(item.root)
        }
    }

    private fun ago(time: Long): CharSequence =
        DateUtils.getRelativeTimeSpanString(time, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)

    private fun showIntervalDialog() {
        val labels = resources.getStringArray(R.array.fl_interval_labels)
        val current = FilterListManager.INTERVAL_CHOICES_HOURS.indexOf(FilterListManager.state.value.intervalHours)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.fl_auto_update)
            .setSingleChoiceItems(labels, current) { d, which ->
                FilterListManager.setIntervalHours(FilterListManager.INTERVAL_CHOICES_HOURS[which])
                d.dismiss()
            }
            .setNegativeButton(R.string.fl_cancel, null)
            .show()
    }

    private fun showListActions(list: FilterList) {
        val actions = mutableListOf(getString(R.string.fl_update_now))
        if (!list.builtIn) {
            actions += getString(R.string.fl_edit)
            actions += getString(R.string.fl_delete)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(list.name)
            .setItems(actions.toTypedArray()) { _, which ->
                when (which) {
                    0 -> FilterListManager.updateListNow(list.id)
                    1 -> showEditDialog(list)
                    2 -> confirmDelete(list)
                }
            }
            .show()
    }

    private fun confirmDelete(list: FilterList) {
        MaterialAlertDialogBuilder(this)
            .setMessage(getString(R.string.fl_delete_confirm, list.name))
            .setPositiveButton(R.string.fl_delete) { _, _ -> FilterListManager.deleteList(list.id) }
            .setNegativeButton(R.string.fl_cancel, null)
            .show()
    }

    private fun showEditDialog(list: FilterList?) {
        val d = DialogFilterListBinding.inflate(layoutInflater)
        if (list != null) {
            d.flDialogName.setText(list.name)
            d.flDialogUrl.setText(list.url)
        }
        val dialog =
            MaterialAlertDialogBuilder(this)
                .setTitle(if (list == null) R.string.fl_add else R.string.fl_edit)
                .setView(d.root)
                .setPositiveButton(R.string.fl_save, null)
                .setNegativeButton(R.string.fl_cancel, null)
                .show()
        // validate before closing, so a typo doesn't lose what was entered
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val name = d.flDialogName.text?.toString().orEmpty().trim()
            val url = d.flDialogUrl.text?.toString().orEmpty().trim()
            if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) {
                d.flDialogUrlLayout.error = getString(R.string.fl_invalid_url)
                return@setOnClickListener
            }
            if (list == null) FilterListManager.addList(name, url) else FilterListManager.editList(list.id, name, url)
            dialog.dismiss()
        }
    }
}
