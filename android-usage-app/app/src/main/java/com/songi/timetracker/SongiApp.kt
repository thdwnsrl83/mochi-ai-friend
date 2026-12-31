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
            // WorkManager 주기 최소값인 15분마다 실행 — '화면 꺼짐 시간 자동 유지' + '미전송 기록 재시도' 전용
            // (당일 사용시간은 21:00 알람 이후에만 전송된다)
            val req = PeriodicWorkRequestBuilder<PeriodicWorker>(15, TimeUnit.MINUTES)
                .setInitialDelay(1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(this)
                .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        } catch (_: Throwable) {
        }
        // 매일 오후 9시 자동 전송 알람 예약
        SendSchedule.scheduleNext(this)
    }

    companion object {
        const val WORK_NAME = "songi-usage-periodic"
        const val ACTION_SENT = "com.songi.timetracker.ACTION_SENT"
    }
}
