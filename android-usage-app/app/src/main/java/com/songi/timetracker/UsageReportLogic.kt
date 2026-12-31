package com.songi.timetracker

import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** 앱별 사용시간 합계 한 줄 — saveDeviceUsage 의 apps 배열 항목 [{app, sec, inst, del}] */
data class AppAgg(val app: String, val sec: Int, val inst: Boolean = false, val del: Boolean = false)

/** 이벤트에서 뽑은 앱 사용 구간 (시작·끝 ms) — 타임라인 재료 */
data class UsageSession(val pkg: String, val app: String, val startMs: Long, val endMs: Long)

/** 타임라인 한 구간 — saveDeviceUsage 의 timeline 배열 항목 [{s, e, app, sec}] */
data class TimelineEntry(val s: String, val e: String, val app: String, val sec: Int)

/**
 * v2.5 — 부모님 앱의 「📊 앱별 사용시간 · 🕒 타임라인」에 쓰는 데이터 정리.
 * Android 의존성 없음 → JVM 단위 테스트 대상.
 *
 *  - appsJson     : [{app, sec, inst, del}] — 이름 같은 앱은 합산, 합계 시간 내림차순 상위 40개
 *                   inst = 이 날짜에 새로 설치됨 · del = 지금 기기에 없음(삭제됨, 캐시 기록 보존)
 *  - timelineJson : [{s:"HH:mm", e:"HH:mm", app, sec}] — 시작 시각 오름차순,
 *                   같은 앱의 연속/짧은 간격(기본 60초 이하) 구간은 하나로 묶어 최대 80개
 *  - 두 JSON 모두 45,000자(셀 한도 50,000자 안전 여유) 이하가 되도록 항목을 덜어 내며 직렬화
 */
object UsageReportLogic {

    const val MAX_APPS = 40
    const val MAX_TIMELINE = 80
    const val MAX_CELL_CHARS = 45000
    /** 같은 앱 구간을 이어 붙이는 최대 간격 */
    const val MERGE_GAP_MS = 60_000L
    private const val MAX_APP_NAME = 60
    private const val MAX_SEC = 86400
    private val KST: ZoneId = ZoneId.of("Asia/Seoul")
    private val CONTROL = Regex("[\\u0000-\\u001F\\u007F]")
    private val SPACES = Regex("\\s+")

    /** 앱 이름 정리 — 제어문자·줄바꿈 제거, 공백 정리, 최대 60자 */
    fun cleanAppName(v: String?): String =
        (v ?: "").replace(CONTROL, " ").replace(SPACES, " ").trim().take(MAX_APP_NAME)

    /** epoch ms → "HH:mm" (Asia/Seoul) */
    fun hhmm(ms: Long): String {
        val t = Instant.ofEpochMilli(ms).atZone(KST)
        return String.format(Locale.US, "%02d:%02d", t.hour, t.minute)
    }

    /** ms → 초 (0보다 크면 최소 1초, 반올림) */
    fun secOf(ms: Long): Int {
        if (ms <= 0L) return 0
        return Math.max(1, Math.round(ms / 1000.0).toInt())
    }

    /**
     * 앱별 합계 정리.
     *  - 이름이 같으면 합산(초 합·inst/del 은 OR), 이름 없음·0초 이하 항목은 버림
     *  - 합계 초 내림차순(같으면 이름 오름차순) → 상위 max개
     */
    fun normalizeApps(items: List<AppAgg>, max: Int = MAX_APPS): List<AppAgg> {
        val map = LinkedHashMap<String, AppAgg>()
        for (it in items) {
            val name = cleanAppName(it.app)
            if (name.isEmpty()) continue
            if (it.sec <= 0) continue
            val sec = Math.min(MAX_SEC, it.sec)
            val prev = map[name]
            if (prev == null) {
                map[name] = AppAgg(name, sec, it.inst, it.del)
            } else {
                map[name] = prev.copy(
                    sec = Math.min(MAX_SEC, prev.sec + sec),
                    inst = prev.inst || it.inst,
                    del = prev.del || it.del
                )
            }
        }
        return map.values
            .sortedWith(compareByDescending<AppAgg> { it.sec }.thenBy { it.app })
            .take(max)
    }

