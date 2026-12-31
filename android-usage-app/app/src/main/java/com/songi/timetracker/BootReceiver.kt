package com.songi.timetracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 재부팅(BOOT_COMPLETED) 후에
 *  1) 화면 꺼짐 감시 서비스(UsageMonitorService)를 다시 시작하고 (권한 2개가 모두 허용된 기기에서만)
 *  2) 매일 오후 9시 자동 전송 알람(SendSchedule)을 다시 예약한다.
 * 시간/시간대 변경 · 앱 업데이트(MY_PACKAGE_REPLACED) 때도 21:00 알람을 다시 예약한다.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context?.applicationContext ?: return
        val action = intent?.action ?: return
        val boot = action == Intent.ACTION_BOOT_COMPLETED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        val reschedule = boot ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED

        if (boot) {
            try {
                if (UsageCollector.hasPermission(ctx) && ScreenTimeout.canWrite(ctx)) {
                    UsageMonitorService.start(ctx)
                }
            } catch (_: Throwable) {
            }
        }
        if (reschedule) {
            SendSchedule.scheduleNext(ctx)
        }
    }
}
