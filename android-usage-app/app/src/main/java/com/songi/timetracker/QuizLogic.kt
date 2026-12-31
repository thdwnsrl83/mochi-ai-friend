package com.songi.timetracker

import java.util.Locale
import java.util.Random

/**
 * v2.7 추가 예문 한 세트 — quiz_extra.json 의 extraEx[{en, ko}].
 * 빈칸·문맥 문제는 [기본 exEn] + extraEx 총 3개 중 랜덤 1개를 골라 출제한다.
 */
data class QuizExample(val en: String, val ko: String = "")

/**
 * v2.4 퀴즈용 단어 한 개 — assets/words28.json 의 단어 + assets/quiz_extra.json 의 영영풀이·대화·추가 예문.
 */
data class QuizWord(
    val word: String,
    val pos: String = "",
    val mean: String = "",
    val pron: String = "",
    val past: String = "—",
    val ing: String = "—",
    val pl: String = "—",
    val deriv: String = "—",
    val tip: String = "",
    val exEn: String = "",
    val exKo: String = "",
    val date: String = "",
    val defEn: String = "",
    val dialog: String = "",
    /** v2.7: 추가 예문 2세트 (기본 exEn 과 합쳐 3개 중 랜덤 1개) */
    val extraEx: List<QuizExample> = emptyList()
)

/**
 * 퀴즈 문제 한 개.
 *  - prompt : 문제 본문 (빈칸은 "____")
 *  - sub    : "[한글 뜻] …" / "[한글 해석] …" (주관식 빈칸에만 — 없으면 "")
 *  - hint   : 주관식 빈칸 힌트 "(첫 글자, N글자)" — 선택형은 ""
 *  - options: 선택형 보기 (2지선다 = 2개, 4지선다 = 4개) — **주관식은 항상 빈 목록(보기·단어 목록 없음)**
 *  - answerIndex : 선택형 정답 번호 (주관식은 -1)
 *  - answerText  : 정답 (주관식은 써야 하는 영단어 그대로)
 */
data class QuizQuestion(
    val id: String,
    val type: String,
    val word: String,
    val prompt: String,
    val sub: String,
    val hint: String,
    val options: List<String>,
    val answerIndex: Int,
    val answerText: String,
    val explanation: String,
    val meaning: String
) {
    val isChoice: Boolean get() = options.isNotEmpty()
}

/**
 * v2.4 영단어 퀴즈 생성·채점 순수 로직 (Android 의존 없음 — JVM 단위 테스트 대상).
 *
 * 학년별 난이도 (아이 이름 기준 자동, 설정에서 바꿀 수 있음):
 *  - 이산     → 중3 : 영문 예문 빈칸 + 4지선다 뜻 + 문맥 선택
 *  - 이서     → 중1 : 대화/쉬운 문장 빈칸 + 뜻 맞추기 + 영영풀이
 *  - 이설·이수·이솔 → 초6 : 한글 뜻 보고 영단어 쓰기 + 쉬운 문장 빈칸 + 괄호 2지선다
 *
 * 28단어(words28.json)에서 중복 없이 랜덤 N문제(5 / 10 / 전체) 생성.
 * 주관식 빈칸에는 (첫 글자, 글자 수) 힌트 + [한글 뜻/해석] 만 — 보기(단어 목록)는 제공하지 않는다.
 */
object QuizLogic {

    /* ── 난이도 ── */
    const val LEVEL_AUTO = "auto"
    const val LEVEL_ELEM6 = "elem6"
    const val LEVEL_MID1 = "mid1"
    const val LEVEL_MID3 = "mid3"
    val LEVEL_KEYS = listOf(LEVEL_ELEM6, LEVEL_MID1, LEVEL_MID3)
    val LEVEL_PILL_LABELS = listOf("자동", "초6", "중1", "중3")
    val LEVEL_PILL_VALUES = listOf(LEVEL_AUTO, LEVEL_ELEM6, LEVEL_MID1, LEVEL_MID3)

