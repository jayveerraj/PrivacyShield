// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.filterlist

import org.json.JSONArray
import org.json.JSONObject

data class FilterList(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean,
    val builtIn: Boolean,
    val lastUpdated: Long = 0L,
    val ruleCount: Int = 0,
    val lastError: String = "",
    val etag: String = "",
    val lastModified: String = "",
) {
    fun toJson(): JSONObject =
        JSONObject()
            .put("id", id)
            .put("name", name)
            .put("url", url)
            .put("enabled", enabled)
            .put("builtIn", builtIn)
            .put("lastUpdated", lastUpdated)
            .put("ruleCount", ruleCount)
            .put("lastError", lastError)
            .put("etag", etag)
            .put("lastModified", lastModified)

    companion object {
        fun fromJson(o: JSONObject) =
            FilterList(
                id = o.getString("id"),
                name = o.getString("name"),
                url = o.getString("url"),
                enabled = o.optBoolean("enabled"),
                builtIn = o.optBoolean("builtIn"),
                lastUpdated = o.optLong("lastUpdated"),
                ruleCount = o.optInt("ruleCount"),
                lastError = o.optString("lastError"),
                etag = o.optString("etag"),
                lastModified = o.optString("lastModified"),
            )

        fun listToJson(lists: List<FilterList>): String =
            JSONArray().apply { lists.forEach { put(it.toJson()) } }.toString()

        fun listFromJson(s: String): List<FilterList> {
            val a = JSONArray(s)
            return (0 until a.length()).map { fromJson(a.getJSONObject(it)) }
        }

        // Well-known public lists. Only the first two are on by default: together they cover
        // most ads and trackers without breaking common sites.
        val PRESETS =
            listOf(
                FilterList(
                    "adguard-dns",
                    "AdGuard DNS filter (ads and trackers)",
                    "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt",
                    enabled = true,
                    builtIn = true,
                ),
                FilterList(
                    "stevenblack",
                    "StevenBlack Unified hosts (ads and malware)",
                    "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
                    enabled = true,
                    builtIn = true,
                ),
                FilterList(
                    "easylist",
                    "EasyList (ads, domain rules only)",
                    "https://easylist.to/easylist/easylist.txt",
                    enabled = false,
                    builtIn = true,
                ),
                FilterList(
                    "easyprivacy",
                    "EasyPrivacy (trackers, domain rules only)",
                    "https://easylist.to/easylist/easyprivacy.txt",
                    enabled = false,
                    builtIn = true,
                ),
                FilterList(
                    "hagezi-multi",
                    "HaGeZi Multi Normal (ads, trackers, malware)",
                    "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/multi-onlydomains.txt",
                    enabled = false,
                    builtIn = true,
                ),
                FilterList(
                    "hagezi-pro",
                    "HaGeZi Multi Pro (stricter)",
                    "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/pro-onlydomains.txt",
                    enabled = false,
                    builtIn = true,
                ),
                FilterList(
                    "hagezi-tif-mini",
                    "HaGeZi Threat Intelligence Mini (malware, phishing, scams)",
                    "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/tif.mini-onlydomains.txt",
                    enabled = false,
                    builtIn = true,
                ),
                FilterList(
                    "oisd-small",
                    "OISD Small (ads, low breakage)",
                    "https://small.oisd.nl/domainswild2",
                    enabled = false,
                    builtIn = true,
                ),
                FilterList(
                    "peterlowe",
                    "Peter Lowe's ad and tracking server list",
                    "https://pgl.yoyo.org/adservers/serverlist.php?hostformat=hosts&showintro=0&mimetype=plaintext",
                    enabled = false,
                    builtIn = true,
                ),
                FilterList(
                    "1hosts-lite",
                    "1Hosts Lite (ads and trackers)",
                    "https://o0.pages.dev/Lite/domains.txt",
                    enabled = false,
                    builtIn = true,
                ),
            )
    }
}
