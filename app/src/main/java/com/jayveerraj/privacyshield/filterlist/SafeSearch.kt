// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.filterlist

import android.content.Context

/**
 * Family mode: answers Google, Bing and YouTube lookups with the addresses those services
 * publish for enforced SafeSearch / Restricted Mode, so every app and browser gets filtered
 * results and can't switch it off.
 */
object SafeSearch {
    private const val PREFS = "safe_search"
    private const val KEY_ENABLED = "enabled"
    private const val QTYPE_A = 1L
    private const val QTYPE_AAAA = 28L

    @Volatile private var enabled = false
    private var appContext: Context? = null

    // forcesafesearch.google.com
    private val GOOGLE = Pair("216.239.38.120", "2001:4860:4802:32::78")
    // restrictmoderate.youtube.com
    private val YOUTUBE = Pair("216.239.38.119", "2001:4860:4802:32::77")
    // strict.bing.com has no IPv6; "::" makes apps fall back to IPv4
    private val BING = Pair("204.79.197.220", "::")

    private val GOOGLE_HOST = Regex("^(www\\.)?google\\.(com|[a-z]{2}|co\\.[a-z]{2}|com\\.[a-z]{2})$")
    private val YOUTUBE_HOSTS =
        setOf("www.youtube.com", "m.youtube.com", "youtube.com", "youtubei.googleapis.com",
            "youtube.googleapis.com", "www.youtube-nocookie.com", "music.youtube.com")
    private val BING_HOSTS = setOf("www.bing.com", "bing.com")

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        enabled = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)
    }

    fun isEnabled() = enabled

    fun setEnabled(context: Context, on: Boolean) {
        enabled = on
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
    }

    /** The forced answer (csv of ips) for this query, or null to resolve normally. */
    fun answerFor(fqdn: String?, qtype: Long): String? {
        if (!enabled) return null
        return forcedAnswer(fqdn, qtype)
    }

    internal fun forcedAnswer(fqdn: String?, qtype: Long): String? {
        if (fqdn.isNullOrEmpty() || (qtype != QTYPE_A && qtype != QTYPE_AAAA)) return null
        val d = fqdn.trimEnd('.').lowercase()
        val ips =
            when {
                d in YOUTUBE_HOSTS -> YOUTUBE
                d in BING_HOSTS -> BING
                GOOGLE_HOST.matches(d) -> GOOGLE
                else -> return null
            }
        return if (qtype == QTYPE_A) ips.first else ips.second
    }
}