    /* ── 문제 유형 ── */
    const val T_KO_TO_EN = "KO_TO_EN"             // 한글 뜻 → 영단어 쓰기 (초6)
    const val T_SENTENCE_BLANK = "SENTENCE_BLANK" // 쉬운 문장/예문 빈칸 → 영단어 쓰기 (초6 · 중3)
    const val T_CHOICE2 = "CHOICE2"               // 괄호 2지선다 (초6)
    const val T_DIALOG_BLANK = "DIALOG_BLANK"     // 대화 빈칸 → 영단어 쓰기 (중1)
    const val T_MEANING4 = "MEANING4"             // 4지선다 뜻 (중3 · 중1)
    const val T_CONTEXT4 = "CONTEXT4"             // 문맥 선택 4지선다 (중3)
    const val T_DEF4 = "DEF4"                     // 영영풀이 → 단어 4지선다 (중1)

    val ALL_TYPES = listOf(
        T_KO_TO_EN, T_SENTENCE_BLANK, T_CHOICE2, T_DIALOG_BLANK, T_MEANING4, T_CONTEXT4, T_DEF4
    )

    /* ─────────────────────── 학년 ↔ 난이도 ─────────────────────── */

    /** 아이 이름 → 기본 난이도 (이산 중3 · 이서 중1 · 이설/이수/이솔 초6) */
    fun levelForKid(kid: String?): String = when ((kid ?: "").trim()) {
        "이산" -> LEVEL_MID3
        "이서" -> LEVEL_MID1
        "이설", "이수", "이솔" -> LEVEL_ELEM6
        else -> LEVEL_ELEM6
    }

    /** 설정값("auto" 또는 레벨) + 아이 이름 → 실제 난이도. 'auto'·빈 값·알 수 없는 값이면 이름 기준 자동 */
    fun resolveLevel(setting: String?, kid: String?): String {
        val s = (setting ?: "").trim()
        if (s in LEVEL_KEYS) return s
        return levelForKid(kid)
    }

    fun levelLabel(level: String): String = when (level) {
        LEVEL_MID3 -> "중3"
        LEVEL_MID1 -> "중1"
        else -> "초6"
    }

    fun levelSettingLabel(setting: String?, kid: String?): String {
        val s = (setting ?: "").trim()
        val lv = resolveLevel(s, kid)
        return if (s in LEVEL_KEYS) levelLabel(lv) else "${levelLabel(lv)} (자동)"
    }

    /** 난이도 설명 — 화면 부제 */
    fun levelDescription(level: String): String = when (level) {
        LEVEL_MID3 -> "영문 예문 빈칸 + 4지선다 뜻 + 문맥 선택"
        LEVEL_MID1 -> "대화·쉬운 문장 빈칸 + 뜻 맞추기 + 영영풀이"
        else -> "한글 뜻 보고 영단어 쓰기 + 쉬운 문장 빈칸 + 괄호 2지선다"
    }

    fun levelAutoHint(): String = "자동: 이산→중3 · 이서→중1 · 이설·이수·이솔→초6"

    fun typesFor(level: String): List<String> = when (level) {
        LEVEL_MID3 -> listOf(T_SENTENCE_BLANK, T_MEANING4, T_CONTEXT4)
        LEVEL_MID1 -> listOf(T_DIALOG_BLANK, T_MEANING4, T_DEF4)
        else -> listOf(T_KO_TO_EN, T_SENTENCE_BLANK, T_CHOICE2)
    }

    fun typeInstruction(type: String): String = when (type) {
        T_KO_TO_EN -> "한글 뜻에 맞는 영단어를 쓰세요"
        T_SENTENCE_BLANK -> "빈칸에 알맞은 영단어를 쓰세요"
        T_DIALOG_BLANK -> "대화의 빈칸에 알맞은 영단어를 쓰세요"
        T_CHOICE2 -> "괄호 안에서 알맞은 단어를 고르세요"
        T_MEANING4 -> "영단어의 뜻으로 알맞은 것을 고르세요"
        T_DEF4 -> "영영풀이에 맞는 단어를 고르세요"
        T_CONTEXT4 -> "문맥에 맞는 단어를 고르세요"
        else -> ""
    }

    /* ─────────────────────── 힌트 · 빈칸 ─────────────────────── */

