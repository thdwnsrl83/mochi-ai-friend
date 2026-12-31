package com.songi.timetracker

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.Instant
import java.time.ZoneId

/**
 * 매일 오후 9시(21:00, Asia/Seoul) 정각 자동 전송 알람 예약.
 *  - 정확한 알람 권한(SCHEDULE_EXACT_ALARM)이 있으면 setExactAndAllowWhileIdle,
 *    없으면 setAndAllowWhileIdle 로 예약한다 (둘 다 도즈 모드에서도 깨어난다).
 *  - 앱 시작(SongiApp) · 부팅/시간변경(BootReceiver) · 알람이 울릴 때마다 다음 21:00 으로 다시 예약한다.
 */
object SendSchedule {

    private const val REQUEST_CODE = 2100
    private const val ZONE = "Asia/Seoul"

    /** now 이후 가장 가까운 다음 21:00 (Asia/Seoul) 시각 ms */
    fun nextTrigger(now: Long): Long {
        val zone = ZoneId.of(ZONE)
        val zdt = Instant.ofEpochMilli(now).atZone(zone)
        var target = zdt.toLocalDate().atTime(SendHour.HOUR, 0).atZone(zone)
        if (target.toInstant().toEpochMilli() <= now) target = target.plusDays(1)
        return target.toInstant().toEpochMilli()
    }

    private object SendHour {
        const val HOUR = 21
    }

    fun pendingIntent(context: Context): PendingIntent {
        val ctx = context.applicationContext
        val i = Intent(ctx, DailySendReceiver::class.java).setAction(DailySendReceiver.ACTION_DAILY_SEND)
        return PendingIntent.getBroadcast(
            ctx,
            REQUEST_CODE,
            i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** 다음 21:00 알람을 예약한다 (이미 예약돼 있으면 같은 PendingIntent 를 갱신) */
    fun scheduleNext(context: Context) {
        try {
            val ctx = context.applicationContext
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = pendingIntent(ctx)
            val at = nextTrigger(System.currentTimeMillis())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        } catch (_: Throwable) {
        }
    }
}
