package com.songi.timetracker

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager

/**
 * 15분 주기 워커(PeriodicWorker)와 화면 꺼짐 즉시 워커(ScreenOffWorker)가 함께 쓰는
 * "오늘 사용시간 집계 → 시트(DeviceUsage) 전송" 동작.
 */
object UsageSync {

    /** 화면 꺼짐 즉시 전송 OneTimeWorkRequest 의 고유 이름 */
    const val WORK_SCREEN_OFF = "songi-usage-screen-off"

    /** 자동 전송을 실제로 할 수 있는 상태인지: 자동 전송 ON + 기기 주인 선택됨 + 사용 정보 접근 허용 */
    fun canSend(context: Context, prefs: Prefs): Boolean {
        if (!prefs.autoSend) return false
        if (prefs.kid.isNullOrEmpty()) return false
        if (!UsageCollector.hasPermission(context)) return false
        return true
    }

    /** 시트 Config(무료 시간·칩 단가)를 6시간에 한 번만 새로 읽어 온다 */
    fun refreshConfigIfStale(prefs: Prefs, now: Long) {
        if (now - prefs.lastConfigAt <= 6 * 3600 * 1000L) return
        SheetClient.fetchConfig(prefs.apiUrl)?.let { cfg ->
            prefs.saveRemoteConfig(
                cfg.optInt("freeMin", prefs.freeMin),
                cfg.optInt("chipPer30", prefs.chipPer30),
                cfg.optString("payoutMode", if (prefs.payoutRound100) "round100" else "exact")
            )
        }
    }

    /** 오늘 사용시간을 집계해서 시트(DeviceUsage)로 보낸다. */
    fun collectAndSend(context: Context, prefs: Prefs, now: Long): Boolean {
        val res = UsageCollector.collect(context, now)
        val minutes = Math.round(res.totalMs / 60000.0).toInt()
        return SheetClient.sendDeviceUsage(context, prefs, minutes, now).ok
    }

    /**
     * 화면이 꺼졌을 때(ACTION_SCREEN_OFF) 즉시 전송 워커를 WorkManager 큐에 넣는다.
     * 이미 대기 중인 화면 꺼짐 전송이 있으면 새로 만들지 않는다(ExistingWorkPolicy.KEEP).
     */
    fun enqueueScreenOffSend(context: Context) {
        try {
            val req = OneTimeWorkRequestBuilder<ScreenOffWorker>().build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(WORK_SCREEN_OFF, ExistingWorkPolicy.KEEP, req)
        } catch (_: Throwable) {
        }
    }
}
