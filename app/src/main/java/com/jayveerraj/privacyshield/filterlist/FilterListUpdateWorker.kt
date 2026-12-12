// SPDX-License-Identifier: GPL-3.0-or-later
package com.jayveerraj.privacyshield.filterlist

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.jayveerraj.privacyshield.trackers.TrackerManager

class FilterListUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        FilterListManager.init(applicationContext)
        TrackerManager.init(applicationContext)
        FilterListManager.updateAllEnabled()
        TrackerManager.update()
        return Result.success()
    }
}
