// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.appscan

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.celzero.bravedns.util.Logger
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/**
 * Finds tracking code built into installed apps (by matching class names in their APKs with
 * the Exodus Privacy tracker signatures) and the sensitive permissions they were granted,
 * and turns both into a simple privacy score. Nothing is uploaded; the signatures are
 * downloaded from Exodus Privacy.
 */
object AppScanner {
    private const val TAG = "AppScan"
    private const val EXODUS_URL = "https://reports.exodus-privacy.eu.org/api/trackers"
    private val SIGNATURE_MAX_AGE = TimeUnit.DAYS.toMillis(7)
    private val DEX_ENTRY = Regex("classes\\d*\\.dex")

    data class Signature(val name: String, val prefixes: List<String>)

    data class Result(
        val uid: Int,
        val packageName: String,
        val label: String,
        val trackers: List<String>,
        val permissions: List<String>,
        val score: Int,
    )

    private val SENSITIVE =
        mapOf(
            Manifest.permission.ACCESS_FINE_LOCATION to "Location",
            Manifest.permission.ACCESS_COARSE_LOCATION to "Location",
            "android.permission.ACCESS_BACKGROUND_LOCATION" to "Location (always)",
            Manifest.permission.CAMERA to "Camera",
            Manifest.permission.RECORD_AUDIO to "Microphone",
            Manifest.permission.READ_CONTACTS to "Contacts",
            Manifest.permission.GET_ACCOUNTS to "Accounts",
            Manifest.permission.READ_SMS to "SMS",
            Manifest.permission.RECEIVE_SMS to "SMS",
            Manifest.permission.READ_CALL_LOG to "Call log",
            Manifest.permission.READ_PHONE_STATE to "Phone",
            "android.permission.READ_PHONE_NUMBERS" to "Phone",
            Manifest.permission.READ_CALENDAR to "Calendar",
            Manifest.permission.BODY_SENSORS to "Body sensors",
            "android.permission.ACTIVITY_RECOGNITION" to "Physical activity",
            Manifest.permission.READ_EXTERNAL_STORAGE to "Photos and files",
            "android.permission.READ_MEDIA_IMAGES" to "Photos and files",
            "android.permission.READ_MEDIA_VIDEO" to "Photos and files",
        )

    /** 100 is best: each tracker SDK and each sensitive permission costs points. */
    fun score(trackerCount: Int, permissionCount: Int): Int =
        100 - minOf(50, trackerCount * 10) - minOf(50, permissionCount * 8)

    fun grade(score: Int): String =
        when {
            score >= 85 -> "A"
            score >= 70 -> "B"
            score >= 55 -> "C"
            score >= 40 -> "D"
            else -> "E"
        }

    /** Names of the trackers whose signature matches one of the (sorted) class names. */
    fun matchTrackers(sortedClasses: List<String>, signatures: List<Signature>): List<String> =
        signatures
            .filter { s -> s.prefixes.any { p -> hasPrefix(sortedClasses, p) } }
            .map { it.name }
            .distinct()

    private fun hasPrefix(sorted: List<String>, prefix: String): Boolean {
        var i = sorted.binarySearch(prefix)
        if (i < 0) i = -i - 1
        return i < sorted.size && sorted[i].startsWith(prefix)
    }

    /** "com.foo.|com.bar\\.sdk" -> ["com.foo.", "com.bar.sdk"]; regex-only parts are dropped. */
    fun parseSignature(codeSignature: String): List<String> =
        codeSignature
            .split('|')
            .map { it.trim().replace("\\.", ".") }
            .filter { it.length >= 4 && it.none { c -> c in "()*+?^$[]{}\\" } }

