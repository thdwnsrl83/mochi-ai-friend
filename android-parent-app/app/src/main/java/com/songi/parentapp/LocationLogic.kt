package com.songi.parentapp

import java.time.Instant
import java.util.Locale

/**
 * v1.3 — 📍 위치 · 동선 순수 로직 (Android 의존성 없음 → 단위 테스트 가능).
 *
 *  - 최신 핀(LocationCurrent) 필터·정렬·표시 문자열(배터리 % · 이동중/정지 · 마지막 수신)
 *  - 날짜별 기록점(LocationLog) 필터·정렬 → 아이·기기별 동선 트랙(폴리라인 + 출발/도착/시간대별 마커)
 *  - 카카오맵 WebView 설정값(등록 도메인 baseUrl · JavaScript 키)
 */
object LocationLogic {

    /** 아이별 동선 색 (이산·이서·이설·이수·이솔) */
    val KID_COLORS = listOf("#16A34A", "#2563EB", "#EA580C", "#8B5CF6", "#EC4899")

    /** 마지막 수신이 이 시간 안이면 '방금/실시간' */
    const val LIVE_MS = 3 * 60 * 1000L
    /** 마지막 수신이 이 시간 안이면 '최근' */
    const val RECENT_MS = 30 * 60 * 1000L

    /** 카카오맵 JavaScript 키 (https://thdwnsrl83.github.io 도메인 등록됨) */
    const val KAKAO_JS_KEY = "db5af2e73849593c028ba4ac22f81350"
    /** 카카오맵 도메인 검증용 baseUrl — loadDataWithBaseURL 의 첫 인자 */
    const val MAP_BASE_URL = "https://thdwnsrl83.github.io/"

    const val MARK_START = "start"
    const val MARK_END = "end"
    const val MARK_HOUR = "hour"

    fun kidColor(kid: String): String {
        val i = K.KIDS.indexOf(kid.trim())
        return KID_COLORS[if (i >= 0) i else 0]
    }

    /** 저장 키 '폰'/'태블릿' → 화면 표시 '핸드폰'/'태블릿' */
    fun deviceLabel(device: String): String = if (device.trim() == "태블릿") "태블릿" else "핸드폰"

    /** 배터리 % — 모르면(-1 등) "배터리 —" */
    fun batteryLabel(battery: Int): String = if (battery in 0..100) "배터리 $battery%" else "배터리 —"

    fun movingLabel(moving: Boolean): String = if (moving) "이동중" else "정지"

    fun kindLabel(kind: String): String = if (kind.trim() == "stay") "정지" else "이동"

    /** "HH:mm:ss" → "HH:mm" (그 외엔 그대로) */
    fun timeLabel(time: String): String {
        val t = time.trim()
        return if (t.length >= 5 && t[2] == ':') t.substring(0, 5) else t
    }

    /** ISO 시각 → epoch ms (해석 불가 → 0) */
    fun isoMs(iso: String): Long = parseMillis(iso)

    /** ISO 시각 → KST "HH:mm" (해석 불가 → "") */
    fun clockLabel(iso: String): String {
        val ms = isoMs(iso)
        if (ms <= 0L) return ""
        return fmtHm(ms)
    }

    /** epoch ms → KST "HH:mm" */
    fun fmtHm(ms: Long): String {
        val t = Instant.ofEpochMilli(ms).atZone(K.KST).toLocalTime()
        return String.format(Locale.US, "%02d:%02d", t.hour, t.minute)
    }

    /** 마지막 수신이 얼마나 됐는지 — "방금 전" · "N분 전" · "N시간 전" · "N일 전" (해석 불가 → "") */
    fun receivedAgo(iso: String, nowMs: Long): String {
        val ms = isoMs(iso)
        if (ms <= 0L) return ""
        val diff = nowMs - ms
        if (diff < 60_000L) return "방금 전"
        val min = diff / 60_000L
        if (min < 60) return "${min}분 전"
        val hr = min / 60
        if (hr < 24) return "${hr}시간 전"
        return "${hr / 24}일 전"
    }

