package com.songi.parentapp

import java.util.Locale

/**
 * v1.4 시트 `Words` 탭 한 줄 (GET ?action=words 의 words[]).
 *   { id, date, word, pos, pron, meaning, exEn, exKo, forms:{past,ing,pl,deriv}, tip, defEn, dialog, createdAt }
 */
data class RemoteWord(
    val id: String = "",
    val date: String = "",
    val word: String = "",
    val pos: String = "",
    val pron: String = "",
    val meaning: String = "",
    val exEn: String = "",
    val exKo: String = "",
    val past: String = "",
    val ing: String = "",
    val pl: String = "",
    val deriv: String = "",
    val tip: String = "",
    val defEn: String = "",
    val dialog: String = "",
    val createdAt: String = ""
)

/**
 * v1.4 단어장 병합·관리 순수 로직 (Android 의존 없음 — JVM 단위 테스트 대상).
 *
 *  - 기본 28단어(assets/words28.json → WordEntry)는 fallback 으로 그대로 두고,
 *    시트 `Words` 의 원격 단어를 word 소문자 기준으로 병합한다 (원격 우선, 빈 칸은 기본값 유지).
 *  - 원격에만 있는 새 단어는 목록 뒤에 더해져 **시험지 PDF 대상**에 바로 들어간다.
 *  - 부모님 앱에서 `+ 단어 추가` → 원격 목록에 Optimistic 으로 즉시 반영(upsertRemote) 후 saveWord 전송.
 */
object WordsLogic {

    private val ESCAPES = listOf("%" to "%25", "|" to "%7C", "~" to "%7E", "^" to "%5E", "\n" to "%0A", "\r" to "%0D")

    fun key(word: String): String = word.trim().lowercase(Locale.ROOT)

    /** 기본 28단어(WordEntry) + 원격 Words 병합 → 시험지·단어장 대상 목록 */
    fun merge(asset: List<WordEntry>, remote: List<RemoteWord>): List<WordEntry> {
        val rmap = LinkedHashMap<String, RemoteWord>()
        for (r in remote) {
            val k = key(r.word)
            if (k.isEmpty()) continue
            if (!rmap.containsKey(k)) rmap[k] = r
        }
        val used = HashSet<String>()
        val out = ArrayList<WordEntry>()
        for (a in asset) {
            val k = key(a.word)
            val r = rmap[k]
            if (r == null) {
                out.add(a)
            } else {
                used.add(k)
                out.add(overrideEntry(a, r))
            }
        }
        for (r in remote) {
            val k = key(r.word)
            if (k.isEmpty() || used.contains(k)) continue
            used.add(k)
            out.add(fromRemote(r))
        }
        return out
    }

    /** 원격 값이 비어 있지 않은 칸만 기본 단어 값을 덮어쓴다 */
    fun overrideEntry(a: WordEntry, r: RemoteWord): WordEntry = a.copy(
        word = r.word.trim().ifBlank { a.word },
        date = r.date.trim().ifBlank { a.date },
        pos = r.pos.ifBlank { a.pos },
        mean = r.meaning.ifBlank { a.mean },
        pron = r.pron.ifBlank { a.pron },
        past = r.past.ifBlank { a.past },
        ing = r.ing.ifBlank { a.ing },
        pl = r.pl.ifBlank { a.pl },
        deriv = r.deriv.ifBlank { a.deriv },
        tip = r.tip.ifBlank { a.tip },
        exEn = r.exEn.ifBlank { a.exEn },
        exKo = r.exKo.ifBlank { a.exKo }
    )

    /** 원격에만 있는 새 단어 → 시험지용 WordEntry (빈 어형 변형은 "—") */
    fun fromRemote(r: RemoteWord): WordEntry = WordEntry(
        word = r.word.trim(),
        date = r.date.trim(),
        pos = r.pos.trim(),
        mean = r.meaning.trim(),
        pron = r.pron.trim(),
        past = r.past.ifBlank { "—" },
        ing = r.ing.ifBlank { "—" },
        pl = r.pl.ifBlank { "—" },
        deriv = r.deriv.ifBlank { "—" },
        tip = r.tip,
        exEn = r.exEn,
        exKo = r.exKo
    )

    /** Optimistic 추가·수정 — 같은 id 또는 같은 word(소문자) 자리를 바꾸고, 없으면 맨 뒤에 더한다 */
    fun upsertRemote(list: List<RemoteWord>, r: RemoteWord): List<RemoteWord> {
        val k = key(r.word)
        val out = ArrayList<RemoteWord>()
        var done = false
        for (w in list) {
            val sameId = r.id.isNotBlank() && w.id == r.id
            val sameWord = k.isNotEmpty() && key(w.word) == k
            if (sameId || sameWord) {
                if (!done) {
                    out.add(r)
                    done = true
                }
            } else out.add(w)
        }
        if (!done) out.add(r)
        return out
    }

    /** 삭제(Optimistic) — id 로 뺀다 (id 가 비어 있으면 word 소문자로) */
    fun deleteRemote(list: List<RemoteWord>, id: String, word: String = ""): List<RemoteWord> {
        val k = key(word)
        return list.filterNot { (id.isNotBlank() && it.id == id) || (id.isBlank() && k.isNotEmpty() && key(it.word) == k) }
    }

    /** 단어가 속한 기간(YYYY-MM-DD)만 유효한지 — 시험지 기간 필터는 wordsInRange 가 그대로 한다 */

    /* ─────────────────────── 캐시 저장/복원 (SharedPreferences 용 문자열) ─────────────────────── */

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

    private fun unescOrdered(s: String): String {
        var out = s
        for ((k, v) in ESCAPES) if (k != "%") out = out.replace(v, k)
        return out.replace("%25", "%")
    }

    /** 원격 단어 목록 → 한 줄에 한 단어 (16칸 '|' 구분) */
    fun encodeRemote(list: List<RemoteWord>): String {
        val sb = StringBuilder()
        for (w in list) {
            if (sb.isNotEmpty()) sb.append('\n')
            val fields = listOf(
                w.id, w.date, w.word, w.pos, w.pron, w.meaning, w.exEn, w.exKo,
                w.past, w.ing, w.pl, w.deriv, w.tip, w.defEn, w.dialog, w.createdAt
            )
            sb.append(fields.joinToString("|") { esc(it) })
        }
        return sb.toString()
    }

    /** 캐시 문자열 → 원격 단어 목록 (깨진 줄은 건너뛴다) */
    fun decodeRemote(raw: String?): List<RemoteWord> {
        val out = ArrayList<RemoteWord>()
        val text = (raw ?: "").trim()
        if (text.isEmpty()) return out
        for (line in text.split('\n')) {
            val f = line.split('|')
            if (f.size < 16) continue
            val r = RemoteWord(
                id = unesc(f[0]), date = unesc(f[1]), word = unesc(f[2]), pos = unesc(f[3]),
                pron = unesc(f[4]), meaning = unesc(f[5]), exEn = unesc(f[6]), exKo = unesc(f[7]),
                past = unesc(f[8]), ing = unesc(f[9]), pl = unesc(f[10]), deriv = unesc(f[11]),
                tip = unesc(f[12]), defEn = unesc(f[13]), dialog = unesc(f[14]), createdAt = unesc(f[15])
            )
            if (r.word.isBlank()) continue
            out.add(r)
        }
        return out
    }
}