    fun loadSignatures(context: Context): List<Signature> {
        val f = File(File(context.filesDir, "trackers"), "exodus.json")
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > SIGNATURE_MAX_AGE) download(f)
        if (!f.exists()) return emptyList()
        return try {
            val trackers = JSONObject(f.readText()).getJSONObject("trackers")
            trackers.keys().asSequence().mapNotNull { k ->
                val t = trackers.getJSONObject(k)
                val prefixes = parseSignature(t.optString("code_signature"))
                if (prefixes.isEmpty()) null else Signature(t.optString("name"), prefixes)
            }.toList()
        } catch (e: Exception) {
            Logger.w(TAG, "bad signatures: ${e.message}")
            emptyList()
        }
    }

    private fun download(target: File) {
        var conn: HttpURLConnection? = null
        try {
            conn = URL(EXODUS_URL).openConnection() as HttpURLConnection
            conn.connectTimeout = 30_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("User-Agent", "PrivacyShield")
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            JSONObject(text).getJSONObject("trackers")
            target.parentFile?.mkdirs()
            target.writeText(text)
        } catch (e: Exception) {
            Logger.w(TAG, "signature download failed: ${e.message}")
        } finally {
            conn?.disconnect()
        }
    }

    /** Scans user-installed apps; [progress] gets (done, total). Results cached per app version. */
    fun scan(context: Context, progress: (Int, Int) -> Unit): List<Result> {
        val signatures = loadSignatures(context)
        val pm = context.packageManager
        val cacheFile = File(context.filesDir, "appscan.json")
        val cache =
            try {
                JSONObject(cacheFile.readText())
            } catch (_: Exception) {
                JSONObject()
            }
        val newCache = JSONObject()
        @Suppress("DEPRECATION")
        val packages =
            pm.getInstalledPackages(PackageManager.GET_PERMISSIONS).filter { p ->
                val ai = p.applicationInfo ?: return@filter false
                val system = ai.flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
                    ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP == 0
                !system && p.packageName != context.packageName
            }
        val results = ArrayList<Result>()
        packages.forEachIndexed { i, p ->
            progress(i, packages.size)
            val ai = p.applicationInfo ?: return@forEachIndexed
            val version = versionOf(p)
            val cached = cache.optJSONObject(p.packageName)
            val trackers =
                if (cached != null && cached.optLong("version") == version && cached.optInt("sigs") == signatures.size) {
                    val a = cached.getJSONArray("trackers")
                    (0 until a.length()).map { a.getString(it) }
                } else {
                    matchTrackers(classNames(ai), signatures)
                }
            newCache.put(
                p.packageName,
                JSONObject().put("version", version).put("sigs", signatures.size).put("trackers", JSONArray(trackers)),
            )
            val perms = grantedSensitive(p)
            results +=
                Result(ai.uid, p.packageName, pm.getApplicationLabel(ai).toString(), trackers, perms, score(trackers.size, perms.size))
        }
        progress(packages.size, packages.size)
        try {
            cacheFile.writeText(newCache.toString())
        } catch (_: Exception) {
        }
        return results.sortedWith(compareBy<Result>({ it.score }, { it.label.lowercase() }))
    }

    private fun versionOf(p: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            p.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            p.versionCode.toLong()
        }

    private fun grantedSensitive(p: PackageInfo): List<String> {
        val names = p.requestedPermissions ?: return emptyList()
        val flags = p.requestedPermissionsFlags ?: return emptyList()
        return names.indices
            .filter { it < flags.size && flags[it] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0 }
            .mapNotNull { SENSITIVE[names[it]] }
            .distinct()
    }

    // sorted class names ("com.foo.Bar") from every dex file of the app's APKs
    private fun classNames(ai: ApplicationInfo): List<String> {
        val names = HashSet<String>()
        val apks = listOfNotNull(ai.sourceDir) + (ai.splitSourceDirs?.toList() ?: emptyList())
        for (apk in apks) {
            try {
                ZipFile(apk).use { zip ->
                    for (e in zip.entries()) {
                        if (!DEX_ENTRY.matches(e.name)) continue
                        val bytes = zip.getInputStream(e).use { it.readBytes() }
                        readDexClassNames(bytes, names)
                    }
                }
            } catch (ex: Exception) {
                Logger.w(TAG, "can't read $apk: ${ex.message}")
            }
        }
        return names.sorted()
    }

    // type descriptors ("Lcom/foo/Bar;") from the dex type_ids table
    internal fun readDexClassNames(dex: ByteArray, into: MutableSet<String>) {
        if (dex.size < 0x70) return
        val buf = ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN)
        val stringIdsOff = buf.getInt(0x3C)
        val typeIdsSize = buf.getInt(0x40)
        val typeIdsOff = buf.getInt(0x44)
        for (i in 0 until typeIdsSize) {
            val strIdx = buf.getInt(typeIdsOff + i * 4)
            var p = buf.getInt(stringIdsOff + strIdx * 4)
            // skip the uleb128 length
            while (dex[p].toInt() and 0x80 != 0) p++
            p++
            if (dex[p] != 'L'.code.toByte()) continue
            val start = p + 1
            var end = start
            while (end < dex.size && dex[end] != ';'.code.toByte() && dex[end] != 0.toByte()) end++
            into.add(String(dex, start, end - start, Charsets.ISO_8859_1).replace('/', '.'))
        }
    }
}
