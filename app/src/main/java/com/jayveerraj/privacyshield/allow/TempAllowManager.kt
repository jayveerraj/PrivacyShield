// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.allow

import android.content.Context
import android.content.SharedPreferences
import com.celzero.bravedns.util.Constants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Allow once": lets a blocked domain (and its subdomains) through for a short time, for one
 * app or for all apps. Wins over every block, including the user's own block rules, and
 * expires on its own. Survives app restarts until it expires.
 */
object TempAllowManager {
    private const val PREFS = "temp_allow"
    private const val KEY = "entries"

    data class Entry(val uid: Int, val domain: String, val until: Long) {
        val allApps: Boolean get() = uid == Constants.UID_EVERYBODY
        val everything: Boolean get() = domain == ALL_DOMAINS
    }

    /** Domain value that pauses all blocking for the entry's app. */
    const val ALL_DOMAINS = "*"

    private var prefs: SharedPreferences? = null

    @Volatile private var entries: List<Entry> = emptyList()
    private val _state = MutableStateFlow<List<Entry>>(emptyList())
    val state: StateFlow<List<Entry>> = _state.asStateFlow()

    fun init(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        val now = System.currentTimeMillis()
        val loaded =
            p.getStringSet(KEY, emptySet()).orEmpty().mapNotNull { s ->
                // uid|until|domain
                val parts = s.split('|', limit = 3)
                if (parts.size != 3) return@mapNotNull null
                val uid = parts[0].toIntOrNull() ?: return@mapNotNull null
                val until = parts[1].toLongOrNull() ?: return@mapNotNull null
                Entry(uid, parts[2], until)
            }
        publish(loaded.filter { it.until > now })
    }

    /** Allows [domain] for [uid] (or all apps with [Constants.UID_EVERYBODY]) for [durationMs]. */
    @Synchronized
    fun allow(uid: Int, domain: String, durationMs: Long) {
        val d = domain.trim().trimEnd('.').lowercase()
        val now = System.currentTimeMillis()
        val kept = entries.filter { it.until > now && !(it.uid == uid && it.domain == d) }
        publish(kept + Entry(uid, d, now + durationMs))
    }

    @Synchronized
    fun revoke(entry: Entry) {
        publish(entries.filterNot { it.uid == entry.uid && it.domain == entry.domain })
    }

    /** Active (not yet expired) entries, soonest to expire first. */
    fun active(): List<Entry> {
        val now = System.currentTimeMillis()
        return entries.filter { it.until > now }.sortedBy { it.until }
    }

    /** True when all blocking is paused for [uid] (or for all apps). */
    fun isPaused(uid: Int): Boolean {
        val now = System.currentTimeMillis()
        return entries.any { it.everything && it.until > now && (it.uid == uid || it.allApps) }
    }

    /** True when [fqdn] is temporarily allowed for [uid], either for that app or for all apps. */
    fun isAllowed(uid: Int, fqdn: String?): Boolean {
        val list = entries
        if (list.isEmpty() || fqdn.isNullOrEmpty()) return false
        return matches(list, uid, fqdn, System.currentTimeMillis())
    }

    internal fun matches(list: List<Entry>, uid: Int, fqdn: String, now: Long): Boolean {
        val d = fqdn.trim().trimEnd('.').lowercase()
        for (e in list) {
            if (e.until <= now) continue
            if (e.uid != uid && !e.allApps) continue
            if (e.everything || d == e.domain || d.endsWith("." + e.domain)) return true
        }
        return false
    }

    private fun publish(list: List<Entry>) {
        entries = list
        _state.value = list
        prefs?.edit()?.putStringSet(KEY, list.map { "${it.uid}|${it.until}|${it.domain}" }.toSet())?.apply()
    }
}
