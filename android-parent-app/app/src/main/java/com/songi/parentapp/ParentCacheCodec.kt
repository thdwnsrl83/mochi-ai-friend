package com.songi.parentapp

/**
 * v1.4 로컬 캐시(SharedPreferences) 직렬화 순수 코덱 (Android 의존 없음 — JVM 단위 테스트 대상).
 *
 * 앱을 다시 열거나 탭을 옮길 때 마지막으로 받은 데이터(VacationData · KioskData · LocationData)를
 * 0초에 먼저 보여 주기 위해 문자열로 저장한다. 형식:
 *  - 한 줄에 한 레코드, 칸은 '|' 구분
 *  - 값 안의 %, |, ~, ^, CR, LF 는 %XX 로 이스케이프 (중첩 목록은 ^ 와 ~ 를 칸 구분자로 두 번 이스케이프)
 *  - 첫 줄은 매직 "PCACHE1"
 */
object ParentCacheCodec {

    private const val MAGIC = "PCACHE1"

    data class Snapshot(val vacation: VacationData?, val kiosk: KioskData?)

    /* ─────────────────────── 이스케이프 ─────────────────────── */

    private fun esc(s: String?): String {
        var out = s ?: ""
        out = out.replace("%", "%25").replace("|", "%7C").replace("~", "%7E").replace("^", "%5E")
        out = out.replace("\n", "%0A").replace("\r", "%0D")
        return out
    }

    /** %25 는 마지막에 — 두 번 이스케이프된 값(%257C)을 한 번만 풀기 위해 */
    private fun unesc(s: String): String {
        var out = s
        out = out.replace("%0A", "\n").replace("%0D", "\r")
        out = out.replace("%7C", "|").replace("%7E", "~").replace("%5E", "^")
        out = out.replace("%25", "%")
        return out
    }

    private fun line(vararg fields: String): String = fields.joinToString("|") { esc(it) }

    private fun splitLine(l: String): List<String> = l.split('|').map { unesc(it) }

    private fun joinNested(items: List<List<String>>): String =
        items.joinToString("^") { item -> item.joinToString("~") { esc(it) } }

    private fun parseNested(s: String): List<List<String>> {
        if (s.isEmpty()) return emptyList()
        return s.split('^').map { item -> item.split('~').map { unesc(it) } }
    }

    /* ─────────────────────── VacationData ─────────────────────── */

    private fun encodeVacation(v: VacationData): List<String> {
        val lines = ArrayList<String>()
        lines.add(line("VAC", v.serverTime))
        lines.add(line("CFG", v.config.freeMin.toString(), v.config.chipPer30.toString(), v.config.payoutMode))
        for (r in v.records) {
            lines.add(
                line(
                    "REC", r.date, r.kid, r.minutes.toString(), r.overMin.toString(), r.exactChips.toString(),
                    r.payoutChips.toString(), r.paid.toString(), r.confirmed.toString(), r.updatedAt,
                    r.kioskPaid.toString(), r.shortage.toString(), r.kioskAt, r.autoZeroPaid.toString()
                )
            )
        }
        for (d in v.deviceUsage) {
            lines.add(
                line(
                    "DEV", d.date, d.kid, d.device, d.minutes.toString(), d.updatedAt,
                    joinNested(d.apps.map { listOf(it.app, it.sec.toString(), it.inst.toString(), it.del.toString()) }),
                    joinNested(d.timeline.map { listOf(it.s, it.e, it.app, it.sec.toString(), it.k) })
                )
            )
        }
        for (a in v.allowances) {
            lines.add(
                line("ALLOW", a.id, a.kid, a.type, a.amount.toString(), a.date, a.category, a.memo, a.createdAt)
            )
        }
        for (s in v.studyLogs) {
            lines.add(
                line("STUDY", s.date, s.kid, s.seconds.toString(), s.chips.toString(), s.settled.toString(), s.updatedAt)
            )
        }
        for (p in v.pcUsage) {
            lines.add(
                line(
                    "PCU", p.id, p.date, p.pc, p.kid, p.event, p.minutes.toString(), p.usedSec.toString(),
                    p.remainSec.toString(), p.remainingMinutes.toString(), p.status, p.updatedAt
                )
            )
        }
        for (s in v.schedules) {
            lines.add(
                line("SCH", s.id, s.date, s.time, s.endDate, s.title, s.who, s.memo, s.color, s.createdBy, s.updatedAt)
            )
        }
        return lines
    }

