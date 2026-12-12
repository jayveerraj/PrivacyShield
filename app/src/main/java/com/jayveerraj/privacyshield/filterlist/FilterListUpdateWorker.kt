// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.filterlist

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

class FilterListUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        FilterListManager.init(applicationContext)
        FilterListManager.updateAllEnabled()
        return Result.success()
    }
}
