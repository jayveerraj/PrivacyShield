// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.trackers

import android.content.Context
import android.content.SharedPreferences
import com.celzero.bravedns.util.Logger
import com.jayveerraj.privacyshield.filterlist.FilterListManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * App tracking protection: knows which domains belong to which tracking company and blocks
 * them for every app, except apps the user exempts. The user's own Trust rules still win.
 *
 * Two public tracker databases are downloaded at runtime (see README for their licenses):
 * an app tracker list curated to avoid breaking apps (used for blocking; its "ignore" entries
 * are only reported), and a larger web tracker list (used for company names, and for blocking
 * in strict mode).
 */
object TrackerManager {
    private const val TAG = "Trackers"
    private const val PREFS = "trackers"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_STRICT = "strict"
    private const val KEY_EXEMPT = "exempt_uids"
    private const val KEY_UPDATED = "updated"

    const val APP_TRACKERS_URL =
        "https://raw.githubusercontent.com/duckduckgo/tracker-blocklists/main/app/android-tds.json"
    const val WEB_TRACKERS_URL =
        "https://raw.githubusercontent.com/disconnectme/disconnect-tracking-protection/master/services.json"

    const val CATEGORY_APP = "App tracker"
    private val STRICT_CATEGORIES =
        setOf("Advertising", "Analytics", "FingerprintingInvasive", "FingerprintingGeneral", "Cryptomining")
    // categories of the web list that are reported but would break normal use if blocked
    private val SKIPPED_CATEGORIES = setOf("Content", "ConsentManagers", "Anti-fraud")

    data class Tracker(val company: String, val category: String, val block: Boolean)