    /* ─────────────────────── KioskData ─────────────────────── */

    private fun encodeKiosk(k: KioskData): List<String> {
        val lines = ArrayList<String>()
        lines.add("KIOSK")
        for (r in k.records) {
            val change = r.change.entries.sortedBy { it.key }.joinToString(",") { "${it.key}:${it.value}" }
            lines.add(
                line(
                    "KREC", r.id, r.date, r.time, r.ts.toString(), r.who,
                    r.minutes.joinToString(","), r.ptChips.toString(),
                    joinNested(r.snacks.map { listOf(it.label, it.chips.toString()) }),
                    r.chips.joinToString(","), change,
                    r.needed.toString(), r.paid.toString(), r.changeChips.toString(), r.changeBreakdown,
                    r.photoId, r.photoUrl, r.updatedAt, r.settleDate
                )
            )
        }
        for (s in k.snacks) {
            lines.add(line("KSNACK", s.code, s.name, s.origPrice.toString(), s.chipPrice.toString(), s.updatedAt))
        }
        return lines
    }

    /* ─────────────────────── 스냅샷 encode / decode ─────────────────────── */

    fun encodeSnapshot(vacation: VacationData?, kiosk: KioskData?): String {
        val lines = ArrayList<String>()
        lines.add(MAGIC)
        if (vacation != null) lines.addAll(encodeVacation(vacation))
        if (kiosk != null) lines.addAll(encodeKiosk(kiosk))
        return lines.joinToString("\n")
    }

