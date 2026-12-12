// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.filterlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IpRulesTest {
    private fun matcherOf(vararg lines: String): IpRules.Matcher {
        val b = IpRules.Builder()
        lines.forEach { l -> IpRules.parseLine(l)?.let { b.add(it) } }
        return b.build()
    }

    @Test
    fun matchesCidrsAndSingleIpsFromCommonFormats() {
        val m = matcherOf("1.10.16.0/20 ; SBL256894", "5.6.7.8", "# comment", "9.9.0.0/16 # note")
        assertTrue(m.isBlocked("1.10.31.255"))
        assertFalse(m.isBlocked("1.10.32.0"))
        assertTrue(m.isBlocked("5.6.7.8"))
        assertTrue(m.isBlocked("::ffff:9.9.1.1"))
        assertFalse(m.isBlocked("5.6.7.9"))
        assertFalse(m.isBlocked("2001:db8::1"))
    }

    @Test
    fun neverBlocksPrivateOrReservedNetworks() {
        assertNull(IpRules.parseLine("192.168.1.0/24"))
        assertNull(IpRules.parseLine("10.0.0.0/8"))
        assertNull(IpRules.parseLine("0.0.0.0/8"))
        assertNull(IpRules.parseLine("172.0.0.0/8"))
    }

    @Test
    fun mergesOverlappingRanges() {
        val m = matcherOf("2.0.0.0/16", "2.0.128.0/17", "2.1.0.0/16")
        assertEquals(1, m.rangeCount)
        assertTrue(m.isBlocked("2.1.255.255"))
    }
}
