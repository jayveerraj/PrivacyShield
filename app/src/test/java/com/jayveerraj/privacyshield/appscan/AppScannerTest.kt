// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.appscan

import org.junit.Assert.assertEquals
import org.junit.Test

class AppScannerTest {
    @Test
    fun parsesSignaturesAndMatchesClassPrefixes() {
        assertEquals(listOf("com.databerries.", "com.geolocstation."), AppScanner.parseSignature("com.databerries.|com.geolocstation."))
        assertEquals(listOf("com.krux.androidsdk"), AppScanner.parseSignature("com.krux\\.androidsdk|(a|b)"))

        val classes = listOf("com.example.app.Main", "com.krux.androidsdk.Krux", "io.other.Thing").sorted()
        val sigs =
            listOf(
                AppScanner.Signature("Krux", listOf("com.krux.androidsdk")),
                AppScanner.Signature("Teemo", listOf("com.databerries.")),
            )
        assertEquals(listOf("Krux"), AppScanner.matchTrackers(classes, sigs))
    }

    @Test
    fun scoreDropsWithTrackersAndPermissions() {
        assertEquals(100, AppScanner.score(0, 0))
        assertEquals(64, AppScanner.score(2, 2))
        assertEquals(0, AppScanner.score(9, 9))
        assertEquals("A", AppScanner.grade(100))
        assertEquals("E", AppScanner.grade(0))
    }
}