    /** 2 = 실시간(3분 이내) · 1 = 최근(30분 이내) · 0 = 오래됨/모름 */
    fun freshLevel(iso: String, nowMs: Long): Int {
        val ms = isoMs(iso)
        if (ms <= 0L) return 0
        val diff = nowMs - ms
        if (diff <= LIVE_MS) return 2
        if (diff <= RECENT_MS) return 1
        return 0
    }

    fun freshLabel(level: Int): String = when (level) {
        2 -> "실시간"
        1 -> "최근"
        else -> "오래됨"
    }

    /** 최신 핀 필터 — kid 가 전체("전체"/빈 값)면 모두, 아이 순서(이산~이솔) → 핸드폰 → 태블릿 순 정렬 */
    fun filterCurrent(list: List<LocationCurrentRec>, kid: String): List<LocationCurrentRec> {
        val k = kid.trim()
        val out = if (k.isEmpty() || k == K.ALL) list.toList() else list.filter { it.kid == k }
        return out.sortedWith(
            compareBy<LocationCurrentRec> { idxOfKid(it.kid) }
                .thenBy { if (it.device == "태블릿") 1 else 0 }
                .thenBy { it.key }
        )
    }

    /** 기록점 필터 — kid 필터 후 시각(HH:mm:ss) 오름차순 */
    fun filterLog(list: List<LocationLogRec>, kid: String): List<LocationLogRec> {
        val k = kid.trim()
        val out = if (k.isEmpty() || k == K.ALL) list.toList() else list.filter { it.kid == k }
        return out.sortedWith(compareBy<LocationLogRec> { it.time }.thenBy { it.createdAt }.thenBy { it.kid }.thenBy { it.device })
    }

    private fun idxOfKid(kid: String): Int {
        val i = K.KIDS.indexOf(kid)
        return if (i >= 0) i else 99
    }

    /** 지도 마커 — index: points 안의 위치, type: start/end/hour */
    data class LocMarker(
        val index: Int,
        val lat: Double,
        val lng: Double,
        val label: String,
        val type: String
    )

    /** 아이·기기 하나의 동선 — points(시간순) + 마커(출발·도착·시간대별) */
    data class LocTrack(
        val kid: String,
        val device: String,
        val color: String,
        val points: List<LocationLogRec>,
        val markers: List<LocMarker>
    )

    /**
     * 기록점을 아이·기기별 트랙으로 묶는다.
     *  - 폴리라인: points 순서대로 연결
     *  - 마커: 첫 점 '출발'(start) · 마지막 점 '도착'(end) · 시(hour)가 바뀌는 첫 점 'HH시'(hour)
     *  - 점이 1개면 '지점' 마커 하나
     */
    fun buildTracks(log: List<LocationLogRec>): List<LocTrack> {
        val groups = LinkedHashMap<String, MutableList<LocationLogRec>>()
        for (r in log) {
            val key = r.kid + "|" + (if (r.device == "태블릿") "태블릿" else "폰")
            groups.getOrPut(key) { ArrayList() }.add(r)
        }
        val keys = groups.keys.sortedWith(
            compareBy<String> { idxOfKid(it.substringBefore("|")) }
                .thenBy { if (it.substringAfter("|") == "태블릿") 1 else 0 }
                .thenBy { it }
        )
        val out = ArrayList<LocTrack>()
        for (key in keys) {
            val pts = groups[key]!!.sortedWith(compareBy<LocationLogRec> { it.time }.thenBy { it.createdAt })
            if (pts.isEmpty()) continue
            val kid = pts[0].kid
            val device = if (pts[0].device == "태블릿") "태블릿" else "폰"
            out.add(LocTrack(kid, device, kidColor(kid), pts, markersFor(pts)))
        }
        return out
    }

    /** 트랙 하나의 마커 목록 (출발/도착/시간대별) */
    fun markersFor(pts: List<LocationLogRec>): List<LocMarker> {
        val out = ArrayList<LocMarker>()
        if (pts.isEmpty()) return out
        if (pts.size == 1) {
            val p = pts[0]
            out.add(LocMarker(0, p.lat, p.lng, "지점", MARK_START))
            return out
        }
        val last = pts.size - 1
        var prevHour = ""
        for (i in pts.indices) {
            val p = pts[i]
            val hour = hourOf(p.time)
            when {
                i == 0 -> out.add(LocMarker(0, p.lat, p.lng, "출발", MARK_START))
                i == last -> out.add(LocMarker(i, p.lat, p.lng, "도착", MARK_END))
                hour.isNotEmpty() && hour != prevHour -> out.add(LocMarker(i, p.lat, p.lng, "${hour.toInt()}시", MARK_HOUR))
            }
            if (hour.isNotEmpty()) prevHour = hour
        }
        return out
    }

