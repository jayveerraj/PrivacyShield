// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.filterlist

import android.content.Context
import android.content.SharedPreferences
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.celzero.bravedns.util.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Keeps the user's filter lists (presets and custom URLs), downloads them, and answers
 * "is this domain blocked?" for the tunnel. Blocking applies to every app, like a global
 * domain block rule; the user's own allow (trust) rules still win.
 */
object FilterListManager {
    private const val TAG = "FilterLists"
    private const val PREFS = "filter_lists"
    private const val KEY_LISTS = "lists"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_INTERVAL_HOURS = "interval_hours"
    private const val KEY_WIFI_ONLY = "wifi_only"
    private const val KEY_LAST_UPDATE_RUN = "last_update_run"
    private const val KEY_EXCLUDED = "excluded_uids"
    private const val PERIODIC_WORK = "filter_list_update"
    private const val ONE_TIME_WORK = "filter_list_update_now"
    private const val MAX_DOWNLOAD_BYTES = 64L * 1024 * 1024

    val INTERVAL_CHOICES_HOURS = intArrayOf(0, 6, 12, 24, 72, 168)
    private const val DEFAULT_INTERVAL_HOURS = 24

    data class State(
        val lists: List<FilterList> = emptyList(),
        val enabled: Boolean = true,
        val intervalHours: Int = DEFAULT_INTERVAL_HOURS,
        val wifiOnly: Boolean = false,
        val blockedDomains: Int = 0,
        val updating: Boolean = false,
        val lastUpdateRun: Long = 0L,
        val excludedUids: Set<Int> = emptySet(),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private lateinit var appContext: Context
    private lateinit var prefs: SharedPreferences

    @Volatile private var matcher: FilterRules.Matcher = FilterRules.Matcher.EMPTY
    @Volatile private var ipMatcher: IpRules.Matcher = IpRules.Matcher.EMPTY
    @Volatile private var enabled = true
    @Volatile private var excluded: Set<Int> = emptySet()

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun init(context: Context) {
        if (::appContext.isInitialized) return
        appContext = context.applicationContext
        prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        enabled = prefs.getBoolean(KEY_ENABLED, true)
        excluded = prefs.getStringSet(KEY_EXCLUDED, emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toSet()
        val lists = mergeWithPresets(readLists())
        _state.value =
            State(
                lists = lists,
                enabled = enabled,
                intervalHours = prefs.getInt(KEY_INTERVAL_HOURS, DEFAULT_INTERVAL_HOURS),
                wifiOnly = prefs.getBoolean(KEY_WIFI_ONLY, false),
                lastUpdateRun = prefs.getLong(KEY_LAST_UPDATE_RUN, 0L),
                excludedUids = excluded,
            )
        saveLists(lists)
        schedule()
        scope.launch {
            rebuild()
            // first start, or a list was enabled offline: fetch what is missing
            if (lists.any { it.enabled && !it.isLocal && !file(it).exists() }) updateNow()
        }
    }

    /** True when an enabled filter list blocks [fqdn] (or one of its parent domains). */
    fun isBlocked(fqdn: String?): Boolean {
        if (!enabled || fqdn.isNullOrEmpty()) return false
        return matcher.isBlocked(fqdn)
    }

    /** True when an enabled IP list blocks the IPv4 address [ip]. */
    fun isIpBlocked(ip: String?): Boolean {
        if (!enabled || ip.isNullOrEmpty()) return false
        return ipMatcher.isBlocked(ip)
    }

    /** True when an enabled allowlist (or an exception rule) covers [fqdn]. */
    fun isAllowListed(fqdn: String?): Boolean {
        if (!enabled || fqdn.isNullOrEmpty()) return false
        return matcher.isAllowed(fqdn)
    }

    /** True when the user turned off filter-list blocking for the app with [uid]. */
    fun isExcludedApp(uid: Int): Boolean = uid in excluded

    fun setExcludedApps(uids: Set<Int>) {
        excluded = uids
        prefs.edit().putStringSet(KEY_EXCLUDED, uids.map { it.toString() }.toSet()).apply()
        _state.update { it.copy(excludedUids = uids) }
    }

    /** Text of a list edited in the app ("My blocklist", "My allowlist"). */
    fun readLocal(id: String): String {
        val list = _state.value.lists.firstOrNull { it.id == id } ?: return ""
        val f = file(list)
        return if (f.exists()) f.readText() else ""
    }

    fun saveLocal(id: String, text: String) =
        scope.launch {
            val list = _state.value.lists.firstOrNull { it.id == id && it.isLocal } ?: return@launch
            val f = file(list)
            f.parentFile?.mkdirs()
            f.writeText(text)
            val count = countRules(f)
            mutex.withLock {
                modify(id) { it.copy(ruleCount = count, lastUpdated = System.currentTimeMillis(), lastError = "") }
            }
            rebuild()
        }

    fun setEnabled(on: Boolean) {
        enabled = on
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
        _state.update { it.copy(enabled = on) }
    }

    fun setWifiOnly(on: Boolean) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY, on).apply()
        _state.update { it.copy(wifiOnly = on) }
        schedule()
    }

