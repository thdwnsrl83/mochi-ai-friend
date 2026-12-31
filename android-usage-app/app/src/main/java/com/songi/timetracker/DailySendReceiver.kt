package com.songi.timetracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 매일 오후 9시(21:00) 알람을 받아 자동 전송 워커(SendWorker, NetworkType.CONNECTED)를 큐에 넣고
 * 다음 날 21:00 알람을 다시 예약한다.
 */
class DailySendReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context?.applicationContext ?: return
        try {
            UsageSync.enqueueDailySend(ctx)
        } catch (_: Throwable) {
        }
        SendSchedule.scheduleNext(ctx)
    }

    companion object {
        const val ACTION_DAILY_SEND = "com.songi.timetracker.ACTION_DAILY_SEND"
    }
}