    data class State(
        val enabled: Boolean = true,
        val strict: Boolean = false,
        val exemptUids: Set<Int> = emptySet(),
        val trackerCount: Int = 0,
        val updated: Long = 0L,
        val updating: Boolean = false,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var appContext: Context
    private lateinit var prefs: SharedPreferences

    @Volatile private var trackers: Map<String, Tracker> = emptyMap()
    @Volatile private var enabled = true
    @Volatile private var strict = false
    @Volatile private var exempt: Set<Int> = emptySet()

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        enabled = prefs.getBoolean(KEY_ENABLED, true)
        strict = prefs.getBoolean(KEY_STRICT, false)
        exempt = prefs.getStringSet(KEY_EXEMPT, emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toSet()
        _state.value =
            State(enabled = enabled, strict = strict, exemptUids = exempt, updated = prefs.getLong(KEY_UPDATED, 0L))
        scope.launch {
            rebuild()
            // the update job downloads both filter lists and tracker databases
            if (!appFile().exists() || !webFile().exists()) FilterListManager.updateNow()
        }
    }

    /** Company and category of [fqdn] or one of its parent domains, if it is a known tracker. */
    fun lookup(fqdn: String?): Tracker? = lookup(trackers, fqdn)

    /** True when tracker protection blocks [fqdn] for the app with [uid]. */
    fun isBlocked(uid: Int, fqdn: String?): Boolean {
        if (!enabled || uid in exempt) return false
        val t = lookup(fqdn) ?: return false
        if (FilterListManager.isAllowListed(fqdn)) return false
        return t.block || ((strict || NetworkProfile.strictNow()) && t.category in STRICT_CATEGORIES)
    }

    fun setEnabled(on: Boolean) {
        enabled = on
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
        _state.update { it.copy(enabled = on) }
    }

    fun setStrict(on: Boolean) {
        strict = on
        prefs.edit().putBoolean(KEY_STRICT, on).apply()
        _state.update { it.copy(strict = on) }
    }

    fun setExempt(uid: Int, isExempt: Boolean) {
        val s = if (isExempt) exempt + uid else exempt - uid
        exempt = s
        prefs.edit().putStringSet(KEY_EXEMPT, s.map { it.toString() }.toSet()).apply()
        _state.update { it.copy(exemptUids = s) }
    }

    /** Downloads both tracker databases if they changed. Called by the filter list update job. */
    suspend fun update() {
        _state.update { it.copy(updating = true) }
        try {
            val a = fetch(APP_TRACKERS_URL, appFile())
            val w = fetch(WEB_TRACKERS_URL, webFile())
            if (a || w) {
                val now = System.currentTimeMillis()
                prefs.edit().putLong(KEY_UPDATED, now).apply()
                _state.update { it.copy(updated = now) }
            }
            rebuild()
        } finally {
            _state.update { it.copy(updating = false) }
        }
    }

    // returns true when the file is now up to date (downloaded or not modified)
    private fun fetch(url: String, target: File): Boolean {
        val etagKey = "etag_" + target.name
        val tmp = File(target.parentFile, target.name + ".tmp")
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 30_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("User-Agent", "PrivacyShield")
            val etag = prefs.getString(etagKey, "").orEmpty()
            if (target.exists() && etag.isNotEmpty()) conn.setRequestProperty("If-None-Match", etag)
            when (conn.responseCode) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> true
                HttpURLConnection.HTTP_OK -> {
                    target.parentFile?.mkdirs()
                    conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                    // only keep files that parse, so a bad download never replaces a good one
                    JSONObject(tmp.readText())
                    if (!tmp.renameTo(target)) {
                        target.delete()
                        tmp.renameTo(target)
                    }
                    prefs.edit().putString(etagKey, conn.getHeaderField("ETag").orEmpty()).apply()
                    true
                }
                else -> {
                    Logger.w(TAG, "fetch $url: HTTP ${conn.responseCode}")
                    false
                }
            }
        } catch (e: Exception) {
            tmp.delete()
            Logger.w(TAG, "fetch $url failed: ${e.message}")
            false
        } finally {
            conn?.disconnect()
        }
    }

    private fun rebuild() {
        val map = HashMap<String, Tracker>(8192)
        // web list first, so the app list (which decides blocking) overrides it
        readJson(webFile())?.let { parseWebList(it, map) }
        readJson(appFile())?.let { parseAppList(it, map) }
        trackers = map
        _state.update { it.copy(trackerCount = map.size) }
        Logger.i(TAG, "tracker database: ${map.size} domains")
    }

    private fun readJson(f: File): JSONObject? {
        if (!f.exists()) return null
        return try {
            JSONObject(f.readText())
        } catch (e: Exception) {
            Logger.w(TAG, "bad tracker file ${f.name}: ${e.message}")
            null
        }
    }

    // checks the domain and each parent domain, but never the bare top-level domain
    internal fun lookup(map: Map<String, Tracker>, fqdn: String?): Tracker? {
        if (fqdn.isNullOrEmpty() || map.isEmpty()) return null
        val d = fqdn.trim().trimEnd('.').lowercase()
        var start = 0
        while (true) {
            val dot = d.indexOf('.', start)
            if (dot < 0) return null
            map[d.substring(start)]?.let { return it }
            start = dot + 1
        }
    }

    // {"trackers": {"domain": {"owner": {"displayName": ...}, "default": "block" | "ignore"}}}
    internal fun parseAppList(root: JSONObject, into: MutableMap<String, Tracker>) {
        val list = root.optJSONObject("trackers") ?: return
        for (key in list.keys()) {
            val t = list.optJSONObject(key) ?: continue
            val domain = key.lowercase()
            val owner = t.optJSONObject("owner")
            val company =
                owner?.optString("displayName").orEmpty().ifEmpty { owner?.optString("name").orEmpty() }.ifEmpty { domain }
            val category = into[domain]?.category ?: CATEGORY_APP
            into[domain] = Tracker(company, category, t.optString("default") == "block")
        }
    }

    // {"categories": {"Advertising": [{"Company": {"https://company.example/": ["domain", ...]}}]}}
    internal fun parseWebList(root: JSONObject, into: MutableMap<String, Tracker>) {
        val categories = root.optJSONObject("categories") ?: return
        for (category in categories.keys()) {
            if (category in SKIPPED_CATEGORIES) continue
            val entries = categories.optJSONArray(category) ?: continue
            for (i in 0 until entries.length()) {
                val entry = entries.optJSONObject(i) ?: continue
                for (company in entry.keys()) {
                    val sites = entry.optJSONObject(company) ?: continue
                    for (site in sites.keys()) {
                        val domains: JSONArray = sites.optJSONArray(site) ?: continue
                        for (j in 0 until domains.length()) {
                            val d = domains.optString(j).trim().lowercase()
                            if (d.isEmpty() || !d.contains('.') || into.containsKey(d)) continue
                            into[d] = Tracker(company, category, block = false)
                        }
                    }
                }
            }
        }
    }

    private fun appFile() = File(File(appContext.filesDir, "trackers"), "app.json")

    private fun webFile() = File(File(appContext.filesDir, "trackers"), "web.json")
}
