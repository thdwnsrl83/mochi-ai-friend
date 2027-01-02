package com.songi.parentapp

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 「우리집 부모님」 순수 로직 모음 (Android 의존성 없음 → 단위 테스트 가능).
 *
 *  - 핸드폰 사용시간 합산·초과·지불할 칩·밤 9시 정산 상태 (vacation-time calcChips_ 와 같은 규칙)
 *  - PC 사용시간 상태(마지막 수신·온라인/오프라인·오늘 사용/남은)·필터·구매 내역(키오스크 PC 기록) 병합
 *  - 키오스크 장부 합계(칩 단위·색상별 개수)·50% 칩 자동 계산(100칩 단위·100~3000)
 *  - 용돈기입장 월별 수입·지출·누적 잔액·통장식 누적 잔액·분류 체크(ON/OFF) 재계산
 *  - 영단어 공부 30분당 500칩 보상·정산 상태
 */
object K {
    val KIDS = listOf("이산", "이서", "이설", "이수", "이솔")
    val PCS = listOf("1컴", "2컴", "3컴")
    const val ALL = "전체"

    val EXPENSE_CATS = listOf("간식", "식사", "학용품", "취미", "쇼핑", "기타")
    val INCOME_CATS = listOf("용돈", "선물", "심부름", "기타")

    /** 가족 스케줄 대상 — 시트의 who 값 */
    val SCHEDULE_WHOS = listOf("가족전체", "엄마", "아빠") + KIDS
    /** 가족 스케줄 화면의 사람 필터 칩 */
    val SCHEDULE_FILTERS = listOf("전체", "가족") + KIDS
    /** 가족 스케줄 색상 팔레트 (앱에서 고르는 색) */
    val SCHEDULE_COLORS = listOf("#16A34A", "#3B82F6", "#F59E0B", "#EF4444", "#8B5CF6", "#14B8A6", "#EC4899", "#6B7280")

    /** 매일 저녁 9시(21:00, Asia/Seoul) 정산 */
    const val SETTLE_HOUR = 21
    /** 핸드폰 초과 사용 30분당 칩 (Config 가 없을 때 기본값 — 실제 값은 시트 Config) */
    const val CHIP_PER_30 = 500
    /** 영단어 공부 30분(1800초)당 보상 칩 */
    const val STUDY_CHIP_PER_30 = 500
    const val STUDY_STEP_SEC = 1800
    /** PC '온라인' 판정 — 마지막 수신이 이 시간 이내면 온라인 */
    const val PC_ONLINE_MS = 5 * 60 * 1000L

    val KST: ZoneId = ZoneId.of("Asia/Seoul")

    data class ChipType(val value: Int, val name: String)

    /** 키오스크 5색 칩 — 100 검정 · 200 하양 · 300 파랑 · 400 빨강 · 500 초록 */
    val CHIP_TYPES = listOf(
        ChipType(100, "검정"),
        ChipType(200, "하양"),
        ChipType(300, "파랑"),
        ChipType(400, "빨강"),
        ChipType(500, "초록")
    )
}

/* ─────────────────────────── 날짜·시간 도우미 ─────────────────────────── */

fun parseMillis(s: String?): Long {
    val t = (s ?: "").trim()
    if (t.isEmpty()) return 0L
    if (t.all { it.isDigit() }) return t.toLongOrNull() ?: 0L
    try {
        return Instant.parse(t).toEpochMilli()
    } catch (_: Throwable) {
    }
    try {
        return OffsetDateTime.parse(t).toInstant().toEpochMilli()
    } catch (_: Throwable) {
    }
    for (p in listOf(
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
    )) {
        try {
            return LocalDateTime.parse(t, p).atZone(K.KST).toInstant().toEpochMilli()
        } catch (_: Throwable) {
        }
    }
    try {
        return LocalDate.parse(t.take(10)).atStartOfDay(K.KST).toInstant().toEpochMilli()
    } catch (_: Throwable) {
    }
    return 0L
}

fun todayKst(nowMs: Long): String = Instant.ofEpochMilli(nowMs).atZone(K.KST).toLocalDate().toString()

fun isAfter21(nowMs: Long): Boolean =
    Instant.ofEpochMilli(nowMs).atZone(K.KST).toLocalTime().let { it.hour >= K.SETTLE_HOUR }

fun plusDays(date: String, delta: Long): String = try {
    LocalDate.parse(date.trim()).plusDays(delta).toString()
} catch (_: Throwable) {
    date
}

fun validDateStr(s: String): Boolean = try {
    LocalDate.parse(s.trim())
    true
} catch (_: Throwable) {
    false
}

fun fmtNum(n: Int): String = String.format(Locale.KOREA, "%,d", n)

/** 0 → "0분", 45 → "45분", 60 → "1시간", 352 → "5시간 52분" */
fun fmtMin(totalMin: Int): String {
    if (totalMin <= 0) return "0분"
    val h = totalMin / 60
    val m = totalMin % 60
    return when {
        h == 0 -> "${m}분"
        m == 0 -> "${h}시간"
        else -> "${h}시간 ${m}분"
    }
}

