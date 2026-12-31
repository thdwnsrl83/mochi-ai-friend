package com.songi.timetracker

import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * v2.4 가족 스케줄 한 건 — 시트 `FamilySchedule` 탭 / 부모님 앱과 같은 모양.
 *   { id, date, time, endDate, title, who, memo, color, createdBy, updatedAt }
 *  - who   : 가족전체 · 엄마 · 아빠 · 이산 · 이서 · 이설 · 이수 · 이솔 (Code.gs SCHEDULE_WHOS)
 *  - time  : "HH:mm" 또는 ""(종일)
 *  - endDate : 여러 날 일정의 마지막 날 ("" 이면 하루)
 *  - color : "#RRGGBB" (달력 점 색)
 */
data class ScheduleItem(
    val id: String,
    val date: String,
    val time: String = "",
    val endDate: String = "",
    val title: String,
    val who: String = ScheduleLogic.WHO_FAMILY,
    val memo: String = "",
    val color: String = ScheduleLogic.DEFAULT_COLOR,
    val createdBy: String = "",
    val updatedAt: String = ""
)

/**
 * v2.4 가족 스케줄 순수 로직 (Android 의존 없음 — JVM 단위 테스트 대상).
 * 부모님 앱(ParentLogic)과 같은 규칙: 일요일 시작 달력 · 사람 필터 · 날짜 범위 일정 · 다가오는 일정.
 */
object ScheduleLogic {

    const val WHO_FAMILY = "가족전체"
    val WHO_LIST = listOf("가족전체", "엄마", "아빠", "이산", "이서", "이설", "이수", "이솔")

    const val FILTER_ALL = "전체"
    const val FILTER_FAMILY = "가족"
    /** 사람 필터 칩: 전체 / 가족 / 이산 / 이서 / 이설 / 이수 / 이솔 */
    val FILTERS = listOf(FILTER_ALL, FILTER_FAMILY, "이산", "이서", "이설", "이수", "이솔")

    const val DEFAULT_COLOR = "#16A34A"
    /** 일정 색 선택칩 (달력 점 색) */
    val COLORS = listOf("#16A34A", "#2563EB", "#EA580C", "#DC2626", "#7C3AED", "#0891B2")

    private val KST: ZoneId = ZoneId.of("Asia/Seoul")
    private val TIME_RE = Regex("^(\\d{1,2})[:.\\s]?(\\d{2})$")
    private val HEX_RE = Regex("^#[0-9A-Fa-f]{6}$")

    /* ─────────────────────── 값 정리 ─────────────────────── */

    /** 시트 who 값 정리 — '가족'/'전체'/'가족 전체' → '가족전체', 그 외 알 수 없는 값도 '가족전체' */
    fun normalizeWho(raw: String?): String {
        val s = (raw ?: "").trim()
        if (s.isEmpty() || s == "가족" || s == "전체" || s == "가족 전체") return WHO_FAMILY
        return if (s in WHO_LIST) s else WHO_FAMILY
    }

    /** 화면 표시용 대상 이름 — '가족전체' → '가족' */
    fun whoLabel(who: String): String {
        val w = who.trim()
        return if (w.isEmpty() || w == WHO_FAMILY || w == "가족" || w == "가족 전체") "가족" else w
    }

    /** "8:00" · "08.30" → "08:00" / "08:30" · 빈 값·해석 불가 → "" (Code.gs normTime_ 과 같은 규칙) */
    fun normalizeTime(raw: String?): String {
        val s = (raw ?: "").trim()
        if (s.isEmpty()) return ""
        val m = TIME_RE.find(s) ?: return ""
        val h = m.groupValues[1].toIntOrNull() ?: return ""
        val mi = m.groupValues[2].toIntOrNull() ?: return ""
        if (h < 0 || h > 23 || mi < 0 || mi > 59) return ""
        return String.format(Locale.ROOT, "%02d:%02d", h, mi)
    }

    /** 시간 입력 검사 — 빈 값(종일)은 통과, 적었으면 "HH:mm" 으로 해석돼야 통과 */
    fun isTimeInputValid(raw: String?): Boolean {
        val s = (raw ?: "").trim()
        return s.isEmpty() || normalizeTime(s).isNotEmpty()
    }

    fun normalizeColor(raw: String?): String {
        val s = (raw ?: "").trim()
        return if (HEX_RE.matches(s)) s.uppercase(Locale.ROOT) else DEFAULT_COLOR
    }

