package com.songi.timetracker

import java.time.Instant
import java.time.ZoneId

/**
 * 위치 수집 원시 측정값 (Android Location 과 분리된 순수 데이터 · JVM 단위 테스트 대상)
 *  - acc: 수평 정확도(m) · speed: m/s · timeMs: 측정 시각(epoch ms) · battery: 배터리 %(-1 = 모름)
 */
data class LocFix(
    val lat: Double,
    val lng: Double,
    val acc: Double,
    val speed: Double,
    val timeMs: Long,
    val battery: Int = -1
)

/** 필터를 통과한 유효 위치 + 이동 여부 + 다음 수집 간격 */
data class LocSample(
    val fix: LocFix,
    val moving: Boolean,
    val intervalMs: Long
)

/** 기록 판정 결과 — kind: "move"(10m 이상 이동) | "stay"(첫 점 · 정지 10분 경과 · 날짜 바뀜) */
data class LocLogPlan(val kind: String)

/**
 * v2.6 — GPS 보정 + 스마트 가변 주기 + 10m 동선 기록 규칙 (순수 로직).
 *
 *  - 정확도 보정: accuracy > 35m 인 흐린 신호는 폐기
 *  - 순간이동 컷: 이전 유효점 대비 암시 속도 > 45 m/s(약 162km/h) 또는 보고 속도 > 45 m/s 는 무시
 *  - 스무딩: 지수 이동 평균 — 이동 중 α 0.6 · 정지 중 α 0.25 (정지 중 흔들림 억제)
 *  - 스마트 가변 주기: 정지 60초 · 이동 감지(이전 유효점 대비 10m+ 또는 speed > 0.8 m/s) 시 25초(20~30초 범위)
 *  - 10m 동선 기록: 첫 점 · 이전 기록점 대비 10m 이상 이동(move) · 정지 상태 10분 경과(stay) · 날짜 바뀜(stay)
 */
