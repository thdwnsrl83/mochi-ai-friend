package com.songi.timetracker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * 화면이 꺼질 때(ACTION_SCREEN_OFF) 오늘 사용시간을 바로 시트로 보내기 위한 얇은 포그라운드 서비스.
 *
 *  - Android 8+ 부터는 매니페스트 리시버로 ACTION_SCREEN_OFF(암시적 시스템 브로드캐스트)를 받을 수 없어서,
 *    살아 있는 서비스 안에서 BroadcastReceiver 를 동적으로 등록한다.
 *  - 배터리·소리 부담이 없도록 중요도 최소(IMPORTANCE_MIN, 소리·진동·배지 없음) 알림 하나만 계속 띄운다.
 *  - ACTION_SCREEN_OFF 를 받으면 실제 집계·전송은 ScreenOffWorker(WorkManager OneTimeWorkRequest)에 맡긴다.
 *  - 앱이 화면에 떠 있을 때(MainActivity 진입) 또는 재부팅(BootReceiver) 때 시작한다.
 */
class UsageMonitorService : Service() {

    private var screenReceiver: BroadcastReceiver? = null

    override fun onCreate() {
        super.onCreate()
        try {
            ensureChannel(this)
        } catch (_: Throwable) {
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val n = buildNotification(this)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // v2.6: 위치 수집을 함께 돌리기 위해 specialUse|location 타입으로 승격한다.
                // 위치 권한이 없거나 타입 승격이 막히면(보안 예외 등) specialUse 만으로 다시 시도 — 사용시간 기능은 그대로 동작
                val locGranted = LocationPerm.hasFineOrCoarse(this)
                var started = false
                if (locGranted) {
                    try {
                        startForeground(
                            NOTIF_ID, n,
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                        )
                        started = true
                    } catch (_: Throwable) {
                    }
                }
                if (!started) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, n)
            }
        } catch (_: Throwable) {
            // 포그라운드 전환이 막힌 상황(백그라운드 시작 제한 등)에서는 조용히 내린다 — 앱은 그대로 동작
            stopSelf()
            return START_NOT_STICKY
        }
        registerScreenReceiver()
        // v2.6: 위치 권한이 있으면 같은 서비스 안에서 백그라운드 위치 수집(스마트 가변 주기 · 10m 동선)을 함께 돌린다.
        //        권한이 없으면 LocationCollector 가 조용히 아무것도 하지 않는다.
        try {
            LocationCollector.ensureStarted(applicationContext)
        } catch (_: Throwable) {
        }
        return START_STICKY
    }

    override fun onDestroy() {
        try {
            LocationCollector.stop()
        } catch (_: Throwable) {
        }
        unregisterScreenReceiver()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerScreenReceiver() {
        if (screenReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                    UsageSync.enqueueScreenOffSend(applicationContext)
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        try {
            // 시스템이 보내는 브로드캐스트만 받으므로 NOT_EXPORTED 로 등록한다 (Android 13+ 필수 플래그 포함)
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            screenReceiver = receiver
        } catch (_: Throwable) {
        }
    }

    private fun unregisterScreenReceiver() {
        val r = screenReceiver ?: return
        screenReceiver = null
        try {
            unregisterReceiver(r)
        } catch (_: Throwable) {
        }
    }

    companion object {
        const val CHANNEL_ID = "usage_monitor"
        const val NOTIF_ID = 1001

        /** 알림 채널 준비 (Application.onCreate 와 서비스 onCreate 에서 모두 호출해도 안전) */
        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val ch = NotificationChannel(
                CHANNEL_ID,
                "화면 꺼짐 자동 전송",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "화면이 꺼질 때 사용시간을 시트로 보내는 조용한 알림"
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            }
            nm.createNotificationChannel(ch)
        }

        private fun buildNotification(context: Context): Notification {
            val pi = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_time)
                .setContentTitle(context.getString(R.string.app_name))
                .setContentText("화면이 꺼지면 사용시간을 시트로 보내요")
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setShowWhen(false)
                .build()
        }

        /** 서비스 시작. 앱이 앞에 있을 때(MainActivity) 또는 부팅 직후(BootReceiver)에만 부른다. */
        fun start(context: Context) {
            try {
                val ctx = context.applicationContext
                val i = Intent(ctx, UsageMonitorService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(i)
                } else {
                    ctx.startService(i)
                }
            } catch (_: Throwable) {
            }
        }
    }
}