    /** 실패(형식 깨짐·빈 값) → null */
    fun decodeSnapshot(raw: String?): Snapshot? {
        val text = (raw ?: "").trim()
        if (text.isEmpty()) return null
        val lines = text.split('\n')
        if (lines.firstOrNull()?.trim() != MAGIC) return null
        try {
            var hasVac = false
            var serverTime = ""
            var config = VacationConfig(180, 500, "round100")
            val records = ArrayList<SettleRec>()
            val deviceUsage = ArrayList<DeviceUse>()
            val allowances = ArrayList<AllowanceRec>()
            val studyLogs = ArrayList<StudyLogRec>()
            val pcUsage = ArrayList<PcUsageRec>()
            val schedules = ArrayList<ScheduleRec>()
            var hasKiosk = false
            val kRecords = ArrayList<ChipRecord>()
            val kSnacks = ArrayList<SnackMenu>()

            for (i in 1 until lines.size) {
                val ln = lines[i]
                if (ln.isEmpty()) continue
                val f = splitLine(ln)
                when (f[0]) {
                    "VAC" -> {
                        hasVac = true
                        serverTime = f.getOrElse(1) { "" }
                    }
                    "CFG" -> config = VacationConfig(
                        freeMin = f.getOrElse(1) { "180" }.toIntOrNull() ?: 180,
                        chipPer30 = f.getOrElse(2) { "500" }.toIntOrNull() ?: 500,
                        payoutMode = f.getOrElse(3) { "round100" }.ifBlank { "round100" }
                    )
                    "REC" -> records.add(
                        SettleRec(
                            date = f[1], kid = f[2], minutes = f[3].toIntOrNull() ?: 0, overMin = f[4].toIntOrNull() ?: 0,
                            exactChips = f[5].toIntOrNull() ?: 0, payoutChips = f[6].toIntOrNull() ?: 0,
                            paid = f[7].toBoolean(), confirmed = f[8].toBoolean(), updatedAt = f.getOrElse(9) { "" },
                            kioskPaid = f.getOrElse(10) { "0" }.toIntOrNull() ?: 0,
                            shortage = f.getOrElse(11) { "0" }.toIntOrNull() ?: 0,
                            kioskAt = f.getOrElse(12) { "" },
                            autoZeroPaid = f.getOrElse(13) { "false" }.toBoolean()
                        )
                    )
                    "DEV" -> deviceUsage.add(
                        DeviceUse(
                            date = f[1], kid = f[2], device = f[3], minutes = f[4].toIntOrNull() ?: 0,
                            updatedAt = f.getOrElse(5) { "" },
                            apps = parseNested(f.getOrElse(6) { "" }).mapNotNull { a ->
                                if (a.size < 4) null else AppUsageRec(a[0], a[1].toIntOrNull() ?: 0, a[2].toBoolean(), a[3].toBoolean())
                            },
                            timeline = parseNested(f.getOrElse(7) { "" }).mapNotNull { t ->
                                if (t.size < 4) null else TimelineRec(
                                    t[0], t[1], t[2], t[3].toIntOrNull() ?: 0,
                                    k = if (t.size >= 5 && (t[4] == "install" || t[4] == "uninstall")) t[4] else "use"
                                )
                            }
                        )
                    )
                    "ALLOW" -> allowances.add(
                        AllowanceRec(
                            id = f[1], kid = f[2], type = f[3], amount = f[4].toIntOrNull() ?: 0, date = f[5],
                            category = f[6], memo = f.getOrElse(7) { "" }, createdAt = f.getOrElse(8) { "" }
                        )
                    )
                    "STUDY" -> studyLogs.add(
                        StudyLogRec(
                            date = f[1], kid = f[2], seconds = f[3].toIntOrNull() ?: 0, chips = f[4].toIntOrNull() ?: 0,
                            settled = f[5].toBoolean(), updatedAt = f.getOrElse(6) { "" }
                        )
                    )
                    "PCU" -> pcUsage.add(
                        PcUsageRec(
                            id = f[1], date = f[2], pc = f[3], kid = f.getOrElse(4) { "" }, event = f.getOrElse(5) { "" },
                            minutes = f.getOrElse(6) { "0" }.toIntOrNull() ?: 0, usedSec = f.getOrElse(7) { "0" }.toIntOrNull() ?: 0,
                            remainSec = f.getOrElse(8) { "0" }.toIntOrNull() ?: 0, remainingMinutes = f.getOrElse(9) { "0" }.toIntOrNull() ?: 0,
                            status = f.getOrElse(10) { "" }, updatedAt = f.getOrElse(11) { "" }
                        )
                    )
                    "SCH" -> schedules.add(
                        ScheduleRec(
                            id = f[1], date = f[2], time = f.getOrElse(3) { "" }, endDate = f.getOrElse(4) { "" },
                            title = f[5], who = f.getOrElse(6) { "가족전체" }, memo = f.getOrElse(7) { "" },
                            color = f.getOrElse(8) { "#16A34A" }, createdBy = f.getOrElse(9) { "" }, updatedAt = f.getOrElse(10) { "" }
                        )
                    )
                    "KIOSK" -> hasKiosk = true
                    "KREC" -> {
                        val minutes = parseIntList(f.getOrElse(6) { "" })
                        val chips = parseIntList(f.getOrElse(9) { "" })
                        val change = HashMap<Int, Int>()
                        for (part in f.getOrElse(10) { "" }.split(',')) {
                            val kv = part.split(':')
                            if (kv.size == 2) {
                                val k = kv[0].trim().toIntOrNull() ?: continue
                                val v = kv[1].trim().toIntOrNull() ?: continue
                                if (v > 0) change[k] = v
                            }
                        }
                        kRecords.add(
                            ChipRecord(
                                id = f[1], date = f[2], time = f.getOrElse(3) { "" }, ts = f.getOrElse(4) { "0" }.toLongOrNull() ?: 0L,
                                who = f.getOrElse(5) { "" }, minutes = minutes, ptChips = f.getOrElse(7) { "0" }.toIntOrNull() ?: 0,
                                snacks = parseNested(f.getOrElse(8) { "" }).mapNotNull { s ->
                                    if (s.size < 2) null else SnackItem(s[0], s[1].toIntOrNull() ?: 0)
                                },
                                chips = chips, change = change,
                                needed = f.getOrElse(11) { "0" }.toIntOrNull() ?: 0, paid = f.getOrElse(12) { "0" }.toIntOrNull() ?: 0,
                                changeChips = f.getOrElse(13) { "0" }.toIntOrNull() ?: 0, changeBreakdown = f.getOrElse(14) { "" },
                                photoId = f.getOrElse(15) { "" }, photoUrl = f.getOrElse(16) { "" }, updatedAt = f.getOrElse(17) { "" },
                                settleDate = f.getOrElse(18) { "" }
                            )
                        )
                    }
                    "KSNACK" -> kSnacks.add(
                        SnackMenu(
                            code = f[1], name = f[2], origPrice = f[3].toIntOrNull() ?: 0,
                            chipPrice = f[4].toIntOrNull() ?: 0, updatedAt = f.getOrElse(5) { "" }
                        )
                    )
                }
            }
            val vac = if (hasVac) VacationData(records, deviceUsage, config, allowances, studyLogs, pcUsage, schedules, serverTime) else null
            val kiosk = if (hasKiosk) KioskData(kRecords, kSnacks) else null
            return Snapshot(vac, kiosk)
        } catch (_: Throwable) {
            return null
        }
    }