    private fun hourOf(time: String): String {
        val t = time.trim()
        return if (t.length >= 2 && t.substring(0, 2).all { it.isDigit() }) t.substring(0, 2) else ""
    }

    /** 홈 카드 부제 — "실시간 3대 · 마지막 02:31" / "아직 수신 없음" */
    @Suppress("UNUSED_PARAMETER")
    fun homeSubtitle(current: List<LocationCurrentRec>, nowMs: Long): String {
        if (current.isEmpty()) return "아직 수신된 기록 없음"
        val latest = current.map { isoMs(it.updatedAt) }.maxOrNull() ?: 0L
        val moving = current.count { it.moving }
        val head = "실시간 ${current.size}대" + if (moving > 0) " · 이동 $moving" else ""
        if (latest <= 0L) return head
        return "$head · ${fmtHm(latest)}"
    }

    /** 화면 상단 요약 — "최신 핀 N대 · 이동 M대 · 마지막 수신 HH:mm (N분 전)" */
    fun summaryLine(current: List<LocationCurrentRec>, logCount: Int, nowMs: Long): String {
        if (current.isEmpty() && logCount == 0) return "아직 수신된 기록이 없어요"
        val latestIso = current.maxByOrNull { isoMs(it.updatedAt) }?.updatedAt ?: ""
        val ago = receivedAgo(latestIso, nowMs)
        val clock = clockLabel(latestIso)
        val parts = ArrayList<String>()
        if (current.isNotEmpty()) parts.add("최신 핀 ${current.size}대")
        parts.add("이동 ${current.count { it.moving }}대")
        parts.add("선택한 날 기록 ${logCount}건")
        if (clock.isNotEmpty()) parts.add("마지막 수신 $clock" + (if (ago.isNotEmpty()) " ($ago)" else ""))
        return parts.joinToString(" · ")
    }

    /** 로그 한 줄 제목 — "09:05 · 이산 · 핸드폰" */
    fun logTitle(r: LocationLogRec): String = "${timeLabel(r.time)} · ${r.kid} · ${deviceLabel(r.device)}"

    /** 좌표 표시 — "37.5665, 126.9780" */
    fun coordText(lat: Double, lng: Double): String =
        String.format(Locale.US, "%.5f, %.5f", lat, lng)

    /** 기록점이 없는 날 안내 */
    const val LOG_EMPTY_GUIDE = "이 날짜에는 위치 기록이 없어요 (아이 기기 앱 v2.6 업데이트 후 자동 수신)"
    /** 최신 핀 없는 안내 */
    const val CURRENT_EMPTY_GUIDE = "아직 수신된 위치가 없어요 (아이 기기 앱 v2.6 업데이트 후 자동 수신)"

    /* ═════════════════ v1.6 — 미니 핀 라벨 · 전체화면 동선 지도(◎ 머묾 · 작은 이동점 · 말풍선) ═════════════════ */

    /** v1.6 동선 지도(전체화면) 아이별 파랑 계열 색 — 기본 파랑 */
    val ROUTE_KID_COLORS = listOf("#2563EB", "#0EA5E9", "#4F46E5", "#0284C7", "#6366F1")

    fun routeKidColor(kid: String): String {
        val i = K.KIDS.indexOf(kid.trim())
        return ROUTE_KID_COLORS[if (i >= 0) i else 0]
    }

    /** v1.6 머문 지점 클러스터 반경(m) — 이 안의 연속된 점을 한 곳에 머문 것으로 묶는다 */
    const val STAY_RADIUS_M = 25.0
    /** v1.6 2개 이상 점이 이만큼(3분) 오래 같은 반경에 있으면 kind 와 무관하게 '머묾'으로 묶는다 */
    const val STAY_MIN_SPAN_MS = 3 * 60 * 1000L

    const val NODE_STAY = "stay"
    const val NODE_MOVE = "move"