class LocationFilter(
    private val maxAccuracyM: Double = MAX_ACCURACY_M,
    private val teleportSpeedMps: Double = TELEPORT_SPEED_MPS,
    private val moveDistM: Double = MOVE_DIST_M,
    private val moveSpeedMps: Double = MOVE_SPEED_MPS,
    private val stayGapMs: Long = STAY_GAP_MS,
    private val slowIntervalMs: Long = SLOW_INTERVAL_MS,
    private val fastIntervalMs: Long = FAST_INTERVAL_MS,
    private val zone: ZoneId = KST
) {
    /** 마지막으로 통과한(스무딩된) 유효점 */
    var lastAccepted: LocFix? = null
        private set

    /** 마지막으로 LocationLog 에 기록한 점 */
    var lastLogged: LocFix? = null
        private set

    /** 마지막 기록 시각(ms) */
    var lastLoggedTimeMs: Long = 0L
        private set

    /** 최근 판정이 이동 상태였는지 */
    var moving: Boolean = false
        private set

    fun reset() {
        lastAccepted = null
        lastLogged = null
        lastLoggedTimeMs = 0L
        moving = false
    }

    /**
     * 원시 측정값 검사 → 통과하면 스무딩된 유효점과 다음 수집 간격을 돌려준다. 폐기되면 null.
     */
    fun accept(raw: LocFix): LocSample? {
        if (!raw.lat.isFinite() || !raw.lng.isFinite()) return null
        if (raw.lat < -90.0 || raw.lat > 90.0 || raw.lng < -180.0 || raw.lng > 180.0) return null
        if (!raw.acc.isFinite() || raw.acc < 0.0 || raw.acc > maxAccuracyM) return null
        val speed = if (raw.speed.isFinite() && raw.speed > 0.0) raw.speed else 0.0
        if (speed > teleportSpeedMps) return null

        val prev = lastAccepted
        var isMoving = false
        var outLat = raw.lat
        var outLng = raw.lng
        if (prev != null) {
            val dtMs = raw.timeMs - prev.timeMs
            if (dtMs <= 0L) return null // 같은 시각·과거 측정은 무시
            val dist = distanceMeters(prev.lat, prev.lng, raw.lat, raw.lng)
            val implied = dist / (dtMs / 1000.0)
            if (implied > teleportSpeedMps) return null // 비현실적 순간이동 컷
            isMoving = dist >= moveDistM || speed > moveSpeedMps
            val alpha = if (isMoving) ALPHA_MOVING else ALPHA_STILL
            outLat = prev.lat + alpha * (raw.lat - prev.lat)
            outLng = prev.lng + alpha * (raw.lng - prev.lng)
        }
        val smooth = LocFix(outLat, outLng, raw.acc, speed, raw.timeMs, raw.battery)
        lastAccepted = smooth
        moving = isMoving
        return LocSample(smooth, isMoving, if (isMoving) fastIntervalMs else slowIntervalMs)
    }

    /**
     * 지금 이 점을 LocationLog 로 남겨야 하는지 판정 (상태는 바꾸지 않는다 — commitLog 와 짝).
     *  - 첫 기록점 → stay (시작점)
     *  - 마지막 기록점 대비 10m 이상 이동 → move
     *  - 날짜가 바뀌었거나 10분 이상 경과(정지) → stay
     */
    fun planLog(fix: LocFix): LocLogPlan? {
        val last = lastLogged ?: return LocLogPlan(KIND_STAY)
        val drift = distanceMeters(last.lat, last.lng, fix.lat, fix.lng)
        if (drift >= moveDistM) return LocLogPlan(KIND_MOVE)
        val dayChanged = dayKey(last.timeMs) != dayKey(fix.timeMs)
        if (dayChanged || fix.timeMs - lastLoggedTimeMs >= stayGapMs) return LocLogPlan(KIND_STAY)
        return null
    }

    /** 기록을 시트로 보낸 사실을 확정 (다음 planLog 판정의 기준점이 된다) */
    fun commitLog(fix: LocFix) {
        lastLogged = fix
        lastLoggedTimeMs = fix.timeMs
    }

    /** KST 날짜 키 (yyyy-MM-dd) */
    fun dayKey(timeMs: Long): String = dateString(timeMs)

    companion object {
        const val MAX_ACCURACY_M = 35.0
        const val TELEPORT_SPEED_MPS = 45.0
        const val MOVE_DIST_M = 10.0
        const val MOVE_SPEED_MPS = 0.8
        const val SLOW_INTERVAL_MS = 60_000L
        const val FAST_INTERVAL_MS = 25_000L
        const val STAY_GAP_MS = 10 * 60 * 1000L
        const val ALPHA_MOVING = 0.6
        const val ALPHA_STILL = 0.25
        const val KIND_MOVE = "move"
        const val KIND_STAY = "stay"
        val KST: ZoneId = ZoneId.of("Asia/Seoul")

        /** 두 좌표 사이 거리(m) — 하버사인 */
        fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
            val r = 6371000.0
            val p1 = Math.toRadians(lat1)
            val p2 = Math.toRadians(lat2)
            val dp = Math.toRadians(lat2 - lat1)
            val dl = Math.toRadians(lng2 - lng1)
            val a = Math.sin(dp / 2) * Math.sin(dp / 2) +
                Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2)
            return 2 * r * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
        }

        /** KST "HH:mm:ss" */
        fun timeString(timeMs: Long): String {
            val t = Instant.ofEpochMilli(timeMs).atZone(KST).toLocalTime()
            return String.format(java.util.Locale.US, "%02d:%02d:%02d", t.hour, t.minute, t.second)
        }

        /** KST "yyyy-MM-dd" */
        fun dateString(timeMs: Long): String = Instant.ofEpochMilli(timeMs).atZone(KST).toLocalDate().toString()
    }
}
