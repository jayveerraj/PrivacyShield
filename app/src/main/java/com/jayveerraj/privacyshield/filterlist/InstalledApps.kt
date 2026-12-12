// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.filterlist

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager

/** Installed apps that can use the internet, for app pickers. */
object InstalledApps {

    data class App(val uid: Int, val label: String, val packageName: String, val suggested: Boolean)

    // banking and payment apps often refuse to work when anything they contact is blocked
    private val BANKING_PREFIXES =
        listOf(
            "com.phonepe.", "net.one97.paytm", "com.google.android.apps.nbu.paisa", "in.org.npci.",
            "com.sbi.", "com.csam.icici", "com.snapwork.hdfc", "com.hdfcbank.", "com.axis.mobile",
            "com.msf.kbank", "com.kotak", "com.bankofbaroda.", "com.infrasoft.uboi", "com.canarabank.",
            "com.pnb.", "com.idbibank.", "com.yesbank", "com.indusind.", "com.fss.", "com.mobikwik",
            "com.freecharge", "com.dreamplug.androidapp", "com.whatsapp.w4b", "com.paypal.",
            "com.zerodha.", "com.upstox.", "com.groww.", "com.nextbillion.groww",
        )

    fun isSuggested(packageName: String): Boolean = BANKING_PREFIXES.any { packageName.startsWith(it) }

    /** User-installed apps with internet permission, suggested (banking) apps first, then by name. */
    fun load(context: Context): List<App> {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val packages: List<PackageInfo> = pm.getInstalledPackages(PackageManager.GET_PERMISSIONS)
        return packages
            .asSequence()
            .filter { p ->
                val ai = p.applicationInfo ?: return@filter false
                val system = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
                    ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0
                !system && p.packageName != context.packageName &&
                    p.requestedPermissions?.contains(Manifest.permission.INTERNET) == true
            }
            .map { p ->
                val ai = p.applicationInfo!!
                App(ai.uid, pm.getApplicationLabel(ai).toString(), p.packageName, isSuggested(p.packageName))
            }
            .distinctBy { it.uid }
            .sortedWith(compareBy<App>({ !it.suggested }, { it.label.lowercase() }))
            .toList()
    }
}