    /**
     * 세션 목록(화면 켜짐 + 앱이 앞에 있던 구간) → 타임라인.
     *  - 시작 시각 오름차순 정렬
     *  - 같은 앱 이름이고 지난 구간 끝 ~ 다음 구간 시작 간격이 gapMs 이하이면 하나로 묶음 (초는 합)
     *  - 최대 max개 — 넘치면 최근(늦은) 구간부터 max개를 남김
     */
    fun buildTimeline(
        sessions: List<UsageSession>,
        gapMs: Long = MERGE_GAP_MS,
        max: Int = MAX_TIMELINE
    ): List<TimelineEntry> {
        val clean = sessions
            .filter { it.endMs > it.startMs && cleanAppName(it.app).isNotEmpty() }
            .sortedWith(compareBy<UsageSession> { it.startMs }.thenBy { it.endMs })

        val merged = ArrayList<TimelineEntry>()
        var curStart = 0L
        var curEnd = 0L
        var curApp = ""
        var curSec = 0
        var has = false

        fun flush() {
            if (!has) return
            merged.add(TimelineEntry(hhmm(curStart), hhmm(curEnd), curApp, Math.max(1, curSec)))
            has = false
        }

        for (s in clean) {
            val name = cleanAppName(s.app)
            val sec = secOf(s.endMs - s.startMs)
            if (has && name == curApp && s.startMs - curEnd <= gapMs) {
                curEnd = Math.max(curEnd, s.endMs)
                curSec = Math.min(MAX_SEC, curSec + sec)
            } else {
                flush()
                has = true
                curStart = s.startMs
                curEnd = s.endMs
                curApp = name
                curSec = sec
            }
        }
        flush()

        if (merged.size > max) return merged.subList(merged.size - max, merged.size).toList()
        return merged
    }

    /** JSON 문자열 값 이스케이프 (따옴표·역슬래시·제어문자) */
    fun jsonString(s: String): String {
        val sb = StringBuilder("\"")
        for (ch in s) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch < ' ') sb.append(String.format(Locale.US, "\\u%04x", ch.code)) else sb.append(ch)
            }
        }
        sb.append("\"")
        return sb.toString()
    }

    private fun appsJsonOf(list: List<AppAgg>): String {
        val sb = StringBuilder("[")
        list.forEachIndexed { i, a ->
            if (i > 0) sb.append(',')
            sb.append("{\"app\":").append(jsonString(a.app))
            sb.append(",\"sec\":").append(a.sec)
            sb.append(",\"inst\":").append(a.inst)
            sb.append(",\"del\":").append(a.del).append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    private fun timelineJsonOf(list: List<TimelineEntry>): String {
        val sb = StringBuilder("[")
        list.forEachIndexed { i, t ->
            if (i > 0) sb.append(',')
            sb.append("{\"s\":").append(jsonString(t.s))
            sb.append(",\"e\":").append(jsonString(t.e))
            sb.append(",\"app\":").append(jsonString(t.app))
            sb.append(",\"sec\":").append(t.sec).append('}')
        }
        sb.append(']')
        return sb.toString()
    }

    /**
     * 앱별 합계 → JSON 문자열. 정리 후 직렬화하고, maxChars 를 넘으면 가장 적게 쓴 앱부터 덜어 낸다.
     * (정상 입력이면 40개 × 60자 이름이어도 45,000자에 한참 못 미친다 — 상한 보호용)
     */
    fun appsJson(items: List<AppAgg>, max: Int = MAX_APPS, maxChars: Int = MAX_CELL_CHARS): String {
        val list = normalizeApps(items, max).toMutableList()
        while (list.isNotEmpty()) {
            val out = appsJsonOf(list)
            if (out.length <= maxChars) return out
            list.removeAt(list.size - 1)
        }
        return "[]"
    }

    /**
     * 타임라인 → JSON 문자열. max 개를 넘으면 최근 것부터 남기고, maxChars 를 넘으면 가장 이른 구간부터 덜어 낸다.
     */
    fun timelineJson(entries: List<TimelineEntry>, max: Int = MAX_TIMELINE, maxChars: Int = MAX_CELL_CHARS): String {
        val kept = if (entries.size > max) entries.subList(entries.size - max, entries.size) else entries
        val list = kept.toMutableList()
        while (list.isNotEmpty()) {
            val out = timelineJsonOf(list)
            if (out.length <= maxChars) return out
            list.removeAt(0)
        }
        return "[]"
    }
}