    fun setIntervalHours(hours: Int) {
        prefs.edit().putInt(KEY_INTERVAL_HOURS, hours).apply()
        _state.update { it.copy(intervalHours = hours) }
        schedule()
    }

    fun setListEnabled(id: String, on: Boolean) =
        scope.launch {
            val list = mutex.withLock { modify(id) { it.copy(enabled = on) } } ?: return@launch
            if (on && !file(list).exists()) updateLists(listOf(list)) else rebuild()
        }

    fun addList(name: String, url: String) =
        scope.launch {
            val list =
                FilterList(
                    id = "custom-" + UUID.randomUUID().toString().take(8),
                    name = name.ifBlank { url },
                    url = url.trim(),
                    enabled = true,
                    builtIn = false,
                )
            mutex.withLock {
                val lists = _state.value.lists + list
                saveLists(lists)
                _state.update { it.copy(lists = lists) }
            }
            updateLists(listOf(list))
        }

    fun editList(id: String, name: String, url: String) =
        scope.launch {
            val list =
                mutex.withLock {
                    modify(id) {
                        it.copy(name = name.ifBlank { url }, url = url.trim(), etag = "", lastModified = "")
                    }
                } ?: return@launch
            file(list).delete()
            if (list.enabled) updateLists(listOf(list)) else rebuild()
        }

    fun deleteList(id: String) =
        scope.launch {
            mutex.withLock {
                val list = _state.value.lists.firstOrNull { it.id == id } ?: return@withLock
                if (list.builtIn) return@withLock
                file(list).delete()
                val lists = _state.value.lists.filterNot { it.id == id }
                saveLists(lists)
                _state.update { it.copy(lists = lists) }
            }
            rebuild()
        }

    fun updateListNow(id: String) =
        scope.launch {
            val list = _state.value.lists.firstOrNull { it.id == id } ?: return@launch
            // forget the cache validators so the list is downloaded again
            mutex.withLock { modify(id) { it.copy(etag = "", lastModified = "") } }
            updateLists(listOf(list.copy(etag = "", lastModified = "")))
        }

    /** Downloads all enabled lists in the background (needs a network connection). */
    fun updateNow() {
        val request =
            OneTimeWorkRequestBuilder<FilterListUpdateWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(ONE_TIME_WORK, ExistingWorkPolicy.KEEP, request)
    }

    /** Called by [FilterListUpdateWorker]. */
    suspend fun updateAllEnabled() {
        updateLists(_state.value.lists.filter { it.enabled })
        val now = System.currentTimeMillis()
        prefs.edit().putLong(KEY_LAST_UPDATE_RUN, now).apply()
        _state.update { it.copy(lastUpdateRun = now) }
    }

    private suspend fun updateLists(all: List<FilterList>) {
        val targets = all.filterNot { it.isLocal }
        if (targets.isEmpty()) {
            rebuild()
            return
        }
        _state.update { it.copy(updating = true) }
        try {
            for (t in targets) {
                val result = download(t)
                mutex.withLock { modify(t.id) { result(it) } }
            }
            rebuild()
        } finally {
            _state.update { it.copy(updating = false) }
        }
    }

