// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield

import android.content.Context
import com.celzero.bravedns.util.Logger
import com.jayveerraj.privacyshield.filterlist.FilterList
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Adds PrivacyShield's own settings (filter lists, tracker protection, notifications) and the
 * user's own block/allow lists to the app's backup file, and restores them.
 */
object PrivacyShieldBackup {
    private const val TAG = "PsBackup"
    const val FILE_NAME = "privacyshield.json"
    private val PREF_FILES = listOf("filter_lists", "trackers", "block_notifier", "safe_search", "net_profile")
    private val LOCAL_LISTS = listOf(FilterList.MY_BLOCKLIST, FilterList.MY_ALLOWLIST)

    /** Writes the backup file into [dir]; returns it, or null on failure. */
    fun write(context: Context, dir: File): File? =
        try {
            val prefs = JSONObject()
            for (name in PREF_FILES) {
                val values = JSONObject()
                for ((k, v) in context.getSharedPreferences(name, Context.MODE_PRIVATE).all) {
                    val entry =
                        when (v) {
                            is Boolean -> JSONObject().put("t", "b").put("v", v)
                            is Int -> JSONObject().put("t", "i").put("v", v)
                            is Long -> JSONObject().put("t", "l").put("v", v)
                            is Float -> JSONObject().put("t", "f").put("v", v.toDouble())
                            is String -> JSONObject().put("t", "s").put("v", v)
                            is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray(v.map { it.toString() }))
                            else -> null
                        } ?: continue
                    values.put(k, entry)
                }
                prefs.put(name, values)
            }
            val local = JSONObject()
            for (id in LOCAL_LISTS) {
                val f = localFile(context, id)
                if (f.exists()) local.put(id, f.readText())
            }
            val out = File(dir, FILE_NAME)
            out.writeText(JSONObject().put("prefs", prefs).put("local", local).toString())
            out
        } catch (e: Exception) {
            Logger.w(TAG, "backup failed: ${e.message}")
            null
        }

    /** Restores from the unzipped backup in [dir]; older backups without the file are fine. */
    fun restore(context: Context, dir: File) {
        val f = File(dir, FILE_NAME)
        if (!f.exists()) return
        try {
            val root = JSONObject(f.readText())
            val prefs = root.optJSONObject("prefs") ?: JSONObject()
            for (name in PREF_FILES) {
                val values = prefs.optJSONObject(name) ?: continue
                val edit = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear()
                for (k in values.keys()) {
                    val e = values.getJSONObject(k)
                    when (e.getString("t")) {
                        "b" -> edit.putBoolean(k, e.getBoolean("v"))
                        "i" -> edit.putInt(k, e.getInt("v"))
                        "l" -> edit.putLong(k, e.getLong("v"))
                        "f" -> edit.putFloat(k, e.getDouble("v").toFloat())
                        "s" -> edit.putString(k, e.getString("v"))
                        "ss" -> {
                            val a = e.getJSONArray("v")
                            edit.putStringSet(k, (0 until a.length()).map { a.getString(it) }.toSet())
                        }
                    }
                }
                edit.commit()
            }
            val local = root.optJSONObject("local") ?: JSONObject()
            for (id in LOCAL_LISTS) {
                if (!local.has(id)) continue
                val target = localFile(context, id)
                target.parentFile?.mkdirs()
                target.writeText(local.getString(id))
            }
        } catch (e: Exception) {
            Logger.w(TAG, "restore failed: ${e.message}")
        }
    }

    private fun localFile(context: Context, id: String) = File(File(context.filesDir, "filterlists"), "$id.txt")
}
