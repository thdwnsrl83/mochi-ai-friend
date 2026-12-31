package com.songi.timetracker

import android.app.Application
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

class SongiApp : Application() {

    override fun onCreate() {
        super.onCreate()
        try {
            val req = PeriodicWorkRequestBuilder<PeriodicWorker>(30, TimeUnit.MINUTES)
                .setInitialDelay(3, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(this)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val WORK_NAME = "songi-usage-periodic"
        const val ACTION_SENT = "com.songi.timetracker.ACTION_SENT"
    }
}
