package com.songi.timetracker

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * v2.7 가족 스케줄 Optimistic UI + 재시도 대기열 순수 로직 (Android 의존 없음 — JVM 단위 테스트 대상).
 *
 *  - 추가/수정/삭제를 화면·캐시에 **즉시(0초)** 반영하고, 서버 전송은 백그라운드에서 한다.
 *  - 전송 실패(오프라인 등)는 대기열(PendingOp)에 남겨 다음 진입 · 30초 tick 때 자동 재시도한다.
 *  - 삭제 대기 id 는 `GET ?action=list` 로 다시 받아도 **되살아나지 않게** 걸러 낸다.
 *  - 추가/수정 대기 item 은 서버 목록에 없거나 옛 값이어도 로컬(최신) 값으로 덮는다.
 *  - 새 일정에는 클라이언트 임시 id(예: sch_lq3k9a_x7f2)를 미리 발급한다 — Code.gs v8 이 그대로 채택하므로
 *    재시도해도 같은 행을 갱신한다(중복 생성 0). id 규칙 [A-Za-z0-9_.:-]{4,64}.
 */
object ScheduleSync {

    const val OP_SAVE = "save"
    const val OP_DELETE = "delete"

    /** 아직 서버에 못 보낸 변경 한 건. save 는 item 전체, delete 는 id 만 있으면 된다. */
    data class PendingOp(val op: String, val id: String, val item: ScheduleItem? = null)

