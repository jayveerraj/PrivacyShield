// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.filterlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SafeSearchTest {
    @Test
    fun rewritesSearchAndVideoHostsOnly() {
        assertEquals("216.239.38.120", SafeSearch.forcedAnswer("www.google.co.in.", 1))
        assertEquals("2001:4860:4802:32::78", SafeSearch.forcedAnswer("google.com", 28))
        assertEquals("216.239.38.119", SafeSearch.forcedAnswer("m.youtube.com", 1))
        assertEquals("::", SafeSearch.forcedAnswer("www.bing.com", 28))
        assertNull(SafeSearch.forcedAnswer("mail.google.com", 1))
        assertNull(SafeSearch.forcedAnswer("www.google.com", 65))
    }
}