    private fun parseIntList(s: String): List<Int> {
        if (s.isEmpty()) return emptyList()
        return s.split(',').mapNotNull { it.trim().toIntOrNull() }
    }

    /* ─────────────────────── LocationData ─────────────────────── */

    fun encodeLocation(d: LocationData): String {
        val lines = ArrayList<String>()
        lines.add(MAGIC)
        lines.add(line("LOC", d.date, d.serverTime))
        for (c in d.current) {
            lines.add(
                line(
                    "LOCC", c.key, c.kid, c.device, c.lat.toString(), c.lng.toString(), c.acc.toString(),
                    c.speed.toString(), c.battery.toString(), c.moving.toString(), c.updatedAt
                )
            )
        }
        for (l in d.log) {
            lines.add(
                line(
                    "LOCL", l.id, l.date, l.time, l.kid, l.device, l.lat.toString(), l.lng.toString(),
                    l.acc.toString(), l.speed.toString(), l.battery.toString(), l.kind, l.createdAt
                )
            )
        }
        return lines.joinToString("\n")
    }

    fun decodeLocation(raw: String?): LocationData? {
        val text = (raw ?: "").trim()
        if (text.isEmpty()) return null
        val lines = text.split('\n')
        if (lines.firstOrNull()?.trim() != MAGIC) return null
        try {
            var hasLoc = false
            var date = ""
            var serverTime = ""
            val current = ArrayList<LocationCurrentRec>()
            val log = ArrayList<LocationLogRec>()
            for (i in 1 until lines.size) {
                val ln = lines[i]
                if (ln.isEmpty()) continue
                val f = splitLine(ln)
                when (f[0]) {
                    "LOC" -> {
                        hasLoc = true
                        date = f.getOrElse(1) { "" }
                        serverTime = f.getOrElse(2) { "" }
                    }
                    "LOCC" -> current.add(
                        LocationCurrentRec(
                            key = f[1], kid = f[2], device = f[3], lat = f[4].toDoubleOrNull() ?: 0.0, lng = f[5].toDoubleOrNull() ?: 0.0,
                            acc = f.getOrElse(6) { "0" }.toDoubleOrNull() ?: 0.0, speed = f.getOrElse(7) { "0" }.toDoubleOrNull() ?: 0.0,
                            battery = f.getOrElse(8) { "-1" }.toIntOrNull() ?: -1, moving = f.getOrElse(9) { "false" }.toBoolean(),
                            updatedAt = f.getOrElse(10) { "" }
                        )
                    )
                    "LOCL" -> log.add(
                        LocationLogRec(
                            id = f[1], date = f[2], time = f.getOrElse(3) { "" }, kid = f[4], device = f.getOrElse(5) { "폰" },
                            lat = f.getOrElse(6) { "0" }.toDoubleOrNull() ?: 0.0, lng = f.getOrElse(7) { "0" }.toDoubleOrNull() ?: 0.0,
                            acc = f.getOrElse(8) { "0" }.toDoubleOrNull() ?: 0.0, speed = f.getOrElse(9) { "0" }.toDoubleOrNull() ?: 0.0,
                            battery = f.getOrElse(10) { "-1" }.toIntOrNull() ?: -1, kind = f.getOrElse(11) { "move" },
                            createdAt = f.getOrElse(12) { "" }
                        )
                    )
                }
            }
            if (!hasLoc) return null
            return LocationData(date, current, log, serverTime)
        } catch (_: Throwable) {
            return null
        }
    }
}
