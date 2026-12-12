// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.filterlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilterRulesTest {

    private fun matcherOf(vararg lines: String): FilterRules.Matcher {
        val b = FilterRules.Builder()
        lines.forEach { FilterRules.parseLine(it, b::addBlocked, b::addAllowed) }
        return b.build()
    }

    private fun parsed(line: String): List<String> {
        val out = mutableListOf<String>()
        FilterRules.parseLine(line, { out += "block:$it" }, { out += "allow:$it" })
        return out
    }

    @Test
    fun parsesEachListFormat() {
        assertEquals(listOf("block:ads.example.com"), parsed("0.0.0.0 ads.example.com"))
        assertEquals(listOf("block:a.example.com", "block:b.example.com"), parsed("127.0.0.1 a.example.com b.example.com # x"))
        assertEquals(listOf("block:tracker.example.com"), parsed("Tracker.Example.com"))
        assertEquals(listOf("block:example.net"), parsed("*.example.net"))
        assertEquals(listOf("block:example.org"), parsed("||example.org^"))
        assertEquals(listOf("block:example.org"), parsed("||example.org^\$important"))
        assertEquals(listOf("allow:good.example.org"), parsed("@@||good.example.org^"))
    }

    @Test
    fun skipsCommentsLocalNamesAndPageLevelRules() {
        assertEquals(emptyList<String>(), parsed("# comment"))
        assertEquals(emptyList<String>(), parsed("! comment"))
        assertEquals(emptyList<String>(), parsed("[Adblock Plus 2.0]"))
        assertEquals(emptyList<String>(), parsed("127.0.0.1 localhost"))
        assertEquals(emptyList<String>(), parsed("0.0.0.0 0.0.0.0"))
        assertEquals(emptyList<String>(), parsed("127.0.0.1 localhost.localdomain"))
        assertEquals(emptyList<String>(), parsed("||example.com/ads/banner.js"))
        assertEquals(emptyList<String>(), parsed("||example.com^\$domain=site.com"))
        assertEquals(emptyList<String>(), parsed("||example.com^\$badfilter"))
        assertEquals(emptyList<String>(), parsed("example.com##.ad-banner"))
        assertEquals(emptyList<String>(), parsed("1.2.3.4"))
    }

    @Test
    fun blocksDomainAndSubdomainsButNotParents() {
        val m = matcherOf("||ads.example.com^")
        assertTrue(m.isBlocked("ads.example.com"))
        assertTrue(m.isBlocked("x.y.ads.example.com"))
        assertTrue(m.isBlocked("ADS.example.com."))
        assertFalse(m.isBlocked("example.com"))
        assertFalse(m.isBlocked("badads.example.com"))
    }

    @Test
    fun exceptionRuleWinsOverBlockRule() {
        val m = matcherOf("||example.com^", "@@||cdn.example.com^")
        assertTrue(m.isBlocked("ads.example.com"))
        assertFalse(m.isBlocked("cdn.example.com"))
        assertFalse(m.isBlocked("img.cdn.example.com"))
    }

    @Test
    fun neverMatchesBareTopLevelDomain() {
        val m = matcherOf("example.com")
        assertFalse(m.isBlocked("com"))
        assertFalse(m.isBlocked("other.com"))
    }

    @Test
    fun allowCheckCoversSubdomains() {
        val m = matcherOf("||ads.example.com^", "@@||cdn.example.com^")
        assertTrue(m.isAllowed("img.cdn.example.com"))
        assertFalse(m.isAllowed("ads.example.com"))
    }

    @Test
    fun deduplicatesAcrossLists() {
        val m = matcherOf("ads.example.com", "0.0.0.0 ads.example.com", "||ads.example.com^")
        assertEquals(1, m.blockedCount)
    }
}
