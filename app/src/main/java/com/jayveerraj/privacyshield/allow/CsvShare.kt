// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.allow

import android.content.Context
import android.content.Intent

/** Shares a table as CSV text through the Android share sheet. */
object CsvShare {
    fun share(context: Context, title: String, header: List<String>, rows: List<List<Any>>) {
        val csv = buildString {
            appendLine(header.joinToString(",") { cell(it) })
            rows.forEach { r -> appendLine(r.joinToString(",") { cell(it.toString()) }) }
        }
        val send =
            Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, title)
                .putExtra(Intent.EXTRA_TEXT, csv)
        context.startActivity(Intent.createChooser(send, title))
    }

    internal fun cell(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