/** 초 → "00:30:00" (HH:MM:SS) */
fun fmtHms(sec: Int): String {
    val s = Math.max(0, sec)
    return String.format(Locale.KOREA, "%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
}

private fun ampmHour(hour24: Int): Pair<String, Int> {
    val ampm = if (hour24 < 12) "오전" else "오후"
    var h = hour24 % 12
    if (h == 0) h = 12
    return Pair(ampm, h)
}

/** "2026. 12. 31. 오전 11:10:16" — PC 카드 '마지막 수신' 표시 (KST) */
fun fmtDateTimeKor(ms: Long): String {
    if (ms <= 0L) return ""
    val t = Instant.ofEpochMilli(ms).atZone(K.KST)
    val (ampm, h) = ampmHour(t.hour)
    return String.format(
        Locale.KOREA, "%04d. %02d. %02d. %s %02d:%02d:%02d",
        t.year, t.monthValue, t.dayOfMonth, ampm, h, t.minute, t.second
    )
}

/** "12. 31. 오후 08:06" — PC 기록 행 오른쪽 시각 (KST) */
fun fmtShortKor(ms: Long): String {
    if (ms <= 0L) return "-"
    val t = Instant.ofEpochMilli(ms).atZone(K.KST)
    val (ampm, h) = ampmHour(t.hour)
    return String.format(Locale.KOREA, "%02d. %02d. %s %02d:%02d", t.monthValue, t.dayOfMonth, ampm, h, t.minute)
}

/**
 * PC 사용 기록 행 오른쪽 도장 — KST 시각 "HH:mm"(24시간) + 날짜 "MM. dd.".
 *  - updatedAt ISO 시각을 우선 해석하고(한국 KST), 없거나 해석 불가면 date("YYYY-MM-DD")만 날짜로 표시한다(시각 "").
 *  - v1.8: 기존 한 줄 "01. 01. 오전 10:52" 가 실기기에서 날짜만 보이던 문제 → 시각·날짜를 짧은 두 조각으로 분리.
 */
data class PcRowStamp(val time: String, val date: String)

fun pcRowStamp(updatedAt: String?, date: String): PcRowStamp {
    val ms = parseMillis(updatedAt)
    if (ms > 0L) {
        val t = Instant.ofEpochMilli(ms).atZone(K.KST)
        return PcRowStamp(
            time = String.format(Locale.KOREA, "%02d:%02d", t.hour, t.minute),
            date = String.format(Locale.KOREA, "%02d. %02d.", t.monthValue, t.dayOfMonth)
        )
    }
    val rawDate = date.trim()
    val d = try {
        LocalDate.parse(rawDate)
    } catch (_: Throwable) {
        null
    } ?: return PcRowStamp("", rawDate)
    return PcRowStamp("", String.format(Locale.KOREA, "%02d. %02d.", d.monthValue, d.dayOfMonth))
}

/** ISO 시각 → "2026-12-30 14:05" (KST) — 최초 입력·최근 수정 표시 */
fun fmtIsoDateTime(iso: String?): String {
    val ms = parseMillis(iso)
    if (ms <= 0L) return "-"
    val t = Instant.ofEpochMilli(ms).atZone(K.KST)
    return String.format(Locale.KOREA, "%04d-%02d-%02d %02d:%02d", t.year, t.monthValue, t.dayOfMonth, t.hour, t.minute)
}

/** "21:26:49" — 최근 확인 시각 (KST, 24시간) */
fun fmtClockKst(ms: Long): String {
    if (ms <= 0L) return ""
    val t = Instant.ofEpochMilli(ms).atZone(K.KST)
    return String.format(Locale.KOREA, "%02d:%02d:%02d", t.hour, t.minute, t.second)
}

/** "오후 9:26:49" — 최근 확인 시각 (KST, 오전/오후) */
fun fmtClockKor(ms: Long): String {
    if (ms <= 0L) return ""
    val t = Instant.ofEpochMilli(ms).atZone(K.KST)
    val (ampm, h) = ampmHour(t.hour)
    return String.format(Locale.KOREA, "%s %d:%02d:%02d", ampm, h, t.minute, t.second)
}

/** "2026-12-31" → "12-31(수)" */
fun shortDateLabel(date: String): String {
    val d = try {
        LocalDate.parse(date.trim())
    } catch (_: Throwable) {
        return date
    }
    val w = arrayOf("월", "화", "수", "목", "금", "토", "일")[d.dayOfWeek.value - 1]
    return String.format(Locale.KOREA, "%02d-%02d(%s)", d.monthValue, d.dayOfMonth, w)
}

/* ─────────────────────────── 1탭: 핸드폰 사용시간 ─────────────────────────── */

data class ChipCalc(val overMin: Int, val exactChips: Int, val payoutChips: Int)

/** vacation-time Code.gs calcChips_ 와 같은 규칙 */
fun calcChips(minutes: Int, config: VacationConfig): ChipCalc {
    val over = Math.max(0, minutes - config.freeMin)
    val exact = Math.round(over * config.chipPer30 / 30.0).toInt()
    val payout = when {
        over <= 0 -> 0
        config.payoutMode == "exact" -> exact
        else -> (Math.round(exact / 100.0) * 100).toInt()
    }
    return ChipCalc(over, exact, payout)
}

data class PhoneDay(val kid: String, val date: String, val phoneMin: Int, val tabletMin: Int) {
    val totalMin: Int get() = phoneMin + tabletMin
    val hasData: Boolean get() = phoneMin > 0 || tabletMin > 0
}

/**
 * 선택한 날짜의 아이별 핸드폰·태블릿 합산.
 *  - kidFilter == "전체" 이면 기록이 있는 아이만 (onlyWithData=true) 또는 5명 전부
 *  - kidFilter 가 아이 이름이면 그 아이 1명 (기록이 없어도 0분으로 반환)
 */
fun phoneDays(date: String, usage: List<DeviceUse>, kidFilter: String, onlyWithData: Boolean = true): List<PhoneDay> {
    val kids = if (kidFilter == K.ALL) K.KIDS else listOf(kidFilter)
    val out = ArrayList<PhoneDay>()
    for (k in kids) {
        var p = 0
        var t = 0
        for (u in usage) {
            if (u.date != date || u.kid != k) continue
            if (u.device == "태블릿") t += u.minutes else p += u.minutes
        }
        val day = PhoneDay(k, date, p, t)
        if (kidFilter == K.ALL && onlyWithData && !day.hasData) continue
        out.add(day)
    }
    return out
}

enum class PhoneSettle(val label: String) {
    DONE("밤 9시 정산완료 ✓"),
    BEFORE("오늘 밤 9시 정산 전"),
    WAITING("밤 9시 정산 대기 · 미정산")
}

/**
 * 밤 9시 정산 상태.
 *  - Record(정산표)의 paid == true → 정산완료
 *  - 오늘인데 아직 21시 전 → '오늘 밤 9시 정산 전'
 *  - 그 외(지난 날 미납, 또는 오늘 21시 이후 미납) → '밤 9시 정산 대기 · 미정산'
 */
fun phoneSettleState(date: String, rec: SettleRec?, nowMs: Long): PhoneSettle {
    if (rec != null && rec.paid) return PhoneSettle.DONE
    val today = todayKst(nowMs)
    if (date > today) return PhoneSettle.BEFORE
    if (date == today && !isAfter21(nowMs)) return PhoneSettle.BEFORE
    return PhoneSettle.WAITING
}

/* ─────────────────────────── 1탭 v1.11: 미정산 내역 ─────────────────────────── */

/** 미정산 1건 — date < 오늘(KST) · !paid · payoutChips > 0 */
data class UnpaidItem(
    val date: String,
    val kid: String,
    val minutes: Int,
    val overMin: Int,
    val payoutChips: Int
)

data class UnpaidSummary(val count: Int, val totalChips: Int)

/**
 * 미정산 내역만 추린다 (정산완료 · 0칩 자동완료 · 오늘·미래 · 0칩 초과 없음은 제외).
 *  - Records 행이 있으면 그 행의 minutes · overMin · payoutChips 를 쓰고 paid == true 면 뺸다.
 *  - Records 행이 없고 deviceUsage 만 있는 지난 날은 핸드폰+태블릿 합산 분으로 calcChips 계산해 넣는다.
 *  - 정렬: 날짜 최신순 → 아이 순서(이산·이서·이설·이수·이솔)
 */
fun unpaidSettleItems(
    records: List<SettleRec>,
    usage: List<DeviceUse>,
    config: VacationConfig,
    kidFilter: String,
    today: String
): List<UnpaidItem> {
    val t = today.trim()
    if (!YMD_RE.matches(t) || !validDateStr(t)) return emptyList()
    data class Key(val date: String, val kid: String)
    val recByKey = HashMap<Key, SettleRec>()
    for (r in records) recByKey[Key(r.date.trim(), r.kid.trim())] = r
    val usageMin = HashMap<Key, Int>()
    for (u in usage) {
        val k = u.kid.trim()
        if (k !in K.KIDS) continue
        val key = Key(u.date.trim(), k)
        usageMin[key] = (usageMin[key] ?: 0) + Math.max(0, u.minutes)
    }
    val keys = LinkedHashSet<Key>()
    keys.addAll(recByKey.keys)
    keys.addAll(usageMin.keys)
    val out = ArrayList<UnpaidItem>()
    for (key in keys) {
        val d = key.date
        val kid = key.kid
        if (!YMD_RE.matches(d) || !validDateStr(d)) continue
        if (!(d < t)) continue                           // 오늘·미래는 제외
        if (kid !in K.KIDS) continue
        if (kidFilter != K.ALL && kid != kidFilter) continue
        val rec = recByKey[key]
        if (rec != null) {
            if (rec.paid) continue
            if (rec.payoutChips <= 0) continue
            out.add(UnpaidItem(d, kid, rec.minutes, rec.overMin, rec.payoutChips))
        } else {
            val min = usageMin[key] ?: 0
            if (min <= 0) continue
            val c = calcChips(min, config)
            if (c.payoutChips <= 0) continue
            out.add(UnpaidItem(d, kid, min, c.overMin, c.payoutChips))
        }
    }
    out.sortWith(compareByDescending<UnpaidItem> { it.date }.thenBy { K.KIDS.indexOf(it.kid).let { i -> if (i < 0) 99 else i } })
    return out
}

fun unpaidSummary(items: List<UnpaidItem>): UnpaidSummary =
    UnpaidSummary(items.size, items.sumOf { Math.max(0, it.payoutChips) })

/** "2027-01-01" → "1월 1일 (금)" (미정산 내역 날짜 · 잘못된 날짜면 원문) */
fun unpaidDateLabel(date: String): String {
    val d = try {
        LocalDate.parse(date.trim())
    } catch (_: Throwable) {
        return date
    }
    val w = arrayOf("월", "화", "수", "목", "금", "토", "일")[d.dayOfWeek.value - 1]
    return "${d.monthValue}월 ${d.dayOfMonth}일 ($w)"
}

/** "1월 1일 (금) · 이솔" */
fun unpaidItemTitle(it: UnpaidItem): String = "${unpaidDateLabel(it.date)} · ${it.kid}"

/** "6시간 55분 (초과 235분)" */
fun unpaidItemDetail(it: UnpaidItem): String = "${fmtMin(it.minutes)} (초과 ${it.overMin}분)"

/** 한 줄 요약 예: "1월 1일 (금) · 이솔 · 6시간 55분 (초과 235분) · 3,900칩 · 미정산" */
fun unpaidItemText(it: UnpaidItem): String =
    "${unpaidItemTitle(it)} · ${unpaidItemDetail(it)} · ${fmtNum(it.payoutChips)}칩 · 미정산"

/* ─────────────────────────── 1탭 v1.2: 앱별 사용시간 · 타임라인 ─────────────────────────── */

object DeviceFilter {
    const val ALL = "전체"
    const val PHONE = "핸드폰"
    const val TABLET = "태블릿"
}

/** 시트 DeviceUse.device("폰"/"태블릿")가 화면 기기 필터에 맞는지 */
fun deviceMatchesFilter(device: String, filter: String): Boolean = when (filter) {
    DeviceFilter.PHONE -> device != "태블릿"
    DeviceFilter.TABLET -> device == "태블릿"
    else -> true
}

/** 이 아이가 태블릿을 쓰는지(전송된 DeviceUsage 행 중 '태블릿' 이 한 번이라도 있으면) */
fun hasTablet(kid: String, usage: List<DeviceUse>): Boolean =
    usage.any { it.kid == kid && it.device == "태블릿" }

/** 앱별 사용시간 한 줄 — 핸드폰·태블릿을 합산한 총 시간과 기기별 분해 */
data class AppTotal(
    val app: String,
    val totalSec: Int,
    val phoneSec: Int,
    val tabletSec: Int,
    val inst: Boolean,
    val del: Boolean
) {
    val bothDevices: Boolean get() = phoneSec > 0 && tabletSec > 0
}

data class AppUsageSummary(
    val entries: List<AppTotal>,
    val appCount: Int,
    val totalSec: Int,
    /** 이 아이·날짜의 기기 기록에 앱/타임라인 데이터가 하나라도 있는지 (v2.5 업데이트 여부 안내용) */
    val hasAnyData: Boolean
)

/**
 * 선택한 날짜·아이의 앱별 사용시간.
 *  - deviceFilter == "전체" : 같은 앱이 핸드폰·태블릿 양쪽에 있으면 합산(초 합 · inst OR · del 은 모든 출처가 삭제됨일 때만)
 *  - deviceFilter == "핸드폰"/"태블릿" : 그 기기의 앱별 합계만
 *  - 합계 초 내림차순(같으면 이름순)
 */
fun appUsageSummary(date: String, usage: List<DeviceUse>, kid: String, deviceFilter: String): AppUsageSummary {
    val rows = usage.filter { it.date == date && it.kid == kid }
    val hasAnyData = rows.any { it.apps.isNotEmpty() || it.timeline.isNotEmpty() }

    class Acc(var total: Int, var phone: Int, var tablet: Int, var inst: Boolean, var delAll: Boolean)
    val map = LinkedHashMap<String, Acc>()
    for (u in rows) {
        if (!deviceMatchesFilter(u.device, deviceFilter)) continue
        val isTablet = u.device == "태블릿"
        for (a in u.apps) {
            val name = a.app.trim()
            if (name.isEmpty() || a.sec <= 0) continue
            val cur = map[name]
            if (cur == null) {
                val ph = if (isTablet) 0 else a.sec
                val tb = if (isTablet) a.sec else 0
                map[name] = Acc(a.sec, ph, tb, a.inst, a.del)
            } else {
                cur.total += a.sec
                if (isTablet) cur.tablet += a.sec else cur.phone += a.sec
                cur.inst = cur.inst || a.inst
                cur.delAll = cur.delAll && a.del
            }
        }
    }
    val entries = map.map { (name, acc) ->
        AppTotal(
            app = name,
            totalSec = acc.total,
            phoneSec = acc.phone,
            tabletSec = acc.tablet,
            inst = acc.inst,
            del = acc.delAll
        )
    }.sortedWith(compareByDescending<AppTotal> { it.totalSec }.thenBy { it.app })
    return AppUsageSummary(entries = entries, appCount = entries.size, totalSec = entries.sumOf { it.totalSec }, hasAnyData = hasAnyData)
}

/** 타임라인 한 줄 — 어느 기기의 구간인지 함께 (v1.6: k = "use" | "install" | "uninstall") */
data class TimelineRow(
    val device: String,
    val deviceLabel: String,
    val s: String,
    val e: String,
    val app: String,
    val sec: Int,
    val k: String = "use"
)

/** v1.6 — 타임라인 항목 종류 정리 (없거나 모르는 값은 "use" — 기존 데이터 호환) */
fun timelineKindOf(k: String?): String = when (k?.trim()) {
    "install" -> "install"
    "uninstall" -> "uninstall"
    else -> "use"
}

/**
 * 선택한 날짜·아이의 타임라인 구간 (기기 필터 적용).
 *  - 기본(newestFirst=false)은 시작 시각 오름차순(시간순), newestFirst=true 면 최신(늦은) 구간이 위
 *  - v1.6: 설치/삭제 이벤트(k != "use")는 사용 시간이 0초여도 남긴다. 기존 사용 구간(k == "use")은 sec > 0 인 것만.
 */
fun timelineRows(
    date: String,
    usage: List<DeviceUse>,
    kid: String,
    deviceFilter: String,
    newestFirst: Boolean = false
): List<TimelineRow> {
    val rows = ArrayList<TimelineRow>()
    for (u in usage) {
        if (u.date != date || u.kid != kid) continue
        if (!deviceMatchesFilter(u.device, deviceFilter)) continue
        val isTablet = u.device == "태블릿"
        val label = if (isTablet) "태블릿" else "핸드폰"
        for (t in u.timeline) {
            val app = t.app.trim()
            val k = timelineKindOf(t.k)
            if (app.isEmpty() || t.s.isBlank() || t.e.isBlank()) continue
            if (k == "use" && t.sec <= 0) continue
            rows.add(TimelineRow(u.device, label, t.s.trim(), t.e.trim(), app, t.sec, k))
        }
    }
    return if (newestFirst) {
        rows.sortedWith(
            compareByDescending<TimelineRow> { it.e }
                .thenByDescending { it.s }
                .thenBy { it.deviceLabel }
                .thenBy { it.app }
        )
    } else {
        rows.sortedWith(
            compareBy<TimelineRow> { it.s }
                .thenBy { it.e }
                .thenBy { it.deviceLabel }
                .thenBy { it.app }
        )
    }
}

/**
 * v1.6 — 타임라인 한 줄 제목.
 *  - 설치: "HH:mm · 앱 · 설치됨" / 삭제: "HH:mm · 앱 · 삭제됨" / 사용: "HH:mm ~ HH:mm · 앱 · 12분"
 */
fun timelineRowTitle(r: TimelineRow): String = when (timelineKindOf(r.k)) {
    "install" -> "${r.s} · ${r.app} · 설치됨"
    "uninstall" -> "${r.s} · ${r.app} · 삭제됨"
    else -> "${r.s} ~ ${r.e} · ${r.app} · ${fmtSecDur(r.sec)}"
}

/** v1.6 — 설치/삭제 이벤트 배지 글자 (사용 구간이면 null) */
fun timelineKindBadge(k: String?): String? = when (timelineKindOf(k)) {
    "install" -> "📲 설치"
    "uninstall" -> "🗑️ 삭제"
    else -> null
}

/** 초 → "1시간 12분" / "45분" / "1시간" / "1분 미만" (0 이하면 "0분") */
fun fmtSecDur(sec: Int): String {
    val s = Math.max(0, sec)
    if (s <= 0) return "0분"
    val m = Math.round(s / 60.0).toInt()
    if (m <= 0) return "1분 미만"
    val h = m / 60
    val r = m % 60
    return when {
        h == 0 -> "${r}분"
        r == 0 -> "${h}시간"
        else -> "${h}시간 ${r}분"
    }
}

/** 앱 사용 시간이 전체에서 차지하는 비율(%) — 막대 그래프 길이 */
fun appSharePct(sec: Int, totalSec: Int): Double {
    if (totalSec <= 0 || sec <= 0) return 0.0
    return Math.min(100.0, sec * 100.0 / totalSec)
}

/** v1.2 안내 문구 — 아직 앱별/타임라인 기록이 없을 때 */
const val APPS_EMPTY_GUIDE = "아직 앱별/타임라인 기록이 없어요\n(아이 기기 앱 v2.5 업데이트 후 자동 수신)"

/* ─────────────────────────── 2탭: PC 사용시간 ─────────────────────────── */

data class PcStatus(
    val pc: String,
    val lastMs: Long,
    val online: Boolean,
    val todayUsedSec: Int,
    val todayRemainSec: Int,
    val hasToday: Boolean,
    val todayEvent: String
)

/**
 * 1컴·2컴·3컴 상태 — PCUsage 전체에서 PC별 마지막 수신(최신 updatedAt)과 오늘(now 기준 KST) 마지막 기록.
 *  - online: 마지막 수신이 thresholdMs(기본 5분) 이내
 */
fun pcStatuses(pcUsage: List<PcUsageRec>, nowMs: Long, thresholdMs: Long = K.PC_ONLINE_MS): List<PcStatus> {
    val today = todayKst(nowMs)
    return K.PCS.map { pc ->
        var lastMs = 0L
        var latestToday: PcUsageRec? = null
        var latestTodayMs = -1L
        for (r in pcUsage) {
            if (r.pc != pc) continue
            val ms = parseMillis(r.updatedAt)
            if (ms > lastMs) lastMs = ms
            if (r.date == today) {
                val m = if (ms > 0) ms else -1L
                if (latestToday == null || m >= latestTodayMs) {
                    latestToday = r
                    latestTodayMs = m
                }
            }
        }
        val online = lastMs > 0L && Math.abs(nowMs - lastMs) <= thresholdMs
        PcStatus(
            pc = pc,
            lastMs = lastMs,
            online = online,
            todayUsedSec = latestToday?.usedSec ?: 0,
            todayRemainSec = latestToday?.remainSec ?: 0,
            hasToday = latestToday != null,
            todayEvent = latestToday?.event ?: ""
        )
    }
}

/** PCUsage 목록 필터 (날짜 · PC · 아이) + 최신순 */
fun filterPcUsage(list: List<PcUsageRec>, date: String, pc: String, kid: String): List<PcUsageRec> {
    return list
        .filter { (date.isEmpty() || it.date == date) && (pc == K.ALL || it.pc == pc) && (kid == K.ALL || it.kid == kid) }
        .sortedWith(
            compareByDescending<PcUsageRec> { parseMillis(it.updatedAt) }
                .thenByDescending { it.date }
                .thenByDescending { it.id }
        )
}

/** "2컴 · 이설 시간 만료" / "2컴 · 전원 켜짐" — 기록 제목 */
fun pcRowTitle(r: PcUsageRec): String {
    val ev = when {
        r.event.isNotEmpty() -> r.event
        r.status.isNotEmpty() -> r.status
        else -> "기록"
    }
    return if (r.kid.isEmpty()) "${r.pc} · $ev" else "${r.pc} · ${r.kid} $ev"
}

/** "사용 00:30:00 · 남은 00:00:00" — v1.8 까지 목록 부제로 썼음. v1.9 부터 목록은 pcRowText 를 쓴다(함수는 호환용으로 남김). */
fun pcUsedRemainLabel(r: PcUsageRec): String = "사용 ${fmtHms(r.usedSec)} · 남은 ${fmtHms(r.remainSec)}"

/* ── v1.9: PC '최근 사용 기록' 행 — 시각 이벤트 중심 제목·부제 ── */

/** v1.9 — PC 기록 행 제목·부제 (제목 한 줄 + 부제 한 줄) */
data class PcRowText(val title: String, val subtitle: String)

/** v1.9 — PC 기록 행 이벤트 종류 */
enum class PcRowKind {
    POWER_ON,     // 전원 켜짐
    LOGIN,        // 사용 시작 · 이어하기 (로그인)
    CHARGE,       // 시간 충전 …
    PAUSE,        // 일시정지
    END,          // 바로 종료 · 대기 30분 종료 · 시간 만료 · 프로그램 종료 · 사용 종료 · 로그아웃
    POWER_OFF,    // 전원 꺼짐 · 전원 끄기
    LIVE_ACTIVE,  // 상태 행(하트비트) — 사용 중
    LIVE_STATE,   // 상태 행(하트비트) — 대기 중 · 일시정지 · 시간 충전 중 · 부모님 모드 …
    OTHER
}

private val PC_LIVE_ID_RE = Regex("^pc\\d+live$")

/** pc-kiosk 상태 행(고정 id `pcNlive` · 60초 하트비트로 덮어쓰기)인지 */
fun isPcLiveRow(r: PcUsageRec): Boolean = PC_LIVE_ID_RE.matches(r.id.trim())

/** 이벤트 문자열 분류 — pc-kiosk 가 보내는 실제 이벤트 이름 기준 (전원 켜짐 · 사용 시작 · 이어하기 · 시간 충전 X · 일시정지 · 바로 종료/대기 30분 종료/시간 만료/전원 끄기/프로그램 종료 · 상태 행) */
fun pcRowKind(r: PcUsageRec): PcRowKind {
    val ev = r.event.trim().ifEmpty { r.status.trim() }
    val compact = ev.replace(" ", "")
    // 상태 행(고정 id pcNlive)은 이벤트가 "이산 시간 충전 중"·"이산 일시정지" 처럼 이벤트 행과 겹쳐 보이므로 먼저 구분한다.
    if (isPcLiveRow(r)) {
        return when {
            compact.contains("사용중") -> PcRowKind.LIVE_ACTIVE
            ev.contains("전원") && (ev.contains("꺼") || ev.contains("끄")) -> PcRowKind.POWER_OFF
            ev.contains("꺼짐") -> PcRowKind.POWER_OFF
            ev.contains("프로그램 종료") -> PcRowKind.END
            else -> PcRowKind.LIVE_STATE
        }
    }
    return when {
        ev.contains("전원") && (ev.contains("꺼") || ev.contains("끄")) -> PcRowKind.POWER_OFF
        ev.contains("꺼짐") -> PcRowKind.POWER_OFF
        ev.contains("전원") && ev.contains("켜") -> PcRowKind.POWER_ON
        compact.contains("사용중") -> PcRowKind.LIVE_ACTIVE
        ev.contains("프로그램 종료") -> PcRowKind.END
        ev.contains("사용 시작") || ev.contains("이어하기") || ev.contains("로그인") -> PcRowKind.LOGIN
        ev.contains("시간 충전") -> PcRowKind.CHARGE
        ev.contains("일시정지") -> PcRowKind.PAUSE
        ev.contains("종료") || ev.contains("만료") || ev.contains("로그아웃") -> PcRowKind.END
        else -> PcRowKind.OTHER
    }
}

/** 상태 행이 아직 살아 있는지 — nowMs 기준 PC_ONLINE_MS(5분) 이내 수신. nowMs <= 0 이면 살아 있는 것으로 본다. */
fun isPcLiveAlive(r: PcUsageRec, nowMs: Long): Boolean {
    if (nowMs <= 0L) return true
    val ms = parseMillis(r.updatedAt)
    if (ms <= 0L) return true
    return Math.abs(nowMs - ms) <= K.PC_ONLINE_MS
}

/**
 * v1.10 — PC 기록 행에 표시할 남은 시간(초).
 *  - remainSec 이 0보다 크면 remainSec 그대로, 아니면 remainingMinutes(분) × 60, 둘 다 없으면 0.
 */
fun pcRowRemainSec(r: PcUsageRec): Int {
    if (r.remainSec > 0) return r.remainSec
    if (r.remainingMinutes > 0) return r.remainingMinutes * 60
    return 0
}

/** v1.10 — "남은 HH:MM:SS" (v1.9 상태 행의 `남은 ${fmtHms(r.remainSec)}` 와 같은 포맷) */
fun pcRowRemainLabel(r: PcUsageRec): String = "남은 ${fmtHms(pcRowRemainSec(r))}"

/**
 * v1.9 — PC '최근 사용 기록' 행 제목·부제.
 *  - v1.8 까지 부제는 "사용 00:08:28 · 남은 04:13:34" 였다. 사용/남은 시간은 위 1·2·3컴 상태 카드에 이미 보이므로,
 *    목록은 "컴퓨터 켜짐 · 12:55 / 로그인 시각 12:58 / 충전 시각 12:58 / 종료 시각 14:02 / 꺼진 시각 14:03" 같은
 *    시각 이벤트 중심의 짧은 한 줄로 바꾼다. (오른쪽 도장 HH:mm · MM. dd. 는 v1.8 pcRowStamp 그대로)
 *  - 상태 행(pcNlive 하트비트)은 지금 살아 있을 때만 "현재 사용 중 · 남은 03:28:34" 로 간단히 표시하고,
 *    오프라인이면 "마지막 상태 · …" 로 구분한다.
 *  - v1.10: 사용 시작(로그인)·일시정지·종료 행의 시각 옆에 **남은 시간만** `· 남은 HH:MM:SS` 로 붙인다
 *    (사용 시간 usedSec 은 넣지 않는다). 전원 켜짐/꺼짐·충전·기타 행은 v1.9 그대로.
 *    로그인·일시정지는 남은 시간이 있을 때만 붙이고(없으면 v1.9 라벨 그대로), 종료 행은 시간 만료(0초)도
 *    "남은 00:00:00" 으로 보여 준다.
 */
fun pcRowText(r: PcUsageRec, nowMs: Long = 0L): PcRowText {
    val ev = r.event.trim()
    val pc = r.pc.trim().ifEmpty { "PC" }
    val who = r.kid.trim()
    val time = pcRowStamp(r.updatedAt, r.date).time
    val base = pcRowTitle(r)
    val remainSec = pcRowRemainSec(r)
    // v1.10 — 시각 라벨 옆 `· 남은 HH:MM:SS`. 남은 시간이 0보다 클 때만 붙인다(종료 행은 0초도 표시).
    val remainText = pcRowRemainLabel(r)
    val remainSuffix = if (remainSec > 0) " · $remainText" else ""
    return when (pcRowKind(r)) {
        PcRowKind.POWER_ON -> PcRowText(base, if (time.isEmpty()) "컴퓨터 켜짐" else "컴퓨터 켜짐 · $time")
        PcRowKind.LOGIN -> {
            val evName = ev.ifEmpty { "사용 시작" }
            val title = if (who.isEmpty()) "$pc · 로그인 ($evName)" else "$pc · $who 로그인 ($evName)"
            val sub = when {
                time.isNotEmpty() -> "로그인 시각 $time$remainSuffix"
                remainSec > 0 -> remainText
                else -> "로그인"
            }
            PcRowText(title, sub)
        }
        PcRowKind.CHARGE -> PcRowText(base, if (time.isEmpty()) "충전" else "충전 시각 $time")
        PcRowKind.PAUSE -> {
            val sub = when {
                time.isNotEmpty() -> "일시정지 시각 $time$remainSuffix"
                remainSec > 0 -> remainText
                else -> "일시정지"
            }
            PcRowText(base, sub)
        }
        PcRowKind.END -> {
            // 종료는 0초(시간 만료)도 "남은 00:00:00" 으로 분명히 보여 준다.
            PcRowText(base, if (time.isEmpty()) remainText else "종료 시각 $time · $remainText")
        }
        PcRowKind.POWER_OFF -> PcRowText("$pc · 전원 꺼짐", if (time.isEmpty()) "꺼짐" else "꺼진 시각 $time")
        PcRowKind.LIVE_ACTIVE -> {
            val alive = isPcLiveAlive(r, nowMs)
            val remain = "남은 ${fmtHms(r.remainSec)}"
            PcRowText(base, if (alive) "현재 사용 중 · $remain" else "마지막 상태 · 사용 중 · $remain")
        }
        PcRowKind.LIVE_STATE -> {
            val alive = isPcLiveAlive(r, nowMs)
            val state = when {
                ev.contains("일시정지") -> "일시정지 · 남은 ${fmtHms(r.remainSec)}"
                ev.contains("대기") -> "대기 중"
                ev.contains("시간 충전") -> "시간 충전 중"
                ev.contains("시간 확인") -> "시간 확인 중"
                ev.contains("부모님") -> "부모님 모드"
                ev.isEmpty() -> "상태"
                else -> ev
            }
            PcRowText(base, (if (alive) "현재 " else "마지막 상태 · ") + state)
        }
        PcRowKind.OTHER -> PcRowText(base, if (time.isEmpty()) "기록" else "기록 시각 $time")
    }
}

/** 키오스크(chip-ledger) 기록 중 PC 시간(minutes[0])이 있는 'PC 구매 내역' */
fun pcPurchases(records: List<ChipRecord>, date: String, kid: String): List<ChipRecord> {
    return records
        .filter { it.date == date && (kid == K.ALL || it.who == kid) && (it.minutes.getOrNull(0) ?: 0) > 0 }
        .sortedByDescending { it.ts }
}

/** PC 구매 칩 — chip-ledger calcNeeded 의 PC 몫: round(분/30) × 500칩 */
fun pcChipsOf(pcMinutes: Int): Int = Math.round(Math.max(0, pcMinutes) / 30.0).toInt() * 500

/* ─────────────────────────── 3탭: 키오스크 장부 ─────────────────────────── */

/** 편의점 정가 × 50% → 100칩 단위 반올림, 100~3000칩 (chip-ledger priceToChips 와 동일) */
fun priceToChips(price: Int): Int {
    if (price <= 0) return 0
    var c = Math.round(price * 0.5 / 100.0).toInt() * 100
    if (c < 100) c = 100
    if (c > 3000) c = 3000
    return c
}

fun sumSnackChips(snacks: List<SnackItem>): Int = snacks.sumOf { Math.max(0, it.chips) }

/** chip-ledger calcNeeded 와 동일: PC·핸드폰·태블릿·TV 시간(30분 단위 500칩) + 핸드폰&태블릿 칩 + 간식 칩 */
fun calcNeeded(minutes: List<Int>, ptChips: Int, snacks: List<SnackItem>): Int {
    var steps = 0
    for (i in 0 until 4) steps += Math.round((minutes.getOrNull(i) ?: 0) / 30.0).toInt()
    return steps * K.CHIP_PER_30 + Math.max(0, ptChips) + sumSnackChips(snacks)
}

/** 낸 칩 합계 — chips[0..4] × (100,200,300,400,500) */
fun calcPaid(chips: List<Int>): Int {
    var t = 0
    for (i in 0 until 5) {
        val n = chips.getOrNull(i) ?: 0
        t += Math.max(0, n) * K.CHIP_TYPES[i].value
    }
    return t
}

fun changeSum(change: Map<Int, Int>): Int = change.entries.sumOf { it.key * Math.max(0, it.value) }

/** 거스름돈 자동 추천 — 500칩부터 큰 단위로 채움 (chip-ledger autoChangeChips 와 동일) */
fun autoChangeChips(due: Int): List<Int> {
    val out = IntArray(5)
    var rem = Math.max(0, due)
    for (i in 4 downTo 0) {
        if (rem <= 0) break
        val v = K.CHIP_TYPES[i].value
        var n = rem / v
        if (n > 99) n = 99
        out[i] = n
        rem -= n * v
    }
    return out.toList()
}

/** 칩 → 시간 (500칩 = 30분) */
fun chipsToMinutes(chips: Int): Int = Math.round(Math.max(0, chips) * 30.0 / K.CHIP_PER_30).toInt()

data class KioskSummary(
    val count: Int,
    val totalNeeded: Int,
    val totalPaid: Int,
    val chipCounts: List<Int>,
    val changeCounts: List<Int>
)

/** 총 구매내역 합계 — 건수 · 필요 칩 · 낸 칩 · 색상별 낸 칩 개수 · 거슬러받을 칩 개수 */
fun kioskSummary(records: List<ChipRecord>): KioskSummary {
    val inCnt = IntArray(5)
    val chCnt = IntArray(5)
    var need = 0
    var paid = 0
    for (r in records) {
        need += r.needed
        paid += r.paid
        for (i in 0 until 5) {
            inCnt[i] += r.chips.getOrNull(i) ?: 0
            chCnt[i] += (r.change[K.CHIP_TYPES[i].value] ?: 0)
        }
    }
    return KioskSummary(records.size, need, paid, inCnt.toList(), chCnt.toList())
}

/**
 * v1.11 — 「핸드폰&태블릿」 정산 대상 날짜.
 *  - settleDate(아이앱 정산일)가 YYYY-MM-DD 로 유효하고 결제일 이하이면 그 날짜
 *  - 없거나 유효하지 않으면 결제일 전날 (chip-ledger ptSettleDateOf · vacation-time kioskTargetDate_ 와 같은 규칙)
 *  - 결제일이 YYYY-MM-DD 로 유효하지 않으면 ''
 */
private val YMD_RE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

fun ptSettleDateOf(date: String, settleDate: String?): String {
    val d = date.trim()
    if (!YMD_RE.matches(d) || !validDateStr(d)) return ""
    val sd = (settleDate ?: "").trim()
    if (YMD_RE.matches(sd) && validDateStr(sd) && sd <= d) return sd
    return plusDays(d, -1)
}

/** "2027-01-01" → "1월1일" (칩 구매내역 요약 날짜 · 잘못된 날짜면 "") */
fun fmtSettleDateCompact(date: String): String {
    val d = try {
        LocalDate.parse(date.trim())
    } catch (_: Throwable) {
        return ""
    }
    return "${d.monthValue}월${d.dayOfMonth}일"
}

/**
 * v1.11 — 키오스크 「핸드폰&태블릿」 내역 문구.
 *  예: "1월1일 핸드폰 초과시간 (1시간 36분 · 1,600칩)"
 *  날짜를 만들 수 없으면 예전 문구 "핸드폰&태블릿 (…)" 로 보여 준다.
 */
fun ptSummaryText(r: ChipRecord): String {
    val c = Math.max(0, r.ptChips)
    val sd = fmtSettleDateCompact(ptSettleDateOf(r.date, r.settleDate))
    val head = if (sd.isNotEmpty()) "$sd 핸드폰 초과시간" else "핸드폰&태블릿"
    return "$head (${fmtMin(chipsToMinutes(c))} · ${fmtNum(c)}칩)"
}

/** chip-ledger itemsSummary 와 같은 내역 한 줄 (PC·TV·간식은 기존 그대로, 핸드폰&태블릿은 v1.11 날짜 문구) */
fun itemsSummary(r: ChipRecord): String {
    val parts = ArrayList<String>()
    val m = r.minutes
    val pc = m.getOrNull(0) ?: 0
    val ph = m.getOrNull(1) ?: 0
    val tb = m.getOrNull(2) ?: 0
    val tv = m.getOrNull(3) ?: 0
    if (pc > 0) parts.add("PC ${pc}분")
    if (r.ptChips > 0) parts.add(ptSummaryText(r))
    if (ph > 0) parts.add("핸드폰 ${ph}분")
    if (tb > 0) parts.add("태블릿 ${tb}분")
    if (tv > 0) parts.add("TV ${tv}분")
    for (s in r.snacks) {
        if (s.label.isNotBlank()) parts.add("${s.label}(${fmtNum(s.chips)})")
        else parts.add("간식 ${fmtNum(s.chips)}")
    }
    return parts.joinToString(" + ")
}

/** "냄: 초록×1, 빨강×2" — 낸 칩 배지 문자열 */
fun chipCountsLabel(counts: List<Int>, withChip: Boolean = true): String {
    val parts = ArrayList<String>()
    for (i in 0 until 5) {
        val n = counts.getOrNull(i) ?: 0
        if (n <= 0) continue
        val nm = K.CHIP_TYPES[i].name
        parts.add(if (withChip) "$nm×$n" else "$nm×$n(${fmtNum(K.CHIP_TYPES[i].value)}칩)")
    }
    return parts.joinToString(" · ")
}

/* ─────────────────────────── 4탭: 용돈기입장 ─────────────────────────── */

fun normalizeCategory(raw: String?, isIncome: Boolean): String {
    val c = (raw ?: "").trim()
    val cats = if (isIncome) K.INCOME_CATS else K.EXPENSE_CATS
    return if (c in cats) c else "기타"
}

/** 누적 잔액 — 내역 줄의 '제외' 체크와 관계없이 실제 입출금 그대로 잔액에 반영한다. */
fun allowanceBalance(list: List<AllowanceRec>): Int =
    list.sumOf { if (it.isIncome) it.amount else -it.amount }

/* ── v1.10: 용돈기입장 내역 줄 '제외' 체크 (로컬 SharedPreferences 전용 · Code.gs/시트 무변경) ── */

/** '제외' 체크로 통계에서 빼는 id 를 걸러낸 목록 (수입·지출 모두) */
fun withoutExcludedAllow(list: List<AllowanceRec>, excludedIds: Set<String>): List<AllowanceRec> =
    if (excludedIds.isEmpty()) list else list.filter { it.id !in excludedIds }

/** '제외' 체크 토글 — 체크된 id 집합을 돌려준다 (없으면 넣고, 있으면 뺀다) */
fun toggleExcludedId(ids: Set<String>, id: String): Set<String> {
    val out = LinkedHashSet(ids)
    if (!out.add(id)) out.remove(id)
    return out
}

fun monthRange(year: Int, month: Int): Pair<String, String> {
    val first = LocalDate.of(year, month, 1)
    val last = first.withDayOfMonth(first.lengthOfMonth())
    return first.toString() to last.toString()
}

/** 월별 검색 — date 가 그 달 안(YYYY-MM)인 항목 */
fun inMonth(list: List<AllowanceRec>, year: Int, month: Int): List<AllowanceRec> {
    val prefix = String.format(Locale.KOREA, "%04d-%02d-", year, month)
    return list.filter { it.date.startsWith(prefix) }
}

data class AllowSummary(val totalIn: Int, val totalOut: Int, val balance: Int)

fun periodSummary(list: List<AllowanceRec>, year: Int, month: Int, excludedIds: Set<String> = emptySet()): AllowSummary {
    var tIn = 0
    var tOut = 0
    for (e in inMonth(list, year, month)) {
        // v1.10 — 내역 줄 '제외' 체크된 항목은 이번 달 수입·지출 합계에서 뺀다
        if (e.id in excludedIds) continue
        if (e.isIncome) tIn += e.amount else tOut += e.amount
    }
    return AllowSummary(tIn, tOut, tIn - tOut)
}

/**
 * 통장식 누적 잔액 — 전체 내역을 오래된 순(date → createdAt → id)으로 합산해
 * 각 거래 직후의 잔액(running balance)을 id 별로 돌려준다. ('제외' 체크 항목도 잔액에는 그대로 포함)
 */
fun runningBalances(list: List<AllowanceRec>): Map<String, Int> {
    val out = HashMap<String, Int>()
    var run = 0
    val chrono = list.sortedWith(
        compareBy<AllowanceRec> { it.date }.thenBy { parseMillis(it.createdAt) }.thenBy { it.id }
    )
    for (e in chrono) {
        run += if (e.isIncome) e.amount else -e.amount
        out[e.id] = run
    }
    return out
}

/** 내역 화면 정렬 — 최신 입력 순 (date 내림차순 → createdAt 내림차순 → id 내림차순) */
fun sortAllowanceDesc(list: List<AllowanceRec>): List<AllowanceRec> =
    list.sortedWith(
        compareByDescending<AllowanceRec> { it.date }
            .thenByDescending { parseMillis(it.createdAt) }
            .thenByDescending { it.id }
    )

/** typeFilter: 0 전체 · 1 수입만 · 2 지출만 */
fun filterAllowanceByType(list: List<AllowanceRec>, typeFilter: Int): List<AllowanceRec> = when (typeFilter) {
    1 -> list.filter { it.isIncome }
    2 -> list.filter { !it.isIncome }
    else -> list
}

data class CatStat(val category: String, val amount: Int, val pct: Double, val enabled: Boolean)

data class ExpenseView(
    val income: Int,
    val expense: Int,
    /** 이번 달 수입 대비 지출 (%) — 수입이 0원이면 null */
    val percent: Double?,
    val cats: List<CatStat>
)

/**
 * 지출 분류 비율 & 수입 대비 지출 비율.
 *  - enabled 에 없는 분류는 지출 합계·비율·막대에서 모두 제외한다 (실시간 재계산).
 *  - cats 는 지출 6개 분류(간식·식사·학용품·취미·쇼핑·기타) 고정 순서, pct 는 '선택된 지출 합계' 기준.
 *  - v1.10: excludedIds 에 있는 내역(내역 줄 '제외' 체크)은 수입 분모·지출 합계·분류별 금액/비율
 *    계산에서 모두 뺀다. (목록·잔액에는 그대로 남는다)
 */
fun expenseView(monthList: List<AllowanceRec>, enabled: Set<String>, excludedIds: Set<String> = emptySet()): ExpenseView {
    val income = monthList.filter { it.isIncome && it.id !in excludedIds }.sumOf { it.amount }
    val sums = LinkedHashMap<String, Int>()
    for (c in K.EXPENSE_CATS) sums[c] = 0
    for (e in monthList) {
        if (e.isIncome || e.id in excludedIds) continue
        val c = normalizeCategory(e.category, false)
        if (c !in enabled) continue
        sums[c] = (sums[c] ?: 0) + e.amount
    }
    val expense = sums.values.sum()
    val cats = K.EXPENSE_CATS.map { c ->
        val amt = sums[c] ?: 0
        CatStat(c, amt, if (expense > 0) amt * 100.0 / expense else 0.0, c in enabled)
    }
    val percent = if (income > 0) expense * 100.0 / income else null
    return ExpenseView(income, expense, percent, cats)
}

/* ─────────────────────────── 5탭: 영단어 공부 ─────────────────────────── */

/** 30분(1800초)당 500칩 → round(초 / 1800 × 500) */
fun studyChips(seconds: Int): Int {
    if (seconds <= 0) return 0
    return Math.round(seconds / 1800.0 * K.STUDY_CHIP_PER_30).toInt()
}

/** "1시간 2분 3초" · "12분 34초" · "0초" */
fun fmtStudyTime(seconds: Int): String {
    val s = Math.max(0, seconds)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    return when {
        h > 0 -> "${h}시간 ${m}분 ${sec}초"
        m > 0 -> "${m}분 ${sec}초"
        else -> "${sec}초"
    }
}

/** 날짜만 보고 밤 9시 자동 정산 시각이 지났는지 (새 기록의 '정산완료' 기본값) */
fun studyAutoSettled(date: String, nowMs: Long): Boolean {
    val today = todayKst(nowMs)
    return date < today || (date == today && isAfter21(nowMs))
}

fun studySettledLabel(settled: Boolean): String =
    if (settled) "정산완료 ✓ · 매일 밤 9시 정산" else "매일 밤 9시 정산 예정"

/** 영단어 공부 목록 필터 (날짜 · 아이) + 최신 updatedAt 순 */
fun filterStudyLogs(logs: List<StudyLogRec>, date: String, kid: String): List<StudyLogRec> {
    return logs
        .filter { (date.isEmpty() || it.date == date) && (kid == K.ALL || it.kid == kid) }
        .sortedByDescending { parseMillis(it.updatedAt) }
}

/* ─────────────────────────── 6탭: 가족 스케줄 (FamilySchedule) ─────────────────────────── */

/** "#RRGGBB" → ARGB 컬러 Int (해석 불가 → fallback) */
fun parseHexColor(hex: String?, fallback: Int = 0xFF16A34A.toInt()): Int {
    val h = (hex ?: "").trim()
    if (!Regex("^#[0-9A-Fa-f]{6}$").matches(h)) return fallback
    return try {
        (0xFF000000L or h.substring(1).toLong(16)).toInt()
    } catch (_: Throwable) {
        fallback
    }
}

/** 사람 필터: "전체" → 모두 · "가족" → 가족전체(가족) 일정 · 아이 이름 → 그 아이 일정 */
fun scheduleMatchesWho(s: ScheduleRec, filter: String): Boolean {
    if (filter.isEmpty() || filter == K.ALL) return true
    val w = s.who.trim()
    if (filter == "가족") return w == "가족전체" || w == "가족" || w == "가족 전체"
    return w == filter
}

/** 스케줄이 그 날짜에 걸리나 — endDate 가 있으면 date~endDate 범위(양끝 포함) */
fun scheduleCoversDate(s: ScheduleRec, date: String): Boolean {
    val start = s.date.trim()
    if (start.isEmpty() || date < start) return false
    val end = if (validDateStr(s.endDate) && s.endDate >= start) s.endDate else start
    return date <= end
}

/** 그 달(1~31일) 안에서 스케줄이 걸리는 날짜 목록 — 달력 점 표시용 (최대 62일) */
fun scheduleDatesInMonth(s: ScheduleRec, year: Int, month: Int): List<String> {
    val out = ArrayList<String>()
    val (ms, me) = monthRange(year, month)
    val start0 = s.date.trim()
    if (start0.isEmpty()) return out
    val end0 = if (validDateStr(s.endDate) && s.endDate >= start0) s.endDate else start0
    val start = maxOf(start0, ms)
    val end = minOf(end0, me)
    if (start > end) return out
    var d = try {
        LocalDate.parse(start)
    } catch (_: Throwable) {
        return out
    }
    var guard = 0
    while (d.toString() <= end && guard < 62) {
        out.add(d.toString())
        d = d.plusDays(1)
        guard++
    }
    return out
}

/** 그 날짜의 일정 목록 (사람 필터 적용) — 시간 없는 일정은 뒤로, 시간 순 */
fun schedulesOnDate(schedules: List<ScheduleRec>, date: String, filter: String): List<ScheduleRec> {
    return schedules
        .filter { scheduleCoversDate(it, date) && scheduleMatchesWho(it, filter) }
        .sortedWith(
            compareBy<ScheduleRec> { if (it.time.isEmpty()) "99:99" else it.time }
                .thenBy { it.date }
                .thenBy { it.title }
        )
}

/**
 * 다가오는 일정 — 오늘이거나 이후에 끝나는(범위 일정 포함) 일정을 날짜·시간 순으로 최대 limit 개.
 * 진행 중인 범위 일정은 오늘을 시작점으로 본다.
 */
fun upcomingSchedules(schedules: List<ScheduleRec>, today: String, filter: String, limit: Int = 10): List<ScheduleRec> {
    return schedules
        .filter { scheduleMatchesWho(it, filter) }
        .filter {
            val end = if (validDateStr(it.endDate) && it.endDate >= it.date) it.endDate else it.date
            end >= today
        }
        .sortedWith(
            compareBy<ScheduleRec> { if (it.date < today) today else it.date }
                .thenBy { if (it.time.isEmpty()) "99:99" else it.time }
                .thenBy { it.date }
        )
        .take(limit)
}

/** 월간 달력 셀 — 일요일 시작(일~토), 앞뒤 빈칸은 null (7의 배수 길이) */
fun buildMonthCells(year: Int, month: Int): List<LocalDate?> {
    val first = LocalDate.of(year, month, 1)
    val lead = first.dayOfWeek.value % 7   // SUN(7)->0, MON(1)->1 ... SAT(6)->6
    val days = first.lengthOfMonth()
    val cells = ArrayList<LocalDate?>()
    repeat(lead) { cells.add(null) }
    for (d in 1..days) cells.add(first.withDayOfMonth(d))
    while (cells.size % 7 != 0) cells.add(null)
    return cells
}

/** 일정 시각 표시 — "18:30" 또는 "종일" */
fun scheduleTimeLabel(s: ScheduleRec): String = if (s.time.isNotEmpty()) s.time else "종일"

/* ─────────────────────────── 5탭+: 📄 영단어 시험지 PDF ─────────────────────────── */

/** 시험지 기본 기간 — words28.json 전체 28단어 (2026-12-07 ~ 2027-01-03) */
const val EXAM_FULL_START = "2026-12-07"
const val EXAM_FULL_END = "2027-01-03"
/** 시험지 문제 수 · 문제당 점수 (10문제 × 10점 = 100점 만점) */
const val EXAM_MAX_QUESTIONS = 10
const val EXAM_POINTS_PER_Q = 10

/**
 * 28단어 영영풀이 (중1 '영영풀이' 문제) — 답 단어(원형)가 정의문에 들어가지 않게 쓴다.
 * 단위 테스트: 28단어 모두 정의가 있고, 정의문에 답 단어가 없어야 한다.
 */
object WordDefs {
    val DEFS: Map<String, String> = mapOf(
        "judge" to "a person who decides cases in a court; to decide something after thinking",
        "peak" to "the highest point of a mountain or hill",
        "hook" to "a curved tool for catching fish or hanging things",
        "dig" to "to make a hole in the ground with a tool or your hands",
        "tomb" to "a place where a dead person is buried",
        "soil" to "the brown earth that plants grow in",
        "separate" to "to divide two or more things so they are not together",
        "grammar" to "the rules for putting words together correctly in a language",
        "bud" to "a small new part of a plant that will become a leaf or a flower",
        "fairy" to "a small magic person in stories who can fly",
        "chase" to "to run after someone or something to catch them",
        "bruise" to "a dark mark on your skin that appears after you hit it",
        "jail" to "a building where people who break the law are kept",
        "loosen" to "to make something less tight or free to move",
        "direction" to "the way in which someone or something moves or points",
        "ax" to "a tool with a sharp metal blade for cutting wood",
        "string" to "a thin rope used for tying things",
        "slip" to "to slide suddenly and fall or almost fall",
        "lunar" to "relating to the moon or the moon's cycle",
        "beverage" to "a drink, such as water, juice, or tea",
        "calm" to "peaceful and quiet; not moving or excited",
        "earn" to "to get money by working",
        "chimney" to "a tall pipe that takes smoke from a fire up out of a building",
        "palm" to "the flat inside part of your hand",
        "eager" to "wanting to do something very much",
        "equal" to "the same in size, number, or amount",
        "wrinkle" to "a small line or fold on skin or clothes",
        "tickle" to "to touch someone lightly so that they laugh"
    )

    fun defOf(word: String): String = DEFS[word.trim().lowercase(Locale.ROOT)] ?: ""
    fun has(word: String): Boolean = defOf(word).isNotEmpty()
}

/** 대상 아이 → 학년 난이도 (이산 중3 · 이서 중1 · 이설·이수·이솔 초6) */
enum class ExamLevel(val grade: String, val desc: String) {
    MID3("중3", "문맥/예문 빈칸 + 4지선다 혼합"),
    MID1("중1", "쉬운 문장/대화 빈칸 + 영영풀이/2지선다 혼합"),
    ELE6("초6", "기초 빈칸 + 2지선다 + 뜻 맞추기 혼합")
}

fun examLevelFor(kid: String): ExamLevel = when (kid.trim()) {
    "이산" -> ExamLevel.MID3
    "이서" -> ExamLevel.MID1
    else -> ExamLevel.ELE6
}

fun examGradeFor(kid: String): String = examLevelFor(kid).grade

/** 선택 기간(시작일 ~ 종료일, 양끝 포함)에 날짜가 든 단어만 — 날짜·단어 순. 잘못된 기간이면 빈 목록 */
fun wordsInRange(words: List<WordEntry>, start: String, end: String): List<WordEntry> {
    val s = start.trim()
    val e = end.trim()
    if (!validDateStr(s) || !validDateStr(e) || s > e) return emptyList()
    return words
        .filter { it.date.trim() >= s && it.date.trim() <= e }
        .sortedWith(compareBy<WordEntry> { it.date }.thenBy { it.word })
}

/** 빠른 선택 — "전체 28개"(단어 데이터 전체 기간) · "최근 7일" · "최근 14일"(오늘 기준, 양끝 포함) */
fun examQuickRange(quick: String, today: String, words: List<WordEntry>): Pair<String, String> {
    return when (quick) {
        "최근 7일" -> plusDays(today, -6) to today
        "최근 14일" -> plusDays(today, -13) to today
        else -> {
            val dates = words.map { it.date.trim() }.filter { validDateStr(it) }
            val s = dates.minOrNull() ?: EXAM_FULL_START
            val e = dates.maxOrNull() ?: EXAM_FULL_END
            s to e
        }
    }
}

/** 문제 유형 */
enum class QType(val label: String) {
    SENTENCE_BLANK_WRITE("예문 빈칸"),
    SENTENCE_BLANK_CHOICE("예문 빈칸 선택형"),
    DIALOG_BLANK_WRITE("대화 빈칸"),
    DEF_CHOICE("영영풀이"),
    MEANING_CHOICE("뜻 → 단어"),
    WORD_MEANING_MATCH("뜻 맞추기"),
    BASIC_BLANK_WRITE("기초 빈칸")
}

/**
 * 시험지 한 문제.
 *  - options 가 비어 있으면 주관식(빈칸 쓰기) — hint 에 "(첫 글자 X, N글자)" 가 들어간다.
 *  - options 가 있으면 선택형(4지선다/2지선다) — answer 는 보기 중 정답 문자열.
 *  - ko 는 항상 비어 있지 않다 — PDF 에 `[한글 해석] ko` 로 찍힌다.
 *  - answerWord 는 언제나 words28.json 의 원형 단어(어형 변형 없음).
 */
data class ExamQuestion(
    val no: Int,
    val kind: QType,
    val typeLabel: String,
    val instruction: String,
    val mainText: String,
    val ko: String,
    val hint: String,
    val options: List<String>,
    val answer: String,
    val answerWord: String,
    val answerMean: String,
    val answerPos: String
) {
    val subjective: Boolean get() = options.isEmpty()
    /** 선택형 정답 보기 번호(0부터) — 주관식이면 -1 */
    val answerIndex: Int get() = options.indexOf(answer)
    val score: Int get() = EXAM_POINTS_PER_Q
}

/** 시험지 한 장 — 문제 순서와 같은 순서의 단어(정답·변형 해설표용) */
data class ExamPaper(
    val kid: String,
    val grade: String,
    val level: ExamLevel,
    val start: String,
    val end: String,
    val poolCount: Int,
    val questions: List<ExamQuestion>,
    val words: List<WordEntry>
) {
    val count: Int get() = questions.size
    /** 만점 = 문제 수 × 10점 (10문제면 100점) */
    val totalPoints: Int get() = count * EXAM_POINTS_PER_Q
}

/** 보기 기호 ①②③④⑤ */
fun choiceMark(index: Int): String = listOf("①", "②", "③", "④", "⑤")[index.coerceIn(0, 4)]

/** 정답 표시 — 주관식 "judge" · 선택형 "② judge" */
fun examAnswerDisplay(q: ExamQuestion): String =
    if (q.answerIndex >= 0) "${choiceMark(q.answerIndex)} ${q.answer}" else q.answer

/** 주관식 힌트 — "(첫 글자 j, 5글자)" */
fun blankHint(word: String): String {
    val w = word.trim()
    if (w.isEmpty()) return ""
    return "(첫 글자 ${w.first().lowercaseChar()}, ${w.length}글자)"
}

/** 기초 빈칸 글자 틀 — "judge" → "j _ _ _ _" */
fun letterPattern(word: String): String {
    val w = word.trim()
    if (w.isEmpty()) return ""
    return w.mapIndexed { i, c -> if (i == 0) c.toString() else "_" }.joinToString(" ")
}

/** 예문에서 원형 단어(대소문자 무시, 낱말 경계) 한 곳만 "______" 로 바꾼다. 원형이 없으면 null */
fun sentenceWithBlank(exEn: String, word: String): String? {
    val w = word.trim()
    if (w.isEmpty()) return null
    val m = Regex("(?i)(?<![A-Za-z])" + Regex.escape(w) + "(?![A-Za-z])").find(exEn) ?: return null
    return exEn.substring(0, m.range.first) + "______" + exEn.substring(m.range.last + 1)
}

private fun hasForm(s: String): Boolean {
    val t = s.trim()
    return t.isNotEmpty() && t != "—" && t != "-"
}

/** 어형 변형 해설 — 복수 · 과거 · 진행/3인칭 · 파생어 (words28.json 의 pl/past/ing/deriv 그대로) */
fun inflectionNote(w: WordEntry): String {
    val parts = ArrayList<String>()
    if (hasForm(w.pl)) parts.add("복수 ${w.pl.trim()}")
    if (hasForm(w.past)) parts.add("과거 ${w.past.trim()}")
    if (hasForm(w.ing)) parts.add("진행·3인칭 ${w.ing.trim()}")
    if (hasForm(w.deriv)) parts.add("파생·참고 ${w.deriv.trim()}")
    return if (parts.isEmpty()) "변형 없음 (원형 그대로)" else parts.joinToString(" · ")
}

/** 저장 파일 이름 — 영단어_시험지_{이름}_{학년}_{YYYYMMDD}.pdf */
fun examFileName(kid: String, grade: String, dateIso: String): String {
    val d = dateIso.trim().replace("-", "").replace(".", "")
    return "영단어_시험지_${kid.trim()}_${grade.trim()}_$d.pdf"
}

/** 학년별 문제 유형 순서 (10문제 기준 — 기간 단어가 10개 미만이면 앞에서부터 count 개) */
fun examKindPlan(level: ExamLevel, count: Int): List<QType> {
    val base: List<QType> = when (level) {
        ExamLevel.MID3 -> listOf(
            QType.SENTENCE_BLANK_WRITE, QType.SENTENCE_BLANK_CHOICE,
            QType.SENTENCE_BLANK_WRITE, QType.SENTENCE_BLANK_CHOICE,
            QType.SENTENCE_BLANK_WRITE, QType.SENTENCE_BLANK_CHOICE,
            QType.SENTENCE_BLANK_WRITE, QType.SENTENCE_BLANK_CHOICE,
            QType.SENTENCE_BLANK_WRITE, QType.SENTENCE_BLANK_CHOICE
        )
        ExamLevel.MID1 -> listOf(
            QType.DIALOG_BLANK_WRITE, QType.DEF_CHOICE, QType.SENTENCE_BLANK_WRITE, QType.MEANING_CHOICE, QType.DEF_CHOICE,
            QType.DIALOG_BLANK_WRITE, QType.SENTENCE_BLANK_WRITE, QType.MEANING_CHOICE, QType.DEF_CHOICE, QType.SENTENCE_BLANK_WRITE
        )
        ExamLevel.ELE6 -> listOf(
            QType.BASIC_BLANK_WRITE, QType.WORD_MEANING_MATCH, QType.MEANING_CHOICE,
            QType.BASIC_BLANK_WRITE, QType.WORD_MEANING_MATCH, QType.MEANING_CHOICE,
            QType.BASIC_BLANK_WRITE, QType.WORD_MEANING_MATCH, QType.MEANING_CHOICE,
            QType.BASIC_BLANK_WRITE
        )
    }
    if (count <= 0) return emptyList()
    return (0 until count).map { base[it % base.size] }
}

/** 보기 수 — 중3 4지선다 · 중1/초6 2지선다 */
fun examOptionCount(level: ExamLevel): Int = if (level == ExamLevel.MID3) 4 else 2

/** 오답 보기 단어 고르기 — 같은 단어·같은 뜻 제외, 기간 단어 먼저 → 전체 28단어에서 채움 */
private fun pickDistractors(w: WordEntry, n: Int, pool: List<WordEntry>, all: List<WordEntry>, rnd: java.util.Random): List<WordEntry> {
    val out = ArrayList<WordEntry>()
    val seenWords = HashSet<String>()
    seenWords.add(w.word.trim().lowercase(Locale.ROOT))
    fun takeFrom(src: List<WordEntry>) {
        for (c in src.shuffled(rnd)) {
            if (out.size >= n) return
            val lw = c.word.trim().lowercase(Locale.ROOT)
            if (lw in seenWords || c.mean.trim() == w.mean.trim()) continue
            seenWords.add(lw)
            out.add(c)
        }
    }
    takeFrom(pool)
    takeFrom(all)
    return out
}

private fun qTypeLabel(kind: QType, optionCount: Int): String = when (kind) {
    QType.SENTENCE_BLANK_WRITE, QType.DIALOG_BLANK_WRITE, QType.BASIC_BLANK_WRITE -> "${kind.label} (주관식)"
    else -> "${kind.label} (${optionCount}지선다)"
}

private fun makeBasicBlank(no: Int, w: WordEntry): ExamQuestion = ExamQuestion(
    no = no,
    kind = QType.BASIC_BLANK_WRITE,
    typeLabel = qTypeLabel(QType.BASIC_BLANK_WRITE, 0),
    instruction = "다음 뜻에 알맞은 영어 단어를 빈칸에 써넣으시오.",
    mainText = "${w.mean.trim()}\n${letterPattern(w.word)}",
    ko = w.exKo.trim(),
    hint = blankHint(w.word),
    options = emptyList(),
    answer = w.word,
    answerWord = w.word,
    answerMean = w.mean,
    answerPos = w.pos
)

private fun buildQuestion(
    no: Int,
    kind: QType,
    w: WordEntry,
    level: ExamLevel,
    pool: List<WordEntry>,
    all: List<WordEntry>,
    rnd: java.util.Random
): ExamQuestion {
    val nOpt = examOptionCount(level)
    fun enOptions(n: Int): List<String> =
        (listOf(w.word) + pickDistractors(w, n - 1, pool, all, rnd).map { it.word }).shuffled(rnd)

    fun koOptions(n: Int): List<String> =
        (listOf(w.mean) + pickDistractors(w, n - 1, pool, all, rnd).map { it.mean }).shuffled(rnd)

    return when (kind) {
        QType.SENTENCE_BLANK_WRITE -> {
            val blanked = sentenceWithBlank(w.exEn, w.word)
            if (blanked == null) makeBasicBlank(no, w)
            else ExamQuestion(
                no = no,
                kind = QType.SENTENCE_BLANK_WRITE,
                typeLabel = qTypeLabel(QType.SENTENCE_BLANK_WRITE, 0),
                instruction = "다음 문장의 빈칸에 알맞은 영어 단어를 쓰시오.",
                mainText = blanked,
                ko = w.exKo.trim(),
                hint = blankHint(w.word),
                options = emptyList(),
                answer = w.word,
                answerWord = w.word,
                answerMean = w.mean,
                answerPos = w.pos
            )
        }
        QType.SENTENCE_BLANK_CHOICE -> {
            val blanked = sentenceWithBlank(w.exEn, w.word)
            if (blanked == null) {
                buildQuestion(no, QType.DEF_CHOICE, w, level, pool, all, rnd)
            } else {
                ExamQuestion(
                    no = no,
                    kind = QType.SENTENCE_BLANK_CHOICE,
                    typeLabel = qTypeLabel(QType.SENTENCE_BLANK_CHOICE, nOpt),
                    instruction = "다음 문장의 빈칸에 알맞은 단어를 고르시오.",
                    mainText = blanked,
                    ko = w.exKo.trim(),
                    hint = "",
                    options = enOptions(nOpt),
                    answer = w.word,
                    answerWord = w.word,
                    answerMean = w.mean,
                    answerPos = w.pos
                )
            }
        }
        QType.DIALOG_BLANK_WRITE -> ExamQuestion(
            no = no,
            kind = QType.DIALOG_BLANK_WRITE,
            typeLabel = qTypeLabel(QType.DIALOG_BLANK_WRITE, 0),
            instruction = "대화의 빈칸에 알맞은 영어 단어를 쓰시오.",
            mainText = "A: What is \"${w.mean.trim()}\" in English?\nB: ______",
            ko = w.exKo.trim(),
            hint = blankHint(w.word),
            options = emptyList(),
            answer = w.word,
            answerWord = w.word,
            answerMean = w.mean,
            answerPos = w.pos
        )
        QType.DEF_CHOICE -> {
            val def = WordDefs.defOf(w.word)
            if (def.isEmpty()) {
                ExamQuestion(
                    no = no,
                    kind = QType.MEANING_CHOICE,
                    typeLabel = qTypeLabel(QType.MEANING_CHOICE, nOpt),
                    instruction = "다음 우리말 뜻에 알맞은 영어 단어를 고르시오.",
                    mainText = "뜻: ${w.mean.trim()}",
                    ko = w.exKo.trim(),
                    hint = "",
                    options = enOptions(nOpt),
                    answer = w.word,
                    answerWord = w.word,
                    answerMean = w.mean,
                    answerPos = w.pos
                )
            } else {
                ExamQuestion(
                    no = no,
                    kind = QType.DEF_CHOICE,
                    typeLabel = qTypeLabel(QType.DEF_CHOICE, nOpt),
                    instruction = "다음 영영풀이에 알맞은 단어를 고르시오.",
                    mainText = def,
                    ko = w.mean.trim(),
                    hint = "",
                    options = enOptions(nOpt),
                    answer = w.word,
                    answerWord = w.word,
                    answerMean = w.mean,
                    answerPos = w.pos
                )
            }
        }
        QType.MEANING_CHOICE -> ExamQuestion(
            no = no,
            kind = QType.MEANING_CHOICE,
            typeLabel = qTypeLabel(QType.MEANING_CHOICE, nOpt),
            instruction = "다음 우리말 뜻에 알맞은 영어 단어를 고르시오.",
            mainText = "뜻: ${w.mean.trim()}",
            ko = w.exKo.trim(),
            hint = "",
            options = enOptions(nOpt),
            answer = w.word,
            answerWord = w.word,
            answerMean = w.mean,
            answerPos = w.pos
        )
        QType.WORD_MEANING_MATCH -> ExamQuestion(
            no = no,
            kind = QType.WORD_MEANING_MATCH,
            typeLabel = qTypeLabel(QType.WORD_MEANING_MATCH, nOpt),
            instruction = "다음 영어 단어의 뜻으로 알맞은 것을 고르시오.",
            mainText = w.word,
            ko = w.exKo.trim(),
            hint = "",
            options = koOptions(nOpt),
            answer = w.mean,
            answerWord = w.word,
            answerMean = w.mean,
            answerPos = w.pos
        )
        QType.BASIC_BLANK_WRITE -> makeBasicBlank(no, w)
    }
}

/**
 * 시험지 만들기 — 선택 기간 단어 중 랜덤 10문제(기간 단어가 10개 미만이면 있는 만큼) × 10점.
 *  - 워드뱅크 없음 · 모든 문항 ko([한글 해석]) 있음 · 주관식은 (첫 글자, 글자 수) 힌트
 *  - 정답은 언제나 원형 단어(어형 변형 없음) · 같은 단어 중복 출제 없음
 */
fun generateExam(words: List<WordEntry>, kid: String, start: String, end: String, seed: Long): ExamPaper {
    val level = examLevelFor(kid)
    val pool = wordsInRange(words, start, end)
    val rnd = java.util.Random(seed)
    val picked = pool.shuffled(rnd).take(EXAM_MAX_QUESTIONS)
    val plan = examKindPlan(level, picked.size)
    val questions = ArrayList<ExamQuestion>()
    val used = ArrayList<WordEntry>()
    for ((i, w) in picked.withIndex()) {
        questions.add(buildQuestion(i + 1, plan[i], w, level, pool, words, rnd))
        used.add(w)
    }
    return ExamPaper(
        kid = kid.trim(),
        grade = level.grade,
        level = level,
        start = start.trim(),
        end = end.trim(),
        poolCount = pool.size,
        questions = questions,
        words = used
    )
}
