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

/** GET ?action=list 응답의 deviceUsage[] 한 줄: 기기(폰/태블릿)별 실제 앱 사용시간
 *  ※ device 값은 시트·서버와의 호환을 위해 기존 그대로 "폰"/"태블릿" (화면 표시만 SettleLogic.deviceLabel 로 "핸드폰") */
data class DeviceUse(
    val date: String,
    val kid: String,
    val device: String,
    val minutes: Int,
    val updatedAt: String
)

/**
 * v2.3: 이 기기 로컬 분 + 다른 기기 최신 수신 분을 합산한 결과.
 *  - combined (다른 기기 기록 > 0) 이면 기기 배지는 "핸드폰&태블릿", splitLine 은 "📱 핸드폰 X + 📟 태블릿 Y"
 *  - 아니면 기존처럼 이 기기 배지("핸드폰" / "태블릿")와 이 기기 시간만
 */
data class UsageTotal(
    val myDevice: String,
    val otherDevice: String,
    val localMin: Int,
    val otherMin: Int,
    val badgeText: String,
    val splitLine: String
) {
    val totalMin: Int get() = localMin + otherMin
    val combined: Boolean get() = otherMin > 0
}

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

    /** 오늘 기록이 정산내역(정산 대상)에 올라오는 시각 — 매일 저녁 9시(21:00, Asia/Seoul) */
    const val SETTLE_HOUR = 21

    private val KST: java.time.ZoneId = java.time.ZoneId.of("Asia/Seoul")

    data class Calc(val overMin: Int, val exactChips: Int, val payoutChips: Int)

    /* ─────────────────────── v2.3: 폰+태블릿 합산 · 표시 ─────────────────────── */

    /** 화면 표시용 기기 이름 — 저장·서버 키("폰")는 그대로 두고 표시만 "핸드폰"으로 (v2.3) */
    fun deviceLabel(device: String): String = if (device == "폰") "핸드폰" else device

    /** 이 기기(myDevice)의 반대 기기 — "폰"이면 "태블릿", "태블릿"이면 "폰" */
    fun otherDeviceOf(myDevice: String): String = if (myDevice == "태블릿") "폰" else "태블릿"

    /**
     * GET ?action=list 의 deviceUsage 에서 같은 날짜·같은 아이의 '다른 기기' 최신 분 (v2.3).
     *  - 서버는 (날짜·아이·기기) 1행 upsert 이므로 보통 1행이지만, 같은 키가 여러 행이면
     *    updatedAt 이 가장 최근인 행, updatedAt 이 비었거나 같으면 minutes 가 가장 큰 행을 쓴다.
     */
    fun otherDeviceMinutes(usage: List<DeviceUse>, date: String, kid: String, myDevice: String): Int {
        val other = otherDeviceOf(myDevice)
        val rows = usage.filter { it.date == date && it.kid == kid && it.device == other }
        if (rows.isEmpty()) return 0
        return rows.maxWithOrNull(
            compareBy<DeviceUse> { it.updatedAt }.thenBy { it.minutes }
        )?.minutes ?: 0
    }

    /**
     * 로컬 실시간 분 + 다른 기기 최신 수신 분 → 합산 총 시간·홈 기기 배지·합산 내역 한 줄.
     *  - myDevice 는 "폰"/"태블릿" 저장 키 (그 외 값은 "폰"으로 본다)
     *  - otherMin <= 0 이면 합산하지 않는다 (이산·이서, 또는 태블릿 0분)
     */
    fun usageTotal(myDevice: String, localMin: Int, otherMin: Int): UsageTotal {
        val me = if (myDevice == "태블릿") "태블릿" else "폰"
        val other = otherDeviceOf(me)
        val local = Math.max(0, localMin)
        val oth = Math.max(0, otherMin)
        val combined = oth > 0
        val badge = if (combined) "핸드폰&태블릿" else deviceLabel(me)
        val split = if (!combined) "" else {
            val phoneMin = if (me == "폰") local else oth
            val tabletMin = if (me == "태블릿") local else oth
            "📱 핸드폰 ${fmtMin(phoneMin)} + 📟 태블릿 ${fmtMin(tabletMin)}"
        }
        return UsageTotal(me, other, local, oth, badge, split)
    }

    /**
     * v2.3: 정산내역 대상 날짜인가 — 지난 날짜(date < today)는 항상, 오늘(today)은 21시 이후에만.
     *  → 낮 동안 실시간 공유(deviceUsage)로 오늘 기록이 시트에 올라가 있어도 21시 전에는 정산내역·빨간 점에 안 뜬다.
     */
    fun isSettleTarget(date: String, today: String, after21: Boolean): Boolean {
        if (date.isBlank() || today.isBlank()) return false
        return date < today || (date == today && after21)
    }

    /** now(ms) 가 Asia/Seoul 기준 21시(오후 9시) 이후인지 */
    fun isAfter21(now: Long): Boolean {
        val t = java.time.Instant.ofEpochMilli(now).atZone(KST).toLocalTime()
        return t.hour >= SETTLE_HOUR
    }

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
     * v2.3: today 의 기록은 after21(21시 이후)일 때만 정산 대상에 넣는다.
     *       (낮 동안 실시간 공유된 오늘 deviceUsage 가 미정산으로 보이지 않게)
     *
     * @param localSettled 이 기기에서 키오스크 결제 완료(onSettled)로 표시된 날짜들
     * @param today        오늘 날짜 (YYYY-MM-DD, Asia/Seoul)
     * @param after21      지금이 21시 이후인지 (SettleLogic.isAfter21)
     */
    fun daysFor(
        usage: List<DeviceUse>,
        kid: String,
        records: List<SettleRec>,
        localSettled: Set<String>,
        freeMin: Int,
        chipPer30: Int,
        round100: Boolean,
        today: String,
        after21: Boolean
    ): List<SettleDay> {
        val byDate = LinkedHashMap<String, HashMap<String, Int>>()
        for (u in usage) {
            if (u.kid != kid || u.date.isBlank()) continue
            if (!isSettleTarget(u.date, today, after21)) continue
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