    /** "#RRGGBB" → ARGB 컬러 Int (해석 불가 → fallback) */
    fun parseHexColor(hex: String?, fallback: Int = 0xFF16A34A.toInt()): Int {
        val h = (hex ?: "").trim()
        if (!HEX_RE.matches(h)) return fallback
        return try {
            (0xFF000000L or h.substring(1).toLong(16)).toInt()
        } catch (_: Throwable) {
            fallback
        }
    }

    fun validDateStr(s: String?): Boolean {
        val t = (s ?: "").trim()
        if (t.length != 10) return false
        return try {
            LocalDate.parse(t).toString() == t
        } catch (_: Throwable) {
            false
        }
    }

    /* ─────────────────────── 사람 필터 ─────────────────────── */

    /** 사람 필터: "전체" → 모두 · "가족" → 가족전체 일정 · 아이 이름 → 그 아이 일정 */
    fun matchesWho(s: ScheduleItem, filter: String): Boolean {
        if (filter.isBlank() || filter == FILTER_ALL) return true
        val w = s.who.trim()
        if (filter == FILTER_FAMILY) return w == WHO_FAMILY || w == "가족" || w == "가족 전체"
        return w == filter
    }

    /* ─────────────────────── 날짜 · 달력 ─────────────────────── */

    /** 스케줄이 그 날짜에 걸리나 — endDate 가 있으면 date~endDate 범위(양끝 포함) */
    fun coversDate(s: ScheduleItem, date: String): Boolean {
        val start = s.date.trim()
        if (start.isEmpty() || date < start) return false
        val end = if (validDateStr(s.endDate) && s.endDate >= start) s.endDate.trim() else start
        return date <= end
    }

    /** 달의 첫날~마지막날 ("YYYY-MM-DD") */
    fun monthRange(year: Int, month: Int): Pair<String, String> {
        val first = LocalDate.of(year, month, 1)
        return first.toString() to first.withDayOfMonth(first.lengthOfMonth()).toString()
    }

