// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield

import android.content.Context
import com.celzero.bravedns.data.AppConfig
import com.celzero.bravedns.service.PersistentState
import com.celzero.bravedns.util.Logger
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** One-time defaults that differ from the app PrivacyShield is based on. */
object FirstRunSetup : KoinComponent {
    private const val TAG = "FirstRun"
    private const val PREFS = "ps_setup"
    private const val KEY_DNS = "default_dns_applied"

    // Quad9: non-profit, no logging, blocks malware. Ads are blocked on the phone by the
    // filter lists, where the user can still allow a domain once.
    private const val DEFAULT_DOH_URL = "https://dns.quad9.net/dns-query"

    private val appConfig by inject<AppConfig>()
    private val persistentState by inject<PersistentState>()

    suspend fun run(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_DNS, false)) return
        try {
            // only replace the inherited default; never a DNS the user picked
            if (persistentState.dnsType == AppConfig.DnsType.RETHINK_REMOTE.type) {
                val quad9 = appConfig.getAllDefaultDoHEndpoints().firstOrNull { it.dohURL == DEFAULT_DOH_URL }
                if (quad9 != null) {
                    quad9.isSelected = true
                    appConfig.handleDoHChanges(quad9)
                    Logger.i(TAG, "default dns set to ${quad9.dohName}")
                }
            }
            prefs.edit().putBoolean(KEY_DNS, true).apply()
        } catch (e: Exception) {
            Logger.w(TAG, "default dns not applied: ${e.message}")
        }
    }
}
