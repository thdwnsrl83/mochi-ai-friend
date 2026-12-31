package com.songi.timetracker

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * 화면이 꺼지는 순간(UsageMonitorService 가 ACTION_SCREEN_OFF 를 받으면) 바로 실행되는 워커.
 * 자동 전송이 켜져 있고 기기 주인·권한이 준비되어 있으면, 그때까지의 오늘 사용시간을 집계해
 * 시트(DeviceUsage)로 즉시 보낸다. (실패해도 다음 15분 주기 전송이 다시 보낸다)
 */
class ScreenOffWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {

    override fun doWork(): Result {
        val ctx = applicationContext
        val prefs = Prefs(ctx)
        if (!UsageSync.canSend(ctx, prefs)) return Result.success()
        try {
            UsageSync.collectAndSend(ctx, prefs, System.currentTimeMillis())
        } catch (_: Throwable) {
        }
        return Result.success()
    }
}
