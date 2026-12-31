package com.songi.timetracker

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * 15분마다 백그라운드로 실행 (WorkManager):
 *  1) '30초로 자동 유지'가 켜져 있고 화면 꺼짐 시간이 30초보다 길어졌으면 다시 30초로 맞춤
 *  2) '자동 전송'이 켜져 있으면 오늘 실제 앱 사용시간을 시트(DeviceUsage)로 전송
 *     (화면이 꺼질 때는 UsageMonitorService → ScreenOffWorker 가 즉시 한 번 더 보낸다)
 */
class PeriodicWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {

    override fun doWork(): Result {
        val ctx = applicationContext
        val prefs = Prefs(ctx)

        // 1) 화면 꺼짐 30초 자동 유지
        try {
            ScreenTimeout.enforceIfNeeded(ctx, prefs.auto30)
        } catch (_: Throwable) {
        }

        // 2) 시트 자동 전송
        if (!UsageSync.canSend(ctx, prefs)) return Result.success()

        val now = System.currentTimeMillis()
        try {
            // 6시간에 한 번은 시트의 무료시간·칩 단가(Config)를 읽어와 최신값으로 맞춤
            UsageSync.refreshConfigIfStale(prefs, now)
            UsageSync.collectAndSend(ctx, prefs, now)
        } catch (_: Throwable) {
        }
        return Result.success()
    }
}