    // returns how to update the list's metadata after the download attempt
    private fun download(list: FilterList): (FilterList) -> FilterList {
        val target = file(list)
        val tmp = File(target.parentFile, target.name + ".tmp")
        var conn: HttpURLConnection? = null
        try {
            conn = (URL(list.url).openConnection() as HttpURLConnection)
            conn.connectTimeout = 30_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "PrivacyShield")
            if (target.exists()) {
                if (list.etag.isNotEmpty()) conn.setRequestProperty("If-None-Match", list.etag)
                if (list.lastModified.isNotEmpty()) conn.setRequestProperty("If-Modified-Since", list.lastModified)
            }
            val code = conn.responseCode
            val now = System.currentTimeMillis()
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                Logger.i(TAG, "${list.id}: not modified")
                return { it.copy(lastUpdated = now, lastError = "") }
            }
            if (code != HttpURLConnection.HTTP_OK) {
                return { it.copy(lastError = "HTTP $code") }
            }
            target.parentFile?.mkdirs()
            var total = 0L
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_DOWNLOAD_BYTES) throw IllegalStateException("List is larger than 64 MB")
                        out.write(buf, 0, n)
                    }
                }
            }
            val domains = countRules(tmp, ip = false)
            val ips = countRules(tmp, ip = true)
            // presets know their type; custom lists are whatever most of their lines are
            val isIpList = if (list.builtIn) list.ipList else ips > domains
            val count = if (isIpList) ips else domains
            if (count == 0) {
                tmp.delete()
                return { it.copy(lastError = "No usable rules found") }
            }
            if (!tmp.renameTo(target)) {
                target.delete()
                tmp.renameTo(target)
            }
            val etag = conn.getHeaderField("ETag").orEmpty()
            val lastModified = conn.getHeaderField("Last-Modified").orEmpty()
            Logger.i(TAG, "${list.id}: downloaded $total bytes, $count rules")
            return {
                it.copy(
                    lastUpdated = now,
                    ruleCount = count,
                    lastError = "",
                    etag = etag,
                    lastModified = lastModified,
                    ipList = isIpList,
                )
            }
        } catch (e: Exception) {
            tmp.delete()
            Logger.w(TAG, "${list.id}: download failed: ${e.message}")
            val msg = e.message ?: e.javaClass.simpleName
            return { it.copy(lastError = msg) }
        } finally {
            conn?.disconnect()
        }
    }

    private fun countRules(f: File, ip: Boolean = false): Int {
        var n = 0
        f.bufferedReader().useLines { lines ->
            if (ip) {
                lines.forEach { if (IpRules.parseLine(it) != null) n++ }
            } else {
                lines.forEach { n += FilterRules.parseLine(it, {}, {}) }
            }
        }
        return n
    }

    private suspend fun rebuild() {
        val enabledLists = mutex.withLock { _state.value.lists.filter { it.enabled } }
        val builder = FilterRules.Builder()
        val ipBuilder = IpRules.Builder()
        for (l in enabledLists) {
            val f = file(l)
            if (!f.exists()) continue
            try {
                if (l.ipList) {
                    f.bufferedReader().useLines { lines -> lines.forEach { IpRules.parseLine(it)?.let(ipBuilder::add) } }
                    continue
                }
                // on allowlists every rule allows, whatever its syntax
                val onBlock: (String) -> Unit = if (l.allowList) builder::addAllowed else builder::addBlocked
                f.bufferedReader().useLines { lines ->
                    lines.forEach { FilterRules.parseLine(it, onBlock, builder::addAllowed) }
                }
            } catch (e: Exception) {
                Logger.w(TAG, "${l.id}: read failed: ${e.message}")
            }
        }
        ipMatcher = ipBuilder.build()
        val m = builder.build()
        matcher = m
        _state.update { it.copy(blockedDomains = m.blockedCount) }
        Logger.i(TAG, "matcher rebuilt: ${m.blockedCount} domains from ${enabledLists.size} lists")
    }

    private fun schedule() {
        val wm = WorkManager.getInstance(appContext)
        val hours = prefs.getInt(KEY_INTERVAL_HOURS, DEFAULT_INTERVAL_HOURS)
        if (hours <= 0) {
            wm.cancelUniqueWork(PERIODIC_WORK)
            return
        }
        val network = if (prefs.getBoolean(KEY_WIFI_ONLY, false)) NetworkType.UNMETERED else NetworkType.CONNECTED
        val request =
            PeriodicWorkRequestBuilder<FilterListUpdateWorker>(hours.toLong(), TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(network).setRequiresBatteryNotLow(true).build()
                )
                .setInitialDelay(hours.toLong(), TimeUnit.HOURS)
                .build()
        wm.enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    // must be called with the mutex held; returns the updated list
    private fun modify(id: String, change: (FilterList) -> FilterList): FilterList? {
        var updated: FilterList? = null
        val lists =
            _state.value.lists.map {
                if (it.id == id) change(it).also { u -> updated = u } else it
            }
        if (updated == null) return null
        saveLists(lists)
        _state.update { it.copy(lists = lists) }
        return updated
    }

    // keeps the user's choices, adds presets that are new in this app version
    private fun mergeWithPresets(saved: List<FilterList>): List<FilterList> {
        val known = saved.map { it.id }.toSet()
        return saved + FilterList.PRESETS.filter { it.id !in known }
    }

    private fun readLists(): List<FilterList> {
        val s = prefs.getString(KEY_LISTS, null) ?: return emptyList()
        return try {
            FilterList.listFromJson(s)
        } catch (e: Exception) {
            Logger.w(TAG, "bad saved lists: ${e.message}")
            emptyList()
        }
    }

    private fun saveLists(lists: List<FilterList>) {
        prefs.edit().putString(KEY_LISTS, FilterList.listToJson(lists)).apply()
    }

    private fun file(list: FilterList) = File(File(appContext.filesDir, "filterlists"), "${list.id}.txt")
}
