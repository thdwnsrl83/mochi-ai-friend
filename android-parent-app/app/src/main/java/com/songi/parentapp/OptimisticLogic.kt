package com.songi.parentapp

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * v1.4 Optimistic UI 순수 로직 (Android 의존 없음 — JVM 단위 테스트 대상).
 *
 *  - 추가·수정·삭제를 누른 순간 메모리 상태(vac · kiosk)에 0초 반영한다.
 *  - 실패하면 호출한 쪽이 이전 스냅샷(prevVac · prevKiosk)으로 되돌리면 그대로 복구된다 (data class 불변 복사).
 *  - 클라이언트 임시 id 는 Code.gs v8 의 저장 규칙과 같은 모양이라 서버가 그대로 채택한다(재시도 중복 0).
 */
object OptimisticLogic {

    private val ISO_MILLIS: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).withZone(ZoneOffset.UTC)

    private val ID_RE = Regex("^[A-Za-z0-9_.:-]{4,64}$")

    fun random4(): String =
        java.util.UUID.randomUUID().toString().lowercase(Locale.ROOT).filter { it in 'a'..'z' || it in '0'..'9' }.padEnd(4, '0').take(4)

    /** 클라이언트 임시 id — 예: a<base36>_<rand4> · p… · w… · sch_… (서버 규칙 [A-Za-z0-9_.:-]{4,64} 통과) */
    fun newClientId(prefix: String, nowMs: Long = System.currentTimeMillis(), rand: String = random4()): String {
        val r = rand.lowercase(Locale.ROOT).filter { it in 'a'..'z' || it in '0'..'9' }.padEnd(4, '0').take(4)
        return prefix + nowMs.toString(36) + "_" + r
    }

    fun isValidClientId(id: String): Boolean = ID_RE.matches(id)

    /** 지금 시각 ISO(ms) — 서버 updatedAt 과 같은 모양 (UTC · 소수점 3자리 Z) */
    fun nowIso(nowMs: Long = System.currentTimeMillis()): String = ISO_MILLIS.format(Instant.ofEpochMilli(nowMs))

    /* ─────────────────────── 1탭: 핸드폰 사용시간 (DeviceUsage · Records) ─────────────────────── */

    /** (date, kid, device) 한 줄을 바꾸거나 없으면 더한다 */
    fun upsertDevice(v: VacationData, row: DeviceUse): VacationData {
        val out = ArrayList<DeviceUse>()
        var done = false
        for (d in v.deviceUsage) {
            if (d.date == row.date && d.kid == row.kid && d.device == row.device) {
                if (!done) {
                    out.add(row)
                    done = true
                }
            } else out.add(d)
        }
        if (!done) out.add(row)
        return v.copy(deviceUsage = out)
    }

    fun deleteDevice(v: VacationData, date: String, kid: String, device: String): VacationData =
        v.copy(deviceUsage = v.deviceUsage.filterNot { it.date == date && it.kid == kid && it.device == device })

    /** (date, kid) 정산표 한 줄을 바꾸거나 없으면 더한다 */
    fun upsertRecord(v: VacationData, rec: SettleRec): VacationData {
        val out = ArrayList<SettleRec>()
        var done = false
        for (r in v.records) {
            if (r.date == rec.date && r.kid == rec.kid) {
                if (!done) {
                    out.add(rec)
                    done = true
                }
            } else out.add(r)
        }
        if (!done) out.add(rec)
        return v.copy(records = out)
    }

    fun deleteRecord(v: VacationData, date: String, kid: String): VacationData =
        v.copy(records = v.records.filterNot { it.date == date && it.kid == kid })

    /* ─────────────────────── 4탭: 용돈기입장 (Allowance) ─────────────────────── */

    fun upsertAllowance(v: VacationData, rec: AllowanceRec): VacationData {
        val out = ArrayList<AllowanceRec>()
        var done = false
        for (a in v.allowances) {
            if (a.id == rec.id) {
                if (!done) {
                    out.add(rec)
                    done = true
                }
            } else out.add(a)
        }
        if (!done) out.add(rec)
        return v.copy(allowances = out)
    }

    fun deleteAllowance(v: VacationData, id: String): VacationData =
        v.copy(allowances = v.allowances.filterNot { it.id == id })

    /* ─────────────────────── 5탭: 영단어 공부 (StudyLog) ─────────────────────── */

    /** (date, kid) 1행 upsert — 서버 saveStudyLog 와 같은 규칙 */
    fun upsertStudyLog(v: VacationData, rec: StudyLogRec): VacationData {
        val out = ArrayList<StudyLogRec>()
        var done = false
        for (s in v.studyLogs) {
            if (s.date == rec.date && s.kid == rec.kid) {
                if (!done) {
                    out.add(rec)
                    done = true
                }
            } else out.add(s)
        }
        if (!done) out.add(rec)
        return v.copy(studyLogs = out)
    }

    fun deleteStudyLog(v: VacationData, date: String, kid: String): VacationData =
        v.copy(studyLogs = v.studyLogs.filterNot { it.date == date && it.kid == kid })

    /* ─────────────────────── 2탭: PC 사용시간 (PCUsage) ─────────────────────── */

    fun upsertPcUsage(v: VacationData, rec: PcUsageRec): VacationData {
        val out = ArrayList<PcUsageRec>()
        var done = false
        for (p in v.pcUsage) {
            if (p.id == rec.id) {
                if (!done) {
                    out.add(rec)
                    done = true
                }
            } else out.add(p)
        }
        if (!done) out.add(rec)
        return v.copy(pcUsage = out)
    }

    fun deletePcUsage(v: VacationData, ids: Set<String>): VacationData =
        v.copy(pcUsage = v.pcUsage.filterNot { it.id in ids })

    /* ─────────────────────── 6탭: 가족 스케줄 (FamilySchedule) ─────────────────────── */

    fun upsertSchedule(v: VacationData, rec: ScheduleRec): VacationData {
        val out = ArrayList<ScheduleRec>()
        var done = false
        for (s in v.schedules) {
            if (s.id == rec.id) {
                if (!done) {
                    out.add(rec)
                    done = true
                }
            } else out.add(s)
        }
        if (!done) out.add(rec)
        return v.copy(schedules = out)
    }

    fun deleteSchedule(v: VacationData, id: String): VacationData =
        v.copy(schedules = v.schedules.filterNot { it.id == id })

    /* ─────────────────────── 3탭: 키오스크 장부 (snacks · records) ─────────────────────── */

    /** 바코드/간편번호(code) 기준 — 수정이면 같은 자리 교체, 새 물품이면 맨 뒤 추가 */
    fun upsertSnack(k: KioskData, s: SnackMenu): KioskData {
        val out = ArrayList<SnackMenu>()
        var done = false
        for (m in k.snacks) {
            if (m.code == s.code) {
                if (!done) {
                    out.add(s)
                    done = true
                }
            } else out.add(m)
        }
        if (!done) out.add(s)
        return k.copy(snacks = out)
    }

    fun deleteSnack(k: KioskData, code: String): KioskData =
        k.copy(snacks = k.snacks.filterNot { it.code == code })

    /** 구매 내역 id 기준 교체 (없으면 추가) */
    fun upsertChipRecord(k: KioskData, r: ChipRecord): KioskData {
        val out = ArrayList<ChipRecord>()
        var done = false
        for (c in k.records) {
            if (c.id == r.id) {
                if (!done) {
                    out.add(r)
                    done = true
                }
            } else out.add(c)
        }
        if (!done) out.add(r)
        return k.copy(records = out)
    }

    fun deleteChipRecord(k: KioskData, id: String): KioskData =
        k.copy(records = k.records.filterNot { it.id == id })
}
