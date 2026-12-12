// SPDX-License-Identifier: GPL-3.0-or-later
package com.celzero.bravedns.database

/** One row of [DnsLogDAO.getDomainHitsSince]: how often an app looked up a domain. */
data class DnsDomainHit(
    val uid: Int,
    val packageName: String,
    val appName: String,
    val queryStr: String,
    val isBlocked: Boolean,
    val hits: Int,
)