    /** 주관식 빈칸 힌트 "(첫 글자, N글자)" — 예: judge → "(j, 5글자)" */
    fun formatHint(word: String): String {
        val w = word.trim()
        if (w.isEmpty()) return ""
        return "(${w.first().lowercaseChar()}, ${w.length}글자)"
    }

    /**
     * v2.7: 빈칸·문맥 문제에 쓸 예문 후보 — [기본 exEn(있으면)] + extraEx 중 비어 있지 않은 문장.
     * (exEn 이 비어 있는 원격 단어도 extraEx·exEn 중 있는 것만 후보가 된다)
     */
    fun sentenceCandidates(w: QuizWord): List<QuizExample> {
        val out = ArrayList<QuizExample>()
        if (w.exEn.isNotBlank()) out.add(QuizExample(w.exEn, w.exKo))
        for (e in w.extraEx) if (e.en.isNotBlank()) out.add(e)
        return out
    }

    /**
     * v2.7: [exEn] + extraEx 총 3개 중에서 원형 단어가 들어가 빈칸을 만들 수 있는 문장 하나를 랜덤으로 고른다.
     * 후보가 없으면 null (다른 유형으로 넘어감).
     */
    fun pickBlankSentence(w: QuizWord, rnd: Random): QuizExample? {
        val cand = sentenceCandidates(w).filter { blankOut(it.en, w.word) != null }
        if (cand.isEmpty()) return null
        return cand[rnd.nextInt(cand.size)]
    }

    /** 문장에서 word 가 단어로 들어간 첫 자리를 "____" 로 바꾼다 (대소문자 무시 · 단어 경계). 없으면 null */
    fun blankOut(text: String, word: String): String? {
        val w = word.trim()
        if (text.isBlank() || w.isEmpty()) return null
        val re = Regex("(?i)(?<![A-Za-z])" + Regex.escape(w) + "(?![A-Za-z])")
        val m = re.find(text) ?: return null
        return text.substring(0, m.range.first) + "____" + text.substring(m.range.last + 1)
    }

    /* ─────────────────────── 문제 생성 ─────────────────────── */

    /** 전체 단어 수 기준 문제 수 선택지 — [5, 10, 전체] */
    fun countChoices(total: Int): List<Int> {
        if (total <= 0) return emptyList()
        val out = ArrayList<Int>()
        if (total > 5) out.add(5)
        if (total > 10) out.add(10)
        out.add(total)
        return out.distinct().sorted()
    }

    fun countLabel(n: Int, total: Int): String = if (n >= total) "전체" else "${n}문제"

    /** 문제로 만들 수 있는 단어만 (word·mean 이 있어야 함) */
    fun pool(words: List<QuizWord>): List<QuizWord> =
        words.filter { it.word.isNotBlank() && it.mean.isNotBlank() }.map { it.copy(word = it.word.trim(), mean = it.mean.trim()) }

    /**
     * 단어 목록에서 중복 없는 랜덤 N문제를 만든다.
     * @param count 문제 수 (0 이하 또는 단어 수 이상이면 전체)
     * @param seed  같은 seed → 같은 퀴즈 (단위 테스트·'같은 퀴즈 다시' 용도)
     */
    fun generate(words: List<QuizWord>, level: String, count: Int, seed: Long = System.nanoTime()): List<QuizQuestion> {
        val lv = if (level in LEVEL_KEYS) level else levelForKid(null)
        val all = pool(words)
        if (all.isEmpty()) return emptyList()
        val n = if (count <= 0 || count > all.size) all.size else count
        val rnd = Random(seed)
        val picked = all.shuffled(rnd).take(n)
        val order = typesFor(lv)
        val startOffset = rnd.nextInt(order.size)
        val out = ArrayList<QuizQuestion>(n)
        for ((i, w) in picked.withIndex()) {
            val want = order[(i + startOffset) % order.size]
            val q = buildOne(w, want, all, rnd, "q${i + 1}", lv)
            if (q != null) out.add(q)
        }
        return out
    }

