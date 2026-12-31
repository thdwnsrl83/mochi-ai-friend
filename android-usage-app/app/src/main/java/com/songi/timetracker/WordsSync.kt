package com.songi.timetracker

import java.util.Locale

/**
 * v2.7 영단어 한 개 (단어장 카드 · 퀴즈 공용).
 *  - 기본 28단어는 assets/words28.json (fallback), 추가 단어는 시트 `Words` 탭(GET ?action=words)에서 합친다.
 *  - id · defEn · dialog 는 원격 Words 에서 온 값(없으면 빈 값).
 */
data class Word(
    val word: String,
    val date: String,
    val pos: String,
    val mean: String,
    val pron: String,
    val past: String = "—",
    val ing: String = "—",
    val pl: String = "—",
    val deriv: String = "—",
    val tip: String = "",
    val exEn: String = "",
    val exKo: String = "",
    /** v2.7: 시트 Words 의 id (기본 28단어는 "") */
    val id: String = "",
    /** v2.7: 시트 Words 의 영영풀이 (없으면 quiz_extra.json 값 사용) */
    val defEn: String = "",
    /** v2.7: 시트 Words 의 대화 (없으면 quiz_extra.json 값 사용) */
    val dialog: String = ""
)

/**
 * v2.7 시트 `Words` 탭 한 줄 (GET ?action=words 의 words[]).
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
 * v2.7 원격 단어 병합·캐시 순수 로직 (Android 의존 없음 — JVM 단위 테스트 대상).
 *
 * 규칙
 *  - word 소문자 기준으로 병합한다.
 *  - 같은 단어가 원격에 있으면 **원격 우선** — 원격 값이 비어 있는 칸만 로컬(기본 28단어) 값으로 채운다.
 *  - 원격에만 있는 새 단어는 목록 뒤에 더한다 (앱 재설치 없이 새 단어가 단어장·퀴즈에 바로 추가).
 *  - 원격 목록에 같은 단어가 여러 개면 첫 번째 것을 쓴다.
 */
object WordsSync {

    private val ESCAPES = mapOf(
        "%" to "%25", "|" to "%7C", "~" to "%7E", "^" to "%5E", "\n" to "%0A", "\r" to "%0D"
    )

    fun key(word: String): String = word.trim().lowercase(Locale.ROOT)

    /** 로컬(기본 28단어) + 원격 Words 병합 — word 소문자 기준 원격 우선, 새 단어는 뒤에 추가 */
    fun merge(local: List<Word>, remote: List<RemoteWord>): List<Word> {
        val rmap = LinkedHashMap<String, RemoteWord>()
        for (r in remote) {
            val k = key(r.word)
            if (k.isEmpty()) continue
            if (!rmap.containsKey(k)) rmap[k] = r
        }
        val used = HashSet<String>()
        val out = ArrayList<Word>()
        for (l in local) {
            val k = key(l.word)
            val r = rmap[k]
            if (r == null) {
                out.add(l)
            } else {
                used.add(k)
                out.add(overrideWord(l, r))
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

    /** 원격 값이 비어 있지 않은 칸만 로컬 값을 덮어쓴다 (원격 우선, 빈 칸은 fallback 유지) */
    fun overrideWord(l: Word, r: RemoteWord): Word = l.copy(
        word = r.word.trim().ifBlank { l.word },
        date = r.date.trim().ifBlank { l.date },
        pos = r.pos.ifBlank { l.pos },
        mean = r.meaning.ifBlank { l.mean },
        pron = r.pron.ifBlank { l.pron },
        past = r.past.ifBlank { l.past },
        ing = r.ing.ifBlank { l.ing },
        pl = r.pl.ifBlank { l.pl },
        deriv = r.deriv.ifBlank { l.deriv },
        tip = r.tip.ifBlank { l.tip },
        exEn = r.exEn.ifBlank { l.exEn },
        exKo = r.exKo.ifBlank { l.exKo },
        id = r.id.ifBlank { l.id },
        defEn = r.defEn.ifBlank { l.defEn },
        dialog = r.dialog.ifBlank { l.dialog }
    )

    /** 원격에만 있는 새 단어 → 단어장 항목 (빈 어형 변형은 "—") */
    fun fromRemote(r: RemoteWord): Word = Word(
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
        exKo = r.exKo,
        id = r.id,
        defEn = r.defEn,
        dialog = r.dialog
    )

    /* ─────────────────────── 원격 단어 캐시 저장/복원 (SharedPreferences 용 문자열) ─────────────────────── */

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
     * 원격 단어 목록 → 한 줄에 한 단어: 16칸을 '|' 로 구분.
     * (id|date|word|pos|pron|meaning|exEn|exKo|past|ing|pl|deriv|tip|defEn|dialog|createdAt)
     */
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
