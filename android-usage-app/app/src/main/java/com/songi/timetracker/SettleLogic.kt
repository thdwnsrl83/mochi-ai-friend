package com.songi.timetracker

import java.time.LocalDate
import java.util.Locale

/**
 * 사용시간 정산 시트(vacation-time)의 확정 기록 한 줄.
 * GET ?action=list 응답의 records[] → publicRecord_() 한 줄과 같은 모양:
 *   { date, kid, minutes, overMin, exactChips, payoutChips, paid, confirmed, updatedAt }
 */
data class SettleRec(
    val date: String,
    val kid: String,
    val minutes: Int,
    val overMin: Int,
    val exactChips: Int,
    val payoutChips: Int,
    val paid: Boolean,
    val confirmed: Boolean,
    val updatedAt: String
)

/** GET ?action=list 응답의 deviceUsage[] 한 줄: 기기(폰/태블릿)별 실제 앱 사용시간 */
data class DeviceUse(
    val date: String,
    val kid: String,
    val device: String,
    val minutes: Int,
    val updatedAt: String
)

/**
 * 날짜 하루치 정산 계산 결과 (v2.0 — 아빠 확정 불필요).
 *  - 기기별 자동 수신(deviceUsage)에서 본인(Prefs.kid)의 폰+태블릿 합산 분으로 계산
 *  - 정산완료 = 이 기기의 로컬 정산완료 기록(localSettled) 또는 시트 records 의 paid == true
 */
data class SettleDay(
    val date: String,
    val phoneMin: Int,
    val tabletMin: Int,
    val minutes: Int,
    val overMin: Int,
    val exactChips: Int,
    val payoutChips: Int,
    val serverPaid: Boolean,
    val localSettled: Boolean
) {
    val settled: Boolean get() = serverPaid || localSettled
    val unpaid: Boolean get() = payoutChips > 0 && !settled
    val noChips: Boolean get() = payoutChips <= 0
}

/**
 * 정산 계산 순수 로직 — vacation-time/Code.gs 의 calcChips_ 와 같은 규칙.
 *   overMin      = max(0, minutes - freeMin)
 *   exactChips   = round(overMin * chipPer30 / 30)
 *   payoutChips  = overMin > 0 ? (payoutMode == 'exact' ? exactChips : round(exactChips / 100) * 100) : 0
 */
object SettleLogic {

    data class Calc(val overMin: Int, val exactChips: Int, val payoutChips: Int)

    fun calc(minutes: Int, freeMin: Int, chipPer30: Int, round100: Boolean): Calc {
        val over = Math.max(0, minutes - freeMin)
        val exact = Math.round(over * chipPer30 / 30.0).toInt()
        val payout = when {
            over <= 0 -> 0
            round100 -> (Math.round(exact / 100.0) * 100).toInt()
            else -> exact
        }
        return Calc(over, exact, payout)
    }

    /**
     * deviceUsage · records · 로컬 정산완료 기록을 합쳐 본인(Prefs.kid)의 날짜별 SettleDay 목록(최신순)을 만든다.
     *
     * @param localSettled 이 기기에서 키오스크 결제 완료(onSettled)로 표시된 날짜들
     */
    fun daysFor(
        usage: List<DeviceUse>,
        kid: String,
        records: List<SettleRec>,
        localSettled: Set<String>,
        freeMin: Int,
        chipPer30: Int,
        round100: Boolean
    ): List<SettleDay> {
        val byDate = LinkedHashMap<String, HashMap<String, Int>>()
        for (u in usage) {
            if (u.kid != kid || u.date.isBlank()) continue
            val m = byDate.getOrPut(u.date) { HashMap() }
            m[u.device] = (m[u.device] ?: 0) + u.minutes
        }
        val paidDates = records.filter { it.kid == kid && it.paid }.map { it.date }.toSet()
        val out = ArrayList<SettleDay>()
        for ((date, devMap) in byDate) {
            val phone = devMap["폰"] ?: 0
            val tablet = devMap["태블릿"] ?: 0
            val minutes = devMap.values.sum()
            val c = calc(minutes, freeMin, chipPer30, round100)
            out.add(
                SettleDay(
                    date = date,
                    phoneMin = phone,
                    tabletMin = tablet,
                    minutes = minutes,
                    overMin = c.overMin,
                    exactChips = c.exactChips,
                    payoutChips = c.payoutChips,
                    serverPaid = paidDates.contains(date),
                    localSettled = localSettled.contains(date)
                )
            )
        }
        out.sortByDescending { it.date }
        return out
    }

    private val WEEKDAYS = arrayOf("월", "화", "수", "목", "금", "토", "일")

    fun fmtNum(n: Int): String = String.format(Locale.KOREA, "%,d", n)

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

    fun parseDate(s: String): LocalDate? = try {
        LocalDate.parse(s.trim())
    } catch (_: Throwable) {
        null
    }

    fun weekdayKo(d: LocalDate): String = WEEKDAYS[d.dayOfWeek.value - 1]

    /** "2026-12-30" → "12-30(수)" */
    fun shortDate(date: String): String {
        val d = parseDate(date) ?: return date
        return String.format(Locale.KOREA, "%02d-%02d(%s)", d.monthValue, d.dayOfMonth, weekdayKo(d))
    }

    /** "2026-12-30 (수)" */
    fun dateLabel(date: String): String {
        val d = parseDate(date) ?: return date
        return String.format(Locale.KOREA, "%04d-%02d-%02d (%s)", d.year, d.monthValue, d.dayOfMonth, weekdayKo(d))
    }
}