    private fun buildOne(
        w: QuizWord,
        want: String,
        all: List<QuizWord>,
        rnd: Random,
        id: String,
        level: String
    ): QuizQuestion? {
        // 원하는 유형 → 같은 난이도의 다른 유형 → 항상 만들 수 있는 유형 순으로 시도
        val tries = (listOf(want) + typesFor(level) + listOf(T_KO_TO_EN, T_SENTENCE_BLANK)).distinct()
        for (ty in tries) {
            val q = buildType(w, ty, all, rnd, id)
            if (q != null) return q
        }
        return null
    }

    private fun buildType(w: QuizWord, type: String, all: List<QuizWord>, rnd: Random, id: String): QuizQuestion? {
        val expl = explanation(w)
        return when (type) {
            T_KO_TO_EN -> QuizQuestion(
                id = id, type = type, word = w.word,
                prompt = w.mean,
                sub = "[한글 뜻] ${w.mean}" + if (w.pos.isNotBlank()) " (${w.pos})" else "",
                hint = formatHint(w.word),
                options = emptyList(), answerIndex = -1, answerText = w.word,
                explanation = expl, meaning = w.mean
            )

            T_SENTENCE_BLANK -> {
                // v2.7: [exEn] + extraEx 3개 중 랜덤 1개 문장
                val ex = pickBlankSentence(w, rnd) ?: return null
                val blanked = blankOut(ex.en, w.word) ?: return null
                QuizQuestion(
                    id = id, type = type, word = w.word,
                    prompt = blanked,
                    sub = if (ex.ko.isNotBlank()) "[한글 해석] ${ex.ko}" else "",
                    hint = formatHint(w.word),
                    options = emptyList(), answerIndex = -1, answerText = w.word,
                    explanation = expl, meaning = w.mean
                )
            }

            T_DIALOG_BLANK -> {
                // 대화가 있으면 대화 우선(없으면 v2.7 랜덤 예문 후보)
                val src = if (w.dialog.isNotBlank()) w.dialog else (pickBlankSentence(w, rnd)?.en ?: w.exEn)
                val blanked = blankOut(src, w.word) ?: return null
                QuizQuestion(
                    id = id, type = type, word = w.word,
                    prompt = blanked,
                    sub = if (w.exKo.isNotBlank()) "[한글 해석] ${w.exKo}" else "",
                    hint = formatHint(w.word),
                    options = emptyList(), answerIndex = -1, answerText = w.word,
                    explanation = expl, meaning = w.mean
                )
            }

            T_CHOICE2 -> {
                // v2.7: [exEn] + extraEx 3개 중 랜덤 1개 문장
                val ex = pickBlankSentence(w, rnd) ?: return null
                val blanked = blankOut(ex.en, w.word) ?: return null
                val d = wordDistractors(w, all, 1, rnd)
                if (d.size < 1) return null
                val (opts, idx) = choiceOptions(w.word, d, rnd)
                QuizQuestion(
                    id = id, type = type, word = w.word,
                    prompt = blanked,
                    sub = if (ex.ko.isNotBlank()) "[한글 해석] ${ex.ko}" else "",
                    hint = "",
                    options = opts, answerIndex = idx, answerText = w.word,
                    explanation = expl, meaning = w.mean
                )
            }

            T_MEANING4 -> {
                val d = meanDistractors(w, all, 3, rnd)
                if (d.size < 3) return null
                val (opts, idx) = choiceOptions(w.mean, d, rnd)
                QuizQuestion(
                    id = id, type = type, word = w.word,
                    prompt = w.word,
                    sub = "",
                    hint = "",
                    options = opts, answerIndex = idx, answerText = w.mean,
                    explanation = expl, meaning = w.mean
                )
            }

            T_CONTEXT4 -> {
                // v2.7: [exEn] + extraEx 3개 중 랜덤 1개 문장
                val ex = pickBlankSentence(w, rnd) ?: return null
                val blanked = blankOut(ex.en, w.word) ?: return null
                val d = wordDistractors(w, all, 3, rnd)
                if (d.size < 3) return null
                val (opts, idx) = choiceOptions(w.word, d, rnd)
                QuizQuestion(
                    id = id, type = type, word = w.word,
                    prompt = blanked,
                    sub = "",
                    hint = "",
                    options = opts, answerIndex = idx, answerText = w.word,
                    explanation = expl, meaning = w.mean
                )
            }

            T_DEF4 -> {
                if (w.defEn.isBlank()) return null
                val d = wordDistractors(w, all, 3, rnd)
                if (d.size < 3) return null
                val (opts, idx) = choiceOptions(w.word, d, rnd)
                QuizQuestion(
                    id = id, type = type, word = w.word,
                    prompt = w.defEn,
                    sub = "",
                    hint = "",
                    options = opts, answerIndex = idx, answerText = w.word,
                    explanation = expl, meaning = w.mean
                )
            }

            else -> null
        }
    }

