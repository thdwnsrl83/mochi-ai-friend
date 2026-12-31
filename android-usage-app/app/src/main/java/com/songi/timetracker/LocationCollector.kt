package com.songi.timetracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

/**
 * v2.6 — UsageMonitorService 안에서 도는 백그라운드 위치 수집기.
 *
 *  - Android LocationManager(GPS + NETWORK) 로 위치를 받아 [LocationFilter] 로 보정(정확도 35m 컷 · 순간이동 컷 · 스무딩)
 *  - 스마트 가변 주기: 정지 60초 · 이동 25초 — [LocationFilter] 가 알려 준 간격으로 다시 등록한다
 *  - 매 유효 수집마다 SheetClient.saveLocation 으로 최신 핀(LocationCurrent) 덮어쓰기(appendLog=false)
 *  - 이전 기록점 대비 10m 이상 이동하거나 정지 10분이 지나면 appendLog=true 로 날짜별 동선(LocationLog)에 추가
 *    (서버 전송에 성공했을 때만 기록점을 확정하므로, 네트워크가 끊겨도 다음 유효점에서 다시 시도한다)
 *  - 위치 권한이 없거나 거부되어도 조용히 아무 일도 하지 않는다 (사용시간·화면 꺼짐 기능과 완전히 독립)
 *  - 수집한 위치는 아이들 앱 화면 어디에도 표시하지 않는다 (부모님 앱 전용)
 */
object LocationCollector {

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val filter = LocationFilter()

    private var appCtx: Context? = null
    private var lm: LocationManager? = null
    private var started = false
    private var registeredIntervalMs = -1L
    private var providerReceiver: BroadcastReceiver? = null

    private const val LAST_KNOWN_MAX_AGE_MS = 5 * 60 * 1000L

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            handleLocation(location)
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

        override fun onProviderEnabled(provider: String) {
            reRegisterCurrent()
        }

        override fun onProviderDisabled(provider: String) {}
    }

    /** 서비스가 살아 있는 동안 한 번만 시작한다. 위치 권한이 없으면 아무것도 하지 않는다. */
    fun ensureStarted(context: Context) {
        if (started) return
        val ctx = context.applicationContext
        if (!LocationPerm.hasFineOrCoarse(ctx)) return
        val manager = try {
            ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        } catch (_: Throwable) {
            null
        } ?: return
        appCtx = ctx
        lm = manager
        synchronized(filter) { filter.reset() }
        registeredIntervalMs = -1L
        started = true
        register(LocationFilter.SLOW_INTERVAL_MS)
        registerProviderReceiver(ctx)
        seedLastKnown(manager)
    }

    /** 서비스가 내려갈 때 수집을 멈춘다. */
    fun stop() {
        val manager = lm
        if (manager != null) {
            try {
                manager.removeUpdates(listener)
            } catch (_: Throwable) {
            }
        }
        unregisterProviderReceiver()
        appCtx = null
        lm = null
        started = false
        registeredIntervalMs = -1L
    }

    private fun registerProviderReceiver(ctx: Context) {
        if (providerReceiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == LocationManager.PROVIDERS_CHANGED_ACTION) reRegisterCurrent()
            }
        }
        try {
            ContextCompat.registerReceiver(
                ctx, r, IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED
            )
            providerReceiver = r
        } catch (_: Throwable) {
        }
    }

    private fun unregisterProviderReceiver() {
        val r = providerReceiver ?: return
        providerReceiver = null
        try {
            appCtx?.unregisterReceiver(r)
        } catch (_: Throwable) {
        }
    }

    /** GPS·NETWORK 제공자에 지금 간격으로 위치 업데이트를 등록한다 */
    private fun register(intervalMs: Long) {
        val ctx = appCtx ?: return
        val manager = lm ?: return
        if (!LocationPerm.hasFineOrCoarse(ctx)) return
        try {
            manager.removeUpdates(listener)
        } catch (_: Throwable) {
        }
        val providers = try {
            manager.getProviders(true).filter {
                it == LocationManager.GPS_PROVIDER || it == LocationManager.NETWORK_PROVIDER
            }
        } catch (_: Throwable) {
            emptyList()
        }
        var any = false
        for (p in providers) {
            try {
                manager.requestLocationUpdates(p, intervalMs, 0f, listener, Looper.getMainLooper())
                any = true
            } catch (_: Throwable) {
            }
        }
        registeredIntervalMs = if (any) intervalMs else -1L
    }

    private fun reRegisterCurrent() {
        if (!started) return
        val moving = synchronized(filter) { filter.moving }
        val want = if (moving) LocationFilter.FAST_INTERVAL_MS else LocationFilter.SLOW_INTERVAL_MS
        register(want)
    }

    /** 서비스 시작 직후 최근(5분 이내) 마지막 위치가 있으면 바로 한 번 반영한다 */
    private fun seedLastKnown(manager: LocationManager) {
        try {
            val now = System.currentTimeMillis()
            var best: Location? = null
            for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                val l = try {
                    manager.getLastKnownLocation(p)
                } catch (_: Throwable) {
                    null
                } ?: continue
                if (now - l.time <= LAST_KNOWN_MAX_AGE_MS && (best == null || l.time > best!!.time)) best = l
            }
            val b = best
            if (b != null) main.post { handleLocation(b) }
        } catch (_: Throwable) {
        }
    }

    private fun handleLocation(location: Location) {
        val ctx = appCtx ?: return
        if (!started) return
        if (!LocationPerm.hasFineOrCoarse(ctx)) return
        val timeMs = if (location.time > 0L) location.time else System.currentTimeMillis()
        val fix = LocFix(
            lat = location.latitude,
            lng = location.longitude,
            acc = if (location.hasAccuracy()) location.accuracy.toDouble() else 100.0,
            speed = if (location.hasSpeed()) location.speed.toDouble() else 0.0,
            timeMs = timeMs,
            battery = batteryPercent(ctx)
        )
        var sample: LocSample? = null
        var plan: LocLogPlan? = null
        synchronized(filter) {
            val s = filter.accept(fix) ?: return
            sample = s
            plan = filter.planLog(s.fix)
        }
        val smp = sample ?: return
        // 스마트 가변 주기 — 이동/정지가 바뀌면 다음 수집 간격을 다시 등록 (60초 ↔ 25초)
        if (registeredIntervalMs != smp.intervalMs) register(smp.intervalMs)

        val appendLog = plan != null
        val kind = plan?.kind ?: LocationFilter.KIND_STAY
        val date = LocationFilter.dateString(smp.fix.timeMs)
        val time = LocationFilter.timeString(smp.fix.timeMs)
        val smoothed = smp.fix
        io.execute {
            val p = Prefs(ctx)
            val kid = p.kid
            if (kid.isNullOrEmpty()) return@execute
            val ok = SheetClient.saveLocation(
                apiUrl = p.apiUrl, kid = kid, device = p.deviceType, fix = smoothed,
                moving = smp.moving, appendLog = appendLog, kind = kind, date = date, time = time
            ).ok
            if (ok && appendLog) {
                synchronized(filter) { filter.commitLog(smoothed) }
            }
        }
    }

    private fun batteryPercent(ctx: Context): Int {
        try {
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val v = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            if (v in 0..100) return v
        } catch (_: Throwable) {
        }
        try {
            val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) return Math.round(level * 100f / scale)
        } catch (_: Throwable) {
        }
        return -1
    }
}
