// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.trackers

import com.celzero.bravedns.database.DnsDomainHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackerReportTest {

    private val db =
        mapOf(
            "ads.adco.com" to TrackerManager.Tracker("AdCo", "Advertising", block = true),
            "adco-cdn.net" to TrackerManager.Tracker("AdCo", "Advertising", block = false),
            "metrics.example.org" to TrackerManager.Tracker("Metrics", "Analytics", block = true),
        )

    private fun lookup(d: String) = TrackerManager.lookup(db, d)

    @Test
    fun lookupMatchesSubdomainsButNotParentsOrTld() {
        assertEquals("AdCo", lookup("x.ads.adco.com.")?.company)
        assertEquals("AdCo", lookup("ADCO-CDN.net")?.company)
        assertNull(lookup("adco.com"))
        assertNull(lookup("com"))
    }

    @Test
    fun groupsByAppAndCompanyAndSkipsNonTrackers() {
        val hits =
            listOf(
                DnsDomainHit(10, "com.game", "Game", "ads.adco.com", isBlocked = true, hits = 5),
                DnsDomainHit(10, "com.game", "Game", "ads.adco.com", isBlocked = false, hits = 1),
                DnsDomainHit(10, "com.game", "Game", "img.adco-cdn.net", isBlocked = false, hits = 2),
                DnsDomainHit(10, "com.game", "Game", "api.game.com", isBlocked = false, hits = 50),
                DnsDomainHit(20, "com.news", "News", "metrics.example.org", isBlocked = true, hits = 20),
            )
        val report = TrackerReport.build(hits, ::lookup)

        assertEquals(listOf(20, 10), report.map { it.uid })
        val game = report[1]
        assertEquals("Game", game.appName)
        assertEquals(8, game.attempts)
        assertEquals(5, game.blocked)
        assertEquals(1, game.companies.size)
        val adco = game.companies[0]
        assertEquals("AdCo", adco.company)
        assertEquals(listOf("ads.adco.com", "img.adco-cdn.net"), adco.domains.map { it.domain })
        assertEquals(6, adco.domains[0].attempts)
        assertEquals(5, adco.domains[0].blocked)
    }
}
