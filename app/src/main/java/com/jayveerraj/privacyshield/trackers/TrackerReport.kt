// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.trackers

import com.celzero.bravedns.database.DnsDomainHit

/** Which apps contacted which tracking companies, built from the DNS log. */
object TrackerReport {

    data class DomainStat(val domain: String, val attempts: Int, val blocked: Int)

    data class CompanyStat(
        val company: String,
        val category: String,
        val attempts: Int,
        val blocked: Int,
        val domains: List<DomainStat>,
    )

    data class AppStat(
        val uid: Int,
        val appName: String,
        val packageName: String,
        val attempts: Int,
        val blocked: Int,
        val companies: List<CompanyStat>,
    )

    /** Apps sorted by tracking attempts, most first; each app's companies sorted the same way. */
    fun build(hits: List<DnsDomainHit>, lookup: (String) -> TrackerManager.Tracker?): List<AppStat> {
        // uid -> company -> domain -> (attempts, blocked)
        val byApp = LinkedHashMap<Int, MutableMap<TrackerManager.Tracker, MutableMap<String, IntArray>>>()
        val names = HashMap<Int, Pair<String, String>>()
        for (h in hits) {
            val t = lookup(h.queryStr) ?: continue
            val domain = h.queryStr.trimEnd('.').lowercase()
            val companies = byApp.getOrPut(h.uid) { HashMap() }
            // the same company can appear with different block flags in the database; key by name
            val key = companies.keys.firstOrNull { it.company == t.company } ?: t
            val counts = companies.getOrPut(key) { HashMap() }.getOrPut(domain) { IntArray(2) }
            counts[0] += h.hits
            if (h.isBlocked) counts[1] += h.hits
            if (names[h.uid]?.first.isNullOrEmpty()) names[h.uid] = Pair(h.appName, h.packageName)
        }
        return byApp
            .map { (uid, companies) ->
                val companyStats =
                    companies
                        .map { (t, domains) ->
                            val ds =
                                domains
                                    .map { (d, c) -> DomainStat(d, c[0], c[1]) }
                                    .sortedByDescending { it.attempts }
                            CompanyStat(t.company, t.category, ds.sumOf { it.attempts }, ds.sumOf { it.blocked }, ds)
                        }
                        .sortedByDescending { it.attempts }
                val (appName, pkg) = names[uid] ?: Pair("", "")
                AppStat(
                    uid,
                    appName,
                    pkg,
                    companyStats.sumOf { it.attempts },
                    companyStats.sumOf { it.blocked },
                    companyStats,
                )
            }
            .sortedByDescending { it.attempts }
    }
}