    /** 그 달(1~31일) 안에서 스케줄이 걸리는 날짜 목록 — 달력 점 표시용 (최대 62일) */
    fun datesInMonth(s: ScheduleItem, year: Int, month: Int): List<String> {
        val out = ArrayList<String>()
        val (ms, me) = monthRange(year, month)
        val start0 = s.date.trim()
        if (start0.isEmpty()) return out
        val end0 = if (validDateStr(s.endDate) && s.endDate >= start0) s.endDate.trim() else start0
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
    fun onDate(schedules: List<ScheduleItem>, date: String, filter: String): List<ScheduleItem> {
        return schedules
            .filter { coversDate(it, date) && matchesWho(it, filter) }
            .sortedWith(
                compareBy<ScheduleItem> { if (it.time.isBlank()) "99:99" else it.time }
                    .thenBy { it.date }
                    .thenBy { it.title }
            )
    }

    /**
     * 다가오는 일정 — 오늘이거나 이후에 끝나는(범위 일정 포함) 일정을 날짜·시간 순으로 최대 limit 개.
     * 진행 중인 범위 일정은 오늘을 시작점으로 본다.
     */
    fun upcoming(schedules: List<ScheduleItem>, today: String, filter: String, limit: Int = 12): List<ScheduleItem> {
        return schedules
            .filter { matchesWho(it, filter) }
            .filter {
                val start = it.date.trim()
                if (start.isEmpty()) return@filter false
                val end = if (validDateStr(it.endDate) && it.endDate >= start) it.endDate.trim() else start
                end >= today
            }
            .sortedWith(
                compareBy<ScheduleItem> { if (it.date < today) today else it.date }
                    .thenBy { if (it.time.isBlank()) "99:99" else it.time }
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
    fun timeLabel(s: ScheduleItem): String = if (s.time.isNotBlank()) s.time else "종일"

    /** 여러 날 일정인지 (endDate 가 date 보다 뒤) */
    fun isMultiDay(s: ScheduleItem): Boolean {
        val start = s.date.trim()
        return validDateStr(s.endDate) && s.endDate.trim() > start
    }

    /** "1/1 ~ 1/3" · 하루 일정이면 "" */
    fun rangeLabel(s: ScheduleItem): String {
        if (!isMultiDay(s)) return ""
        return "${mdLabel(s.date)} ~ ${mdLabel(s.endDate)}"
    }

    /** "2027-01-05" → "1/5" */
    fun mdLabel(date: String): String {
        val d = try {
            LocalDate.parse(date.trim())
        } catch (_: Throwable) {
            return date
        }
        return "${d.monthValue}/${d.dayOfMonth}"
    }

    /** "2027-01-05" → "1/5(화)" */
    fun shortDate(date: String): String {
        val d = try {
            LocalDate.parse(date.trim())
        } catch (_: Throwable) {
            return date
        }
        return "${d.monthValue}/${d.dayOfMonth}(${weekdayKo(d)})"
    }

    /** "2027-01-05 (화)" */
    fun dateLabel(date: String): String {
        val d = try {
            LocalDate.parse(date.trim())
        } catch (_: Throwable) {
            return date
        }
        return String.format(Locale.KOREA, "%04d-%02d-%02d (%s)", d.year, d.monthValue, d.dayOfMonth, weekdayKo(d))
    }

    /** "1월 5일 (화)" */
    fun dayLabel(date: String): String {
        val d = try {
            LocalDate.parse(date.trim())
        } catch (_: Throwable) {
            return date
        }
        return "${d.monthValue}월 ${d.dayOfMonth}일 (${weekdayKo(d)})"
    }

    fun weekdayKo(d: LocalDate): String = arrayOf("월", "화", "수", "목", "금", "토", "일")[d.dayOfWeek.value - 1]

    fun todayKst(nowMs: Long = System.currentTimeMillis()): String =
        java.time.Instant.ofEpochMilli(nowMs).atZone(KST).toLocalDate().toString()

    /** 그 날짜에 걸린 일정들의 색 점 (사람 필터 적용 · 중복 색 제거 · 최대 max 개) */
    fun dotsForDate(schedules: List<ScheduleItem>, date: String, filter: String, max: Int = 3): List<String> {
        val out = ArrayList<String>()
        for (s in onDate(schedules, date, filter)) {
            val c = normalizeColor(s.color)
            if (!out.contains(c)) out.add(c)
            if (out.size >= max) break
        }
        return out
    }

    /** 오늘 일정 건수 (사람 필터 적용) */
    fun countOnDate(schedules: List<ScheduleItem>, date: String, filter: String = FILTER_ALL): Int =
        onDate(schedules, date, filter).size

    /**
     * 홈 `📅 가족 스케줄` 카드 부제 — "오늘 일정 N건" 또는 다음 일정 한 줄.
     * 예: "오늘 일정 2건" · "다음 · 1/5(월) 18:30 가족회의" · "다음 · 1/5(월) 가족회의" · "일정 없음"
     */
    fun homeSubtitle(schedules: List<ScheduleItem>, today: String): String {
        val todays = onDate(schedules, today, FILTER_ALL)
        if (todays.isNotEmpty()) return "오늘 일정 ${todays.size}건"
        val next = upcoming(schedules, today, FILTER_ALL, 1).firstOrNull() ?: return "일정 없음"
        val whenPart = buildString {
            append(shortDate(next.date))
            if (next.time.isNotBlank()) append(" ").append(next.time)
        }
        val title = if (next.title.length > 9) next.title.take(9) + "…" else next.title
        return "다음 · $whenPart $title"
    }

    /** 레코드 하나를 id 로 찾아 바꾸거나(없으면 더한다) — 저장 응답 반영용 */
    fun upsert(list: List<ScheduleItem>, item: ScheduleItem): List<ScheduleItem> {
        val out = ArrayList<ScheduleItem>(list)
        val i = out.indexOfFirst { it.id == item.id }
        if (i >= 0) out[i] = item else out.add(item)
        return out
    }

    fun remove(list: List<ScheduleItem>, id: String): List<ScheduleItem> = list.filter { it.id != id }

    /** "입력: 이서 · 1/1 10:20" 용 짧은 시각 (updatedAt ISO → KST "1/1 10:20", 해석 불가 → "") */
    fun updatedLabel(iso: String?): String {
        val ms = AllowanceSync.parseIsoMillis(iso)
        if (ms <= 0L) return ""
        val t = java.time.Instant.ofEpochMilli(ms).atZone(KST)
        return String.format(Locale.KOREA, "%d/%d %02d:%02d", t.monthValue, t.dayOfMonth, t.hour, t.minute)
    }
}
