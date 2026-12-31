package com.songi.timetracker

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * 화면이 꺼지는 순간(UsageMonitorService 가 ACTION_SCREEN_OFF 를 받으면) 바로 실행되는 워커.
 *  - 오늘 사용시간 스냅샷을 최신으로 갱신하고,
 *  - 21:00 이후 아직 못 보낸 오늘 기록 · 놓친 지난 날 기록이 있으면 시트로 즉시 보낸다.
 *  - 21:00 전에는 당일 사용시간을 보내지 않는다.
 */
class ScreenOffWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {

    override fun doWork(): Result {
        val ctx = applicationContext
        val prefs = Prefs(ctx)
        if (!UsageSync.canSend(ctx, prefs)) return Result.success()
        try {
            UsageSync.collectAndSendIfDue(ctx, prefs, System.currentTimeMillis())
        } catch (_: Throwable) {
        }
        return Result.success()
    }
}
