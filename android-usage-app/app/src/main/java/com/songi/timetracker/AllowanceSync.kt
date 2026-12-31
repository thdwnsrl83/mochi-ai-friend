package com.songi.timetracker

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * v2.4 용돈기입장 실시간 시트 동기화 순수 로직 (Android 의존 없음 — JVM 단위 테스트 대상).
 *
 * 규칙
 *  - 화면에는 **내 이름(Prefs.kid) 것만** — 시트 `Allowance` 탭에서 kid 가 나와 같은 행만 쓴다.
 *  - 로컬 항목은 하나도 잃지 않는다: 시트에 없는 로컬 항목은 업로드 대기(save)로 등록해 upsert 한다.
 *  - 시트에만 있는 항목(부모님 앱에서 넣은 것 등)은 로컬로 합쳐 보여 준다 (합집합).
 *  - 같은 id 는 로컬 값을 유지한다 — 방금 이 기기에서 고친 내용을 시트가 덮지 않게.
 *  - 삭제는 delete 대기(op="delete")로 남겨 시트에서 지워질 때까지 같은 id 를 되살리지 않는다.
 */
object AllowanceSync {

    const val OP_SAVE = "save"
    const val OP_DELETE = "delete"
    const val DEFAULT_CATEGORY = "기타"

    private val KST: ZoneId = ZoneId.of("Asia/Seoul")

    /** 시트 allowances[] 에서 내 이름(kid) 행만 */
    fun mine(remote: List<RemoteAllowance>, kid: String): List<RemoteAllowance> {
        val k = kid.trim()
        if (k.isEmpty()) return emptyList()
        return remote.filter { it.kid.trim() == k && it.id.trim().isNotEmpty() && it.date.trim().isNotEmpty() }
    }

    /** 시트 한 줄 → 로컬 항목 */
    fun toLocal(r: RemoteAllowance): AllowanceEntry {
        return AllowanceEntry(
            id = r.id.trim(),
            date = r.date.trim(),
            isIncome = r.isIncome,
            amount = Math.max(0, r.amount),
            memo = r.memo.trim(),
            category = r.category.trim().ifEmpty { DEFAULT_CATEGORY },
            createdAt = parseIsoMillis(r.createdAt)
        )
    }

    /**
     * 로컬 + 시트 병합 (합집합).
     *  - 로컬에 이미 있는 id 는 로컬 값 그대로 (건드리지 않는다)
     *  - 시트에만 있는 id 중 삭제 대기(pendingDeletes)가 아닌 것만 로컬에 더한다
     */
    fun merge(
        local: List<AllowanceEntry>,
        remoteMine: List<RemoteAllowance>,
        pendingDeletes: Set<String> = emptySet()
    ): List<AllowanceEntry> {
        val out = ArrayList<AllowanceEntry>(local)
        val ids = HashSet<String>()
        for (e in local) ids.add(e.id)
        for (r in remoteMine) {
            val id = r.id.trim()
            if (id.isEmpty() || r.date.trim().isEmpty()) continue
            if (ids.contains(id) || pendingDeletes.contains(id)) continue
            out.add(toLocal(r))
            ids.add(id)
        }
        return out
    }

    /**
     * 시트에 아직 없는 로컬 항목 → saveAllowance 로 올려야 할 것들.
     * (최초 1회 기존 로컬 내역 안전 업로드 · 오프라인에서 적은 내역 복구)
     */
    fun pendingUploads(
        local: List<AllowanceEntry>,
        remoteMine: List<RemoteAllowance>,
        pendingDeletes: Set<String> = emptySet()
    ): List<AllowanceEntry> {
        val remoteIds = HashSet<String>()
        for (r in remoteMine) remoteIds.add(r.id.trim())
        return local.filter { it.id !in remoteIds && it.id !in pendingDeletes }
    }

    /** 대기 목록에 변경 하나 추가 — 같은 id 는 규칙에 맞게 합친다 (save 는 한 번만, delete 는 항상 마지막) */
    fun enqueue(ops: List<PendingOp>, op: PendingOp): List<PendingOp> {
        val out = ArrayList(ops)
        if (op.op == OP_DELETE) {
            out.removeAll { it.id == op.id }
            out.add(PendingOp(OP_DELETE, op.id))
            return out
        }
        val idx = out.indexOfFirst { it.id == op.id }
        if (idx >= 0) {
            if (out[idx].op == OP_SAVE) return out       // 이미 save 대기 중
            out[idx] = PendingOp(OP_SAVE, op.id)          // delete 대기였다면 save 로
            return out
        }
        out.add(PendingOp(OP_SAVE, op.id))
        return out
    }

    /** 처리 끝난 대기 하나를 뺀다 */
    fun dequeue(ops: List<PendingOp>, done: PendingOp): List<PendingOp> {
        val out = ArrayList(ops)
        val i = out.indexOfFirst { it.op == done.op && it.id == done.id }
        if (i >= 0) out.removeAt(i)
        return out
    }

    /** 지금 삭제 대기 중인 id 들 — 시트에서 같은 id 가 보여도 되살리지 않는다 */
    fun pendingDeleteIds(ops: List<PendingOp>): Set<String> {
        val out = HashSet<String>()
        for (o in ops) if (o.op == OP_DELETE) out.add(o.id)
        return out
    }

    /** 아직 시트에 반영해야 할 변경이 남아 있는지 */
    fun hasPending(ops: List<PendingOp>): Boolean = ops.isNotEmpty()

    /* ─────────────────────── ISO 시각 (시트 createdAt ↔ 로컬 ms) ─────────────────────── */

    /** 로컬 ms → ISO 문자열 (0 이하면 빈 값 — 시트가 현재 시각으로 채운다) */
    fun toIso(ms: Long): String {
        if (ms <= 0L) return ""
        return try {
            Instant.ofEpochMilli(ms).toString()
        } catch (_: Throwable) {
            ""
        }
    }

    /** 시트 createdAt(ISO · OffsetDateTime · "YYYY-MM-DD HH:mm" · ms 숫자) → ms (해석 불가 → 0) */
    fun parseIsoMillis(raw: String?): Long {
        val t = (raw ?: "").trim()
        if (t.isEmpty()) return 0L
        if (t.all { it.isDigit() }) {
            val n = t.toLongOrNull() ?: return 0L
            return if (n > 0L) n else 0L
        }
        try {
            return Instant.parse(t).toEpochMilli()
        } catch (_: Throwable) {
        }
        try {
            return OffsetDateTime.parse(t).toInstant().toEpochMilli()
        } catch (_: Throwable) {
        }
        for (p in listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm")) {
            try {
                val ldt = LocalDateTime.parse(t, DateTimeFormatter.ofPattern(p))
                return ldt.atZone(KST).toInstant().toEpochMilli()
            } catch (_: Throwable) {
            }
        }
        try {
            return LocalDate.parse(t.take(10)).atStartOfDay(KST).toInstant().toEpochMilli()
        } catch (_: Throwable) {
        }
        return 0L
    }
}
