// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.filterlist

import com.celzero.bravedns.service.DomainRulesManager
import com.celzero.bravedns.util.Constants
import com.jayveerraj.privacyshield.allow.TempAllowManager
import com.jayveerraj.privacyshield.trackers.TrackerManager

/**
 * CNAME uncloaking: a tracker can hide behind a harmless-looking name of the site itself
 * (metrics.shop.example -> CNAME -> collect.tracker.example). The DNS answer lists every alias,
 * so each one is checked against the filter lists and the tracker database.
 */
object CnameUncloak {

    /** The alias that should block this answer for [uid], or null to let it through. */
    fun blockedTarget(uid: Int, qName: String?, targetsCsv: String?): String? {
        if (qName.isNullOrEmpty() || targetsCsv.isNullOrEmpty()) return null
        // the user's own decisions about the queried name always win
        if (DomainRulesManager.getAggregatedDomainRule(qName, uid).first == DomainRulesManager.Status.TRUST) return null
        if (DomainRulesManager.getAggregatedDomainRule(qName, Constants.UID_EVERYBODY).first == DomainRulesManager.Status.TRUST) {
            return null
        }
        if (FilterListManager.isAllowListed(qName)) return null
        val useLists = !FilterListManager.isExcludedApp(uid)
        return firstBlocked(qName, targetsCsv) { t ->
            if (TempAllowManager.isAllowed(uid, t)) return@firstBlocked false
            if (DomainRulesManager.status(t, uid) == DomainRulesManager.Status.TRUST) return@firstBlocked false
            if (DomainRulesManager.status(t, Constants.UID_EVERYBODY) == DomainRulesManager.Status.TRUST) return@firstBlocked false
            (useLists && FilterListManager.isBlocked(t)) || TrackerManager.isBlocked(uid, t)
        }
    }

    internal fun firstBlocked(qName: String, targetsCsv: String, isBlocked: (String) -> Boolean): String? {
        val q = qName.trimEnd('.').lowercase()
        return targetsCsv
            .split(',')
            .map { it.trim().trimEnd('.').lowercase() }
            .filter { it.isNotEmpty() && it != q && it.contains('.') }
            .firstOrNull(isBlocked)
    }
}
