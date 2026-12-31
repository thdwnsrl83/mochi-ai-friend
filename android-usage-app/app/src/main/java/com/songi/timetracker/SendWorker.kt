package com.songi.timetracker

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * 저녁 9시 자동 전송 · 네트워크 복귀 재전송 워커.
 *  - NetworkType.CONNECTED 제약과 함께 큐에 들어간다 (UsageSync.enqueueDailySend).
 *  - 전송이 끝난 뒤에도 아직 못 보낸(오늘 21시 이후 / 놓친 지난 날) 기록이 남아 있으면
 *    Result.retry() 로 WorkManager 백오프 재시도를 예약한다 → 인터넷이 돌아오면 자동 재전송.
 */
class SendWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {

    override fun doWork(): Result {
        val ctx = applicationContext
        val prefs = Prefs(ctx)
        val now = System.currentTimeMillis()
        // v2.4: 21:00 정산 때 오늘 공부 시간도 시트 StudyLog 탭으로 (마지막 전송보다 늘었을 때만)
        try {
            StudySync.sendIfChanged(ctx, prefs, UsageCollector.todayString(now))
        } catch (_: Throwable) {
        }
        if (!UsageSync.canSend(ctx, prefs)) return Result.success()
        val ok = try {
            UsageSync.refreshConfigIfStale(prefs, now)
            UsageSync.collectAndSendIfDue(ctx, prefs, now)
        } catch (_: Throwable) {
            false
        }
        return if (ok) Result.success() else Result.retry()
    }
}