    private val ISO_MILLIS: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).withZone(ZoneOffset.UTC)

    private val ID_RE = Regex("^[A-Za-z0-9_.:-]{4,64}$")

    private val ESCAPES = listOf(
        "%" to "%25", "|" to "%7C", "~" to "%7E", "^" to "%5E", "\n" to "%0A", "\r" to "%0D"
    )

    /** 4자리 무작위 문자열 (a-z0-9) — id 끝에 붙인다 */
    fun random4(): String =
        java.util.UUID.randomUUID().toString().lowercase(Locale.ROOT).filter { it in 'a'..'z' || it in '0'..'9' }.padEnd(4, '0').take(4)

    /** 클라이언트가 미리 만드는 임시 id — 예: sch_lq3k9a_x7f2 (서버 normScheduleId_ 규칙 통과) */
    fun newClientId(nowMs: Long = System.currentTimeMillis(), rand: String = random4()): String {
        val r = rand.lowercase(Locale.ROOT).filter { it in 'a'..'z' || it in '0'..'9' }.padEnd(4, '0').take(4)
        return "sch_" + nowMs.toString(36) + "_" + r
    }

    /** 서버가 그대로 받아들이는 스케줄 id 인지 (Code.gs normScheduleId_ 와 같은 규칙) */
    fun isValidClientId(id: String): Boolean = ID_RE.matches(id)

    /** 지금 시각 ISO(ms) — 서버 updatedAt 과 같은 모양 (UTC · 소수점 3자리 Z) */
    fun nowIso(nowMs: Long = System.currentTimeMillis()): String = ISO_MILLIS.format(Instant.ofEpochMilli(nowMs))

    /* ─────────────────────── Optimistic 반영 ─────────────────────── */

    /** 추가·수정을 목록에 즉시 반영 */
    fun applySave(list: List<ScheduleItem>, item: ScheduleItem): List<ScheduleItem> = ScheduleLogic.upsert(list, item)

    /** 삭제를 목록에 즉시 반영 */
    fun applyDelete(list: List<ScheduleItem>, id: String): List<ScheduleItem> = ScheduleLogic.remove(list, id)

    /* ─────────────────────── 재시도 대기열 ─────────────────────── */

    /**
     * 대기열에 변경 하나를 더한다.
     *  - delete: 같은 id 의 기존 대기(save 포함)를 모두 지우고 delete 하나만 남긴다 (마지막 의도가 삭제).
     *  - save  : 같은 id 의 기존 대기(delete 포함)를 이 item 으로 교체 — 여러 번 수정해도 마지막 것만 보낸다.
     *  - 새 id   : 맨 뒤에 더한다 (먼저 한 변경부터 순서대로 전송).
     */
    fun enqueue(ops: List<PendingOp>, op: PendingOp): List<PendingOp> {
        val out = ArrayList<PendingOp>()
        if (op.op == OP_DELETE) {
            for (o in ops) if (o.id != op.id) out.add(o)
            out.add(PendingOp(OP_DELETE, op.id, null))
            return out
        }
        var replaced = false
        for (o in ops) {
            if (o.id == op.id) {
                if (!replaced) {
                    out.add(PendingOp(OP_SAVE, op.id, op.item))
                    replaced = true
                }
            } else {
                out.add(o)
            }
        }
        if (!replaced) out.add(PendingOp(OP_SAVE, op.id, op.item))
        return out
    }

    /**
     * 처리 끝난 대기 하나를 뺀다 — op·id·item 이 전부 같은 항목 하나만.
     * (전송하는 동안 같은 id 로 새 수정이 들어와 item 이 바뀌었으면 그 새 대기는 남긴다)
     */
    fun dequeue(ops: List<PendingOp>, done: PendingOp): List<PendingOp> {
        val out = ArrayList<PendingOp>(ops)
        val i = out.indexOfFirst { it.op == done.op && it.id == done.id && (done.op != OP_SAVE || it.item == done.item) }
        if (i >= 0) out.removeAt(i)
        return out
    }

    /** 지금 삭제 대기 중인 id — list 재조회 때 서버에 남아 있어도 되살리지 않는다 */
    fun pendingDeleteIds(ops: List<PendingOp>): Set<String> {
        val out = HashSet<String>()
        for (o in ops) if (o.op == OP_DELETE) out.add(o.id)
        return out
    }

    /** 지금 저장 대기 중인 id */
    fun pendingSaveIds(ops: List<PendingOp>): Set<String> {
        val out = HashSet<String>()
        for (o in ops) if (o.op == OP_SAVE) out.add(o.id)
        return out
    }

    fun hasPending(ops: List<PendingOp>): Boolean = ops.isNotEmpty()

    /* ─────────────────────── 서버 목록과 합치기 ─────────────────────── */

    /**
     * GET ?action=list 로 받은 서버 목록에 아직 못 보낸 로컬 변경(대기열)을 겹쳐 돌려준다.
     *  - 삭제 대기 id 는 서버 목록에 남아 있어도 빼서 되살아나지 않게 한다.
     *  - 저장 대기 item 은 서버 목록에 없으면 더하고(새 일정), 있으면 로컬(최신) 값으로 덮는다(수정).
     */
    fun mergeFetched(fetched: List<ScheduleItem>, ops: List<PendingOp>): List<ScheduleItem> {
        val deleted = pendingDeleteIds(ops)
        val out = ArrayList<ScheduleItem>()
        for (s in fetched) if (s.id !in deleted) out.add(s)
        for (op in ops) {
            if (op.op != OP_SAVE) continue
            val item = op.item ?: continue
            if (op.id in deleted) continue
            val i = out.indexOfFirst { it.id == op.id }
            if (i >= 0) out[i] = item else out.add(item)
        }
        return out
    }

    /**
     * save 응답이 왔을 때 — 그 id 에 더 새 대기(전송 중 재수정)가 없으면 서버가 정리해 돌려준 일정으로 바꾼다.
     * (더 새 대기가 남아 있으면 로컬 최신 값을 그대로 둔다)
     */
    fun applyServerSaved(list: List<ScheduleItem>, saved: ScheduleItem, ops: List<PendingOp>): List<ScheduleItem> {
        if (ops.any { it.id == saved.id }) return list
        if (list.none { it.id == saved.id }) return list
        return ScheduleLogic.upsert(list, saved)
    }

    /* ─────────────────────── 대기열 저장/복원 (SharedPreferences 용 문자열) ─────────────────────── */

    private fun esc(s: String?): String {
        var out = s ?: ""
        for ((k, v) in ESCAPES) out = out.replace(k, v)
        return out
    }

    private fun unesc(s: String): String {
        var out = s
        for ((k, v) in ESCAPES) out = out.replace(v, k)
        return out
    }

    /**
     * 대기열 → 문자열 (한 줄에 한 건).
     *   save   : save|id|date|time|endDate|title|who|memo|color|createdBy|updatedAt
     *   delete : delete|id
     */
    fun encodeOps(ops: List<PendingOp>): String {
        val sb = StringBuilder()
        for (op in ops) {
            if (sb.isNotEmpty()) sb.append('\n')
            if (op.op == OP_DELETE) {
                sb.append(OP_DELETE).append('|').append(esc(op.id))
            } else {
                val it = op.item
                if (it == null) {
                    sb.append(OP_DELETE).append('|').append(esc(op.id))
                } else {
                    val fields = listOf(
                        OP_SAVE, op.id, it.date, it.time, it.endDate, it.title, it.who,
                        it.memo, it.color, it.createdBy, it.updatedAt
                    )
                    sb.append(fields.joinToString("|") { esc(it) })
                }
            }
        }
        return sb.toString()
    }

    /** 저장된 문자열 → 대기열 (깨진 줄은 건너뛴다) */
    fun decodeOps(raw: String?): List<PendingOp> {
        val out = ArrayList<PendingOp>()
        val text = (raw ?: "").trim()
        if (text.isEmpty()) return out
        for (line in text.split('\n')) {
            val f = line.split('|')
            if (f.isEmpty()) continue
            val op = unesc(f[0])
            if (op == OP_DELETE) {
                if (f.size < 2) continue
                val id = unesc(f[1]).trim()
                if (id.isNotEmpty()) out.add(PendingOp(OP_DELETE, id, null))
            } else if (op == OP_SAVE) {
                if (f.size < 11) continue
                val id = unesc(f[1]).trim()
                val title = unesc(f[5]).trim()
                if (id.isEmpty() || title.isEmpty()) continue
                out.add(
                    PendingOp(
                        OP_SAVE, id,
                        ScheduleItem(
                            id = id,
                            date = unesc(f[2]).trim(),
                            time = unesc(f[3]).trim(),
                            endDate = unesc(f[4]).trim(),
                            title = title,
                            who = unesc(f[6]).trim().ifEmpty { ScheduleLogic.WHO_FAMILY },
                            memo = unesc(f[7]),
                            color = unesc(f[8]).trim().ifEmpty { ScheduleLogic.DEFAULT_COLOR },
                            createdBy = unesc(f[9]).trim(),
                            updatedAt = unesc(f[10]).trim()
                        )
                    )
                )
            }
        }
        return out
    }
}
