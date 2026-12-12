// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.filterlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CnameUncloakTest {
    private val blocked = setOf("collect.tracker.example")

    @Test
    fun findsBlockedAliasIgnoringQueriedNameAndCase() {
        val hit =
            CnameUncloak.firstBlocked("metrics.shop.example.", "metrics.shop.example, Collect.Tracker.Example.") {
                it in blocked
            }
        assertEquals("collect.tracker.example", hit)
    }

    @Test
    fun noAliasOrHarmlessAliasLetsThrough() {
        assertNull(CnameUncloak.firstBlocked("www.shop.example", "") { it in blocked })
        assertNull(CnameUncloak.firstBlocked("www.shop.example", "shop.cdn.example") { it in blocked })
    }
}
