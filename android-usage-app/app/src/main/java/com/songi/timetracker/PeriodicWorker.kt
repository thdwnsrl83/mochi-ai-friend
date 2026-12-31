package com.songi.timetracker

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * 15분마다 백그라운드로 실행 (WorkManager):
 *  1) 화면 꺼짐 시간(prefs.screenOffMs: 15초/30초/1분) 자동 유지 — 길어졌으면 다시 맞춤
 *  2) 오늘 사용시간 스냅샷 갱신 + '미전송 전날 기록 재시도'
 *     — 당일 사용시간은 21:00 전에는 보내지 않는다. 21:00 이후 아직 못 보낸 오늘 기록과
 *       놓친 지난 날 기록이 있으면 이때 즉시 전송된다.
 */
class PeriodicWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {

    override fun doWork(): Result {
        val ctx = applicationContext
        val prefs = Prefs(ctx)

        // 1) 화면 꺼짐 시간 자동 유지
        try {
            ScreenTimeout.enforceIfNeeded(ctx, prefs.auto30, prefs.screenOffMs)
        } catch (_: Throwable) {
        }

        // v2.4: 오늘 공부 시간이 마지막 전송보다 늘었으면 시트 StudyLog 탭으로 (오프라인에 쌓인 공부 시간 복구)
        try {
            StudySync.sendIfChanged(ctx, prefs)
        } catch (_: Throwable) {
        }

        // 2) 스냅샷 갱신 + 밀린 기록(21시 이후 오늘 / 놓친 지난 날) 재시도
        if (!UsageSync.canSend(ctx, prefs)) return Result.success()
        val now = System.currentTimeMillis()
        try {
            // 6시간에 한 번은 시트의 무료시간·칩 단가(Config)를 읽어와 최신값으로 맞춤
            UsageSync.refreshConfigIfStale(prefs, now)
            UsageSync.collectAndSendIfDue(ctx, prefs, now)
        } catch (_: Throwable) {
        }
        return Result.success()
    }
}
