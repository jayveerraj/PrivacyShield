// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.allow

import com.celzero.bravedns.util.Constants
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TempAllowManagerTest {
    private val now = 1_000_000L
    private val app = 10123

    private fun allowed(list: List<TempAllowManager.Entry>, uid: Int, d: String) =
        TempAllowManager.matches(list, uid, d, now)

    @Test
    fun appEntryAllowsOnlyThatAppAndSubdomains() {
        val list = listOf(TempAllowManager.Entry(app, "ads.example.com", now + 60_000))
        assertTrue(allowed(list, app, "ads.example.com"))
        assertTrue(allowed(list, app, "x.ads.example.com."))
        assertFalse(allowed(list, app, "example.com"))
        assertFalse(allowed(list, app, "badads.example.com"))
        assertFalse(allowed(list, 999, "ads.example.com"))
        assertFalse(allowed(list, Constants.UID_EVERYBODY, "ads.example.com"))
    }

    @Test
    fun allAppsEntryAllowsEveryApp() {
        val list = listOf(TempAllowManager.Entry(Constants.UID_EVERYBODY, "cdn.example.com", now + 60_000))
        assertTrue(allowed(list, app, "cdn.example.com"))
        assertTrue(allowed(list, Constants.UID_EVERYBODY, "cdn.example.com"))
    }

    @Test
    fun expiredEntriesAllowNothing() {
        val list = listOf(TempAllowManager.Entry(Constants.UID_EVERYBODY, "cdn.example.com", now))
        assertFalse(allowed(list, app, "cdn.example.com"))
    }

    @Test
    fun pauseEntryAllowsEveryDomainOnlyInThatApp() {
        val list = listOf(TempAllowManager.Entry(app, TempAllowManager.ALL_DOMAINS, now + 60_000))
        assertTrue(allowed(list, app, "ads.example.com"))
        assertTrue(allowed(list, app, "tracker.example.org"))
        assertFalse(allowed(list, 999, "ads.example.com"))
    }
}