    /** v1.6 전체화면 동선 지도 마커 한 개 — stay(◎ 쌍동그라미) | move(작은 점) */
    data class RouteNode(
        val type: String,
        val kid: String,
        val device: String,
        val color: String,
        val lat: Double,
        val lng: Double,
        val startMs: Long,
        val endMs: Long,
        val startTime: String,
        val endTime: String,
        val minutes: Int,
        val bubble: String,
        val count: Int
    )

    /** v1.6 두 좌표 사이 거리(m) — 하버사인 */
    fun distM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371000.0
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = Math.toRadians(lat2 - lat1)
        val dl = Math.toRadians(lng2 - lng1)
        val a = Math.sin(dp / 2) * Math.sin(dp / 2) + Math.cos(p1) * Math.cos(p2) * Math.sin(dl / 2) * Math.sin(dl / 2)
        return 2 * r * Math.asin(Math.min(1.0, Math.sqrt(a)))
    }

    /** 기록점 시각(epoch ms) — date + time("HH:mm:ss", KST) 우선 · 실패하면 createdAt ISO · 둘 다 불가면 0 */
    fun logMs(r: LocationLogRec): Long {
        try {
            val d = java.time.LocalDate.parse(r.date.trim())
            val parts = r.time.trim().split(':')
            val h = parts.getOrNull(0)?.toIntOrNull()
            val mi = parts.getOrNull(1)?.toIntOrNull()
            val sec = parts.getOrNull(2)?.toIntOrNull() ?: 0
            if (h != null && mi != null && h in 0..23 && mi in 0..59) {
                return d.atTime(h, mi, sec).atZone(K.KST).toInstant().toEpochMilli()
            }
        } catch (_: Throwable) {
        }
        return isoMs(r.createdAt)
    }

    private fun hmOf(ms: Long, fallbackTime: String): String =
        if (ms > 0L) fmtHm(ms) else timeLabel(fallbackTime)

    /** v1.6 이동 지점 말풍선 시각 — "오전 9:05" · "오후 4:43" */
    fun amPmHm(ms: Long): String {
        val t = Instant.ofEpochMilli(ms).atZone(K.KST)
        val h12 = if (t.hour % 12 == 0) 12 else t.hour % 12
        return String.format(Locale.US, "%s %d:%02d", if (t.hour < 12) "오전" else "오후", h12, t.minute)
    }

    /** v1.6 머묾 말풍선 — "HH:mm ~ HH:mm · N분 머묾" (같은 시각이면 "HH:mm · 머묾") */
    fun stayBubbleText(startLabel: String, endLabel: String, startMs: Long, endMs: Long): String {
        if (endMs <= startMs) return "$startLabel · 머묾"
        val mins = Math.max(1, Math.round((endMs - startMs) / 60000.0).toInt())
        return "$startLabel ~ $endLabel · ${mins}분 머묾"
    }

    /**
     * v1.6 — 기록점(시간순)을 전체화면 동선 지도 마커로: 머문 구간 클러스터링 + 이동 지점.
     *  - 아이·기기별 트랙으로 나눈 뒤, 연속된 점이 그 묶음의 첫 점에서 반경 radiusM(기본 25m) 이내면 같은 묶음
     *  - 묶음이 머묾(stay)인 경우: kind == "stay" 점이 있거나, 2개 이상이 stayMinSpanMs(기본 3분) 이상 머문 경우
     *    → ◎ 쌍동그라미 하나 (좌표는 묶음 평균 · 시작/종료 시각 · 체류 분 · 말풍선 "HH:mm ~ HH:mm · N분 머묾")
     *  - 머묾이 아닌 점은 각각 작은 이동 점(move) → 말풍선 "오전/오후 h:mm"
     *  - 결과는 startMs 오름차순
     */
    fun buildRouteNodes(
        log: List<LocationLogRec>,
        radiusM: Double = STAY_RADIUS_M,
        stayMinSpanMs: Long = STAY_MIN_SPAN_MS
    ): List<RouteNode> {
        val out = ArrayList<RouteNode>()
        val groups = LinkedHashMap<String, MutableList<LocationLogRec>>()
        for (r in log) {
            val key = r.kid + "|" + (if (r.device == "태블릿") "태블릿" else "폰")
            groups.getOrPut(key) { ArrayList() }.add(r)
        }
        for ((_, list) in groups) {
            val pts = list.sortedWith(compareBy<LocationLogRec> { it.time }.thenBy { it.createdAt })
            if (pts.isEmpty()) continue
            val kid = pts[0].kid
            val device = if (pts[0].device == "태블릿") "태블릿" else "폰"
            val color = routeKidColor(kid)
            val clusters = ArrayList<MutableList<LocationLogRec>>()
            var cur = ArrayList<LocationLogRec>()
            for (p in pts) {
                if (cur.isEmpty()) {
                    cur.add(p)
                    continue
                }
                val a = cur[0]
                if (distM(a.lat, a.lng, p.lat, p.lng) <= radiusM) {
                    cur.add(p)
                } else {
                    clusters.add(cur)
                    cur = ArrayList()
                    cur.add(p)
                }
            }
            if (cur.isNotEmpty()) clusters.add(cur)
            for (c in clusters) {
                val msList = c.map { logMs(it) }
                val valid = msList.filter { it > 0L }
                val startMs = valid.minOrNull() ?: 0L
                val endMs = valid.maxOrNull() ?: startMs
                val span = if (startMs > 0L) endMs - startMs else 0L
                val anyStay = c.any { it.kind.trim() == "stay" }
                val isStay = anyStay || (c.size >= 2 && span >= stayMinSpanMs)
                if (isStay) {
                    val lat = c.map { it.lat }.average()
                    val lng = c.map { it.lng }.average()
                    val st = hmOf(startMs, c.first().time)
                    val en = hmOf(endMs, c.last().time)
                    val minutes = if (span > 0L) Math.max(1, Math.round(span / 60000.0).toInt()) else 0
                    out.add(
                        RouteNode(
                            type = NODE_STAY, kid = kid, device = device, color = color,
                            lat = lat, lng = lng, startMs = startMs, endMs = endMs,
                            startTime = st, endTime = en, minutes = minutes,
                            bubble = stayBubbleText(st, en, startMs, endMs), count = c.size
                        )
                    )
                } else {
                    for (p in c) {
                        val ms = logMs(p)
                        val hh = hmOf(ms, p.time)
                        out.add(
                            RouteNode(
                                type = NODE_MOVE, kid = kid, device = device, color = color,
                                lat = p.lat, lng = p.lng, startMs = ms, endMs = ms,
                                startTime = hh, endTime = hh, minutes = 0,
                                bubble = amPmHm(ms), count = 1
                            )
                        )
                    }
                }
            }
        }
        out.sortWith(compareBy<RouteNode> { it.startMs }.thenBy { idxOfKid(it.kid) }.thenBy { it.device }.thenBy { it.lat })
        return out
    }

    /** v1.6 전체화면 동선 지도 하단 날짜 시트 — "12월 31일 (목)" */
    fun routeDateLabel(date: String): String {
        val d = try {
            java.time.LocalDate.parse(date.trim())
        } catch (_: Throwable) {
            return date
        }
        val wd = arrayOf("월", "화", "수", "목", "금", "토", "일")[d.dayOfWeek.value - 1]
        return "${d.monthValue}월 ${d.dayOfMonth}일 ($wd)"
    }

    /** v1.6 미니 핀 라벨 — "9분 전" → "9분전" (공백 제거) */
    fun compactAgo(iso: String, nowMs: Long): String = receivedAgo(iso, nowMs).replace(" ", "")

    /**
     * v1.6 실시간 지도 미니 핀 제목 — 전체 탭이면 "이산 9분전", 아이 선택 시 "9분전" (이름 숨김).
     *  시각을 읽을 수 없으면 "위치".
     */
    fun miniPinTitle(c: LocationCurrentRec, nowMs: Long, showName: Boolean): String {
        val ago = compactAgo(c.updatedAt, nowMs)
        val core = if (ago.isNotEmpty()) ago else clockLabel(c.updatedAt).ifEmpty { "위치" }
        return if (showName) "${c.kid} $core".trim() else core
    }

    /** v1.6 미니 핀 배터리 아이콘 텍스트 — "🔋100%" · 모르면 빈 문자열 */
    fun miniBattery(battery: Int): String = if (battery in 0..100) "🔋$battery%" else ""
}
