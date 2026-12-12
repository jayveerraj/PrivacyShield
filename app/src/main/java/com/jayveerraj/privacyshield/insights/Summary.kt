// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.insights

import com.celzero.bravedns.database.DnsLogDAO
import com.jayveerraj.privacyshield.trackers.TrackerManager
import com.jayveerraj.privacyshield.trackers.TrackerReport

/** Totals for the dashboard card and the weekly summary. */
data class Summary(
    val lookups: Int,
    val blocked: Int,
    val trackerAttempts: Int,
    val trackerBlocked: Int,
    val trackerApps: Int,
    val topApps: List<String>,
    val topCompanies: List<String>,
) {
    companion object {
        // blocking database reads; call off the main thread
        fun compute(dao: DnsLogDAO, since: Long): Summary {
            val counts = dao.getCountsSince(since)
            val report = TrackerReport.build(dao.getDomainHitsSince(since), TrackerManager::lookup)
            val companies =
                report.flatMap { it.companies }
                    .groupBy { it.company }
                    .mapValues { (_, v) -> v.sumOf { it.attempts } }
                    .entries.sortedByDescending { it.value }
                    .take(3)
                    .map { it.key }
            return Summary(
                lookups = counts.total,
                blocked = counts.blocked,
                trackerAttempts = report.sumOf { it.attempts },
                trackerBlocked = report.sumOf { it.blocked },
                trackerApps = report.size,
                topApps = report.take(3).map { it.appName.ifEmpty { it.packageName } },
                topCompanies = companies,
            )
        }
    }
}