    private fun wordDistractors(w: QuizWord, all: List<QuizWord>, k: Int, rnd: Random): List<String> {
        val target = w.word.trim().lowercase(Locale.ROOT)
        val cand = all.map { it.word.trim() }.filter { it.isNotEmpty() && it.lowercase(Locale.ROOT) != target }.distinct()
        return cand.shuffled(rnd).take(k)
    }

    private fun meanDistractors(w: QuizWord, all: List<QuizWord>, k: Int, rnd: Random): List<String> {
        val target = w.mean.trim()
        val cand = all.map { it.mean.trim() }.filter { it.isNotEmpty() && it != target }.distinct()
        return cand.shuffled(rnd).take(k)
    }

    /** 보기 섞기 — 정답을 무작위 자리에 넣는다 */
    private fun choiceOptions(correct: String, distractors: List<String>, rnd: Random): Pair<List<String>, Int> {
        val opts = ArrayList<String>(distractors)
        val idx = if (opts.isEmpty()) 0 else rnd.nextInt(opts.size + 1)
        opts.add(idx, correct)
        return Pair(opts, idx)
    }

    /* ─────────────────────── 채점 · 해설 ─────────────────────── */

    /** 답 비교용 정규화 — 앞뒤 공백·마침표 제거 · 소문자 */
    fun normalizeAnswer(s: String): String =
        s.trim().lowercase(Locale.ROOT).trim { it == '.' || it == ',' || it == '!' || it == '?' }

    /** 주관식 답 채점 (대소문자·앞뒤 공백·마침표 무시) */
    fun isCorrect(q: QuizQuestion, input: String): Boolean {
        if (q.isChoice) return false
        val u = normalizeAnswer(input)
        if (u.isEmpty()) return false
        return u == normalizeAnswer(q.answerText)
    }

    /** 선택형 답 채점 */
    fun isCorrectChoice(q: QuizQuestion, index: Int): Boolean = q.isChoice && index == q.answerIndex

    fun scorePercent(correct: Int, total: Int): Int =
        if (total <= 0) 0 else Math.round(correct * 100.0 / total).toInt()

    /** 틀린 문제만 다시 풀기 — 원래 순서 그대로, id 만 새로 */
    fun retrySet(wrong: List<QuizQuestion>): List<QuizQuestion> =
        wrong.mapIndexed { i, q -> q.copy(id = "r${i + 1}") }

    /** "어형 변형 · 문법 해설" 카드 본문 — 틀리든 맞히든 답을 보는 즉시 함께 보여 준다 */
    fun explanation(w: QuizWord): String = buildString {
        val head = buildString {
            append(w.word)
            if (w.pron.isNotBlank()) append(" [${w.pron}]")
            if (w.pos.isNotBlank()) append(" · ${w.pos}")
            if (w.mean.isNotBlank()) append(" · ${w.mean}")
        }
        append(head).append("\n")
        append("· 과거·과거분사: ${w.past.ifBlank { "—" }}\n")
        append("· -ing·3인칭: ${w.ing.ifBlank { "—" }}\n")
        append("· 복수형: ${w.pl.ifBlank { "—" }}\n")
        append("· 파생어: ${w.deriv.ifBlank { "—" }}")
        if (w.tip.isNotBlank()) append("\n💡 ${w.tip}")
        if (w.exEn.isNotBlank()) {
            append("\n📝 ${w.exEn}")
            if (w.exKo.isNotBlank()) append("\n    ${w.exKo}")
        }
    }
}
