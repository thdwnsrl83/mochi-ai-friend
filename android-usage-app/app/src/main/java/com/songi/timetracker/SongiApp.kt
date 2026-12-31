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
            UsageMonitorService.ensureChannel(this)
        } catch (_: Throwable) {
        }
        try {
            // WorkManager 주기 최소값인 15분마다 실행 (v1.1: 30분 → 15분)
            val req = PeriodicWorkRequestBuilder<PeriodicWorker>(15, TimeUnit.MINUTES)
                .setInitialDelay(1, TimeUnit.MINUTES)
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
