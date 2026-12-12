// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.trackers

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Wi-Fi profile: on Wi-Fi networks the user hasn't marked as trusted (cafés, hotels, airports),
 * tracker protection runs in strict mode. The Wi-Fi name is only known when Android lets the
 * app see it (location permission); when unknown, nothing changes.
 */
object NetworkProfile {
    private const val PREFS = "net_profile"
    private const val KEY_ENABLED = "strict_untrusted_wifi"
    private const val KEY_TRUSTED = "trusted_ssids"

    data class State(val enabled: Boolean = false, val ssid: String? = null, val trusted: Set<String> = emptySet()) {
        val onUntrustedWifi: Boolean get() = ssid != null && ssid !in trusted
    }

    private var appContext: Context? = null
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _state.value =
            _state.value.copy(enabled = p.getBoolean(KEY_ENABLED, false), trusted = p.getStringSet(KEY_TRUSTED, emptySet()).orEmpty())
    }

    /** Called by the VPN service whenever the underlying network changes. */
    fun onNetwork(ssid: String?) {
        _state.value = _state.value.copy(ssid = normalize(ssid))
    }

    /** True when strict tracker blocking applies because of the current network. */
    fun strictNow(): Boolean {
        val s = _state.value
        return s.enabled && s.onUntrustedWifi
    }

    fun setEnabled(on: Boolean) {
        prefs()?.edit()?.putBoolean(KEY_ENABLED, on)?.apply()
        _state.value = _state.value.copy(enabled = on)
    }

    fun setTrusted(ssid: String, trusted: Boolean) {
        val s = if (trusted) _state.value.trusted + ssid else _state.value.trusted - ssid
        prefs()?.edit()?.putStringSet(KEY_TRUSTED, s)?.apply()
        _state.value = _state.value.copy(trusted = s)
    }

    private fun prefs() = appContext?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // WifiInfo wraps names in quotes and reports "<unknown ssid>" without permission
    internal fun normalize(ssid: String?): String? {
        val s = ssid?.trim()?.removeSurrounding("\"") ?: return null
        return if (s.isEmpty() || s == "<unknown ssid>") null else s
    }
}
