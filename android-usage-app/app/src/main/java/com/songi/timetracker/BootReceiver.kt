package com.songi.timetracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 재부팅(BOOT_COMPLETED) 후에 화면 꺼짐 감시 서비스(UsageMonitorService)를 다시 시작한다.
 * 권한 2개가 모두 허용된 기기에서만 시작한다 (게이트를 건너뛰지 않기 위해).
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context?.applicationContext ?: return
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != "android.intent.action.QUICKBOOT_POWERON" &&
            action != "com.htc.intent.action.QUICKBOOT_POWERON"
        ) return

        try {
            if (UsageCollector.hasPermission(ctx) && ScreenTimeout.canWrite(ctx)) {
                UsageMonitorService.start(ctx)
            }
        } catch (_: Throwable) {
        }
    }
}
