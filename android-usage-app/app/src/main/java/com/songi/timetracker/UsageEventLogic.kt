package com.songi.timetracker

/**
 * v2.11 — UsageEvents 상태 기계 (순수 Kotlin · Android 의존성 없음 → JVM 단위 테스트 대상).
 *
 * 왜 만들었나 (2027-01-02 이설 폰 사고):
 *  - Roblox 같은 전체화면 게임을 오래 켜 두면, 중간에 서브 액티비티·오버레이·게임부스터·잠금 화면 때문에
 *    `ACTIVITY_PAUSED`/`ACTIVITY_STOPPED`/`KEYGUARD_SHOWN` 이 한 번 튀고, 그 뒤 30분~1시간을
 *    이벤트가 그대로 이어지는데도 예전 코드는 `fgPkg = null` / `screenOn = false` 로 고착돼 통째로 버렸다.
 *    (`이설 폰` 실제: Family Link `Roblox 1시간 4분` vs 우리 앱 `10초`)
 *
 * 고친 핵심:
 *  ① 6시간 lookback — [start - 6h, end] 이벤트를 모두 재생해 start 시점의 screenOn · fgPkg · 일시정지를 복원한다.
 *     (자정을 넘겨 켜 둔 세션도 이어진다. 시간 합산은 반드시 [start, end] 로 clamp)
 *  ② KEYGUARD_SHOWN 은 화면이 켜진 채일 수도 있는 이벤트(Android 문서: whether or not the screen is off)라서
 *     진짜 화면 꺼짐(SCREEN_NON_INTERACTIVE)과 구분한다 — screenOn 을 false 로 만들지 않고 "잠금으로 가려짐"으로 다룬다.
 *     잠금이 잠깐(KEYGUARD_GRACE_MS 이내) 풀리면 그 구간까지 복구, 오래 유지되면 잠금 화면 시간은 세지 않는다.
 *  ③ 일시정지(pending) 복구 — ACTIVITY_PAUSED/STOPPED 로 앞 앱이 닫혀도, 다른 앱의 ACTIVITY_RESUMED 가 오지 않았으면
 *     "일시정지"로 기억해 둔다. 그 뒤 같은 패키지의 USER_INTERACTION(7) · ACTIVITY_RESUMED · KEYGUARD_HIDDEN 이
 *     이어지면 끊긴 구간 [pendingAt, 복귀 시각] 까지 그대로 이어서 복구한다.
 *  ④ 서브 액티비티 방어 — 같은 패키지 안에서 다른 액티비티가 RESUMED 된 뒤 예전 액티비티의 PAUSED/STOPPED 가
 *     늦게 도착해도(클래스명이 다르면) 지금 앞에 있는 액티비티의 세션을 닫지 않는다.
 *  ⑤ 유령 시간 금지 — SCREEN_NON_INTERACTIVE(진짜 화면 꺼짐) 는 세션을 닫고 일시정지·잠금 복구 후보도 모두 버린다.
 *     SCREEN_NON_INTERACTIVE → SCREEN_INTERACTIVE 사이 구간은 어떤 경우에도 세지 않는다.
 *  ⑥ 오늘 수집이고 지금 화면이 실제로 켜져 있으면(PowerManager.isInteractive == true) 화면 상태가 꺼진 채로
 *     이벤트가 끊겼어도 끝 지점(end)까지 안전하게 잇는다. (지난 날짜는 추정하지 않는다)
 *
 * 합계에서 뺄 패키지(우리집 통합어플 · 홈 · 시스템UI · 설정 · 설치기/권한 대화상자)는 excluded 로 넘긴다.
 * 전화·문자 패키지는 여기서 빼지 않는다 — UsageCollector 가 따로 phoneMs/smsMs 로 나눈다.
 */

/** UsageEvents.Event.eventType 상수와 같은 값 (android.jar 없이 돌도록 숫자로 둔다) */
object UsageEventType {
    const val ACTIVITY_RESUMED = 1
    const val ACTIVITY_PAUSED = 2
    const val USER_INTERACTION = 7
    const val SCREEN_INTERACTIVE = 15
    const val SCREEN_NON_INTERACTIVE = 16
    const val KEYGUARD_SHOWN = 17
    const val KEYGUARD_HIDDEN = 18
    const val ACTIVITY_STOPPED = 23
    const val DEVICE_SHUTDOWN = 26
}

/** queryEvents 에서 읽은 이벤트 한 개 (종류 · 패키지 · 시각 · 클래스명) */
data class UsageEvent(
    val type: Int,
    val pkg: String?,
    val time: Long,
    val className: String? = null
)

/** 화면이 켜져 있고(잠금 아님) 앱이 앞에 있던 구간 [startMs, endMs] — [start, end] 로 잘린 값 */
data class UsageSpan(val pkg: String, val startMs: Long, val endMs: Long)

/** UsageEventLogic.compute 결과 */
data class UsageCalc(
    /** 합계에 반영할 구간 (start·end 로 clamp · 제외 패키지는 빠짐 · 시간순) */
    val spans: List<UsageSpan>,
    /** 패키지별 합계 ms (제외 패키지 없음) */
    val totals: Map<String, Long>,
    /** 이벤트가 끝난 시점의 화면 상태 — true 면 화면 켜짐(잠금 아님) */
    val screenOnAtEnd: Boolean
)

object UsageEventLogic {

    /** start 이전으로 되짚어 보는 시간 — 자정을 넘겨 켜 둔 화면·앱 상태를 복원한다 */
    const val LOOKBACK_MS: Long = 6L * 60L * 60L * 1000L

    /**
     * KEYGUARD_SHOWN 이 "잠깐 스친 잠금"인지 "잠금 화면이 유지된 것"인지 가르는 한계.
     * 이 시간 안에 같은 앱이 돌아오면(KEYGUARD_HIDDEN · RESUMED · USER_INTERACTION) 끊긴 구간을 복구하고,
     * 넘기면 잠금 화면에 있던 시간은 세지 않는다.
     */
    const val KEYGUARD_GRACE_MS: Long = 30_000L

    /** lookback 시작 시각 (start - 6h) — queryEvents(start - 6h, end) 에 그대로 쓴다 */
    fun lookbackStart(start: Long): Long = start - LOOKBACK_MS

    /**
     * 이벤트(시간순 · lookbackStart ~ end 전체)를 재생해 [start, end] 구간의 앱 사용 스팬을 계산한다.
     *
     * @param events        queryEvents(lookbackStart(start), end) 로 읽은 이벤트 전체 (start 이전 이벤트는 상태 복원용)
     * @param start         집계 시작 (KST 자정)
     * @param end           집계 끝 (오늘이면 now, 지난 날이면 그날 24:00)
     * @param isToday       오늘 집계인지 (지금 = end)
     * @param interactiveNow 수집 시점의 PowerManager.isInteractive (오늘 집계일 때만 의미)
     * @param excluded      합계에서 뺄 패키지 (이 앱 · 홈 · 시스템UI · 설정 · 설치기)
     */
    fun compute(
        events: List<UsageEvent>,
        start: Long,
        end: Long,
        isToday: Boolean = false,
        interactiveNow: Boolean = false,
        excluded: Set<String> = emptySet()
    ): UsageCalc {
        val safeEnd = maxOf(end, start)
        val w = Walker(start, safeEnd, excluded)
        for (e in events) {
            if (e.time > safeEnd) continue
            w.onEvent(e)
        }
        return w.finish(isToday, interactiveNow)
    }

    /** 패키지별 합계 (스팬에서 다시 계산) */
    fun totalsOf(spans: List<UsageSpan>): Map<String, Long> {
        val out = LinkedHashMap<String, Long>()
        for (s in spans) {
            if (s.endMs > s.startMs) out[s.pkg] = (out[s.pkg] ?: 0L) + (s.endMs - s.startMs)
        }
        return out
    }

    private class Walker(
        private val start: Long,
        private val end: Long,
        private val excluded: Set<String>
    ) {
        private val spans = ArrayList<UsageSpan>()

        // 화면 상태 — 처음엔 켜짐으로 두고 lookback 이벤트로 덮어쓴다.
        // false 로 바뀌는 곳은 진짜 화면 꺼짐(SCREEN_NON_INTERACTIVE · DEVICE_SHUTDOWN) 뿐이다.
        private var screenOn = true

        // 지금 화면에 떠서 시간을 세고 있는 세션
        private var fgPkg: String? = null
        private var fgCls: String? = null
        private var fgStart = 0L

        // 일시정지(복구 후보) — 앞 앱이 PAUSED/STOPPED/KEYGUARD_SHOWN 으로 닫혔지만
        // 다른 앱의 RESUMED 도, 진짜 화면 꺼짐도 아직 오지 않은 상태
        private var pendingPkg: String? = null
        private var pendingCls: String? = null
        private var pendingAt = 0L
        private var pendingKeyguard = false
        private var keyguardAt = 0L

        /** [start, end] 로 clamp 해서 스팬 추가 — 제외 패키지는 통째로 버린다 */
        private fun emit(pkg: String, s: Long, e: Long) {
            if (excluded.contains(pkg)) return
            val cs = maxOf(s, start)
            val ce = minOf(e, end)
            if (ce > cs) spans.add(UsageSpan(pkg, cs, ce))
        }

        private fun clearPending() {
            pendingPkg = null
            pendingCls = null
            pendingAt = 0L
            pendingKeyguard = false
            keyguardAt = 0L
        }

        /** 지금 세션을 t 에서 닫는다 (화면이 켜져 있을 때만 시간을 더한다) */
        private fun closeFg(t: Long): Long {
            val p = fgPkg
            val s = fgStart
            if (p != null && screenOn && t > s) emit(p, s, t)
            fgPkg = null
            fgCls = null
            fgStart = 0L
            return s
        }

        private fun startFg(pkg: String, cls: String?, from: Long) {
            fgPkg = pkg
            fgCls = cls
            fgStart = from
        }

        /** 클래스명을 알 수 없으면(null) 같은 클래스로 본다 — 모르는 정보로 세션을 끊지 않는다 */
        private fun sameClass(a: String?, b: String?): Boolean =
            a.isNullOrEmpty() || b.isNullOrEmpty() || a == b

        /** 잠금(KEYGUARD)으로 일시정지된 앱이 돌아올 때 — 잠금이 짧았을 때만 끊긴 구간을 복구한다 */
        private fun canRecoverFromKeyguard(t: Long): Boolean =
            !pendingKeyguard || t - keyguardAt <= KEYGUARD_GRACE_MS

        fun onEvent(e: UsageEvent) {
            val t = e.time
            val pkg = e.pkg
            when (e.type) {
                UsageEventType.ACTIVITY_RESUMED ->
                    if (!pkg.isNullOrEmpty()) onResumed(pkg, e.className, t)
                UsageEventType.ACTIVITY_PAUSED,
                UsageEventType.ACTIVITY_STOPPED ->
                    if (!pkg.isNullOrEmpty()) onPaused(pkg, e.className, t)
                UsageEventType.USER_INTERACTION ->
                    if (!pkg.isNullOrEmpty()) onUserInteraction(pkg, t)
                UsageEventType.SCREEN_INTERACTIVE -> onScreenInteractive(t)
                UsageEventType.SCREEN_NON_INTERACTIVE,
                UsageEventType.DEVICE_SHUTDOWN -> onScreenOff(t)
                UsageEventType.KEYGUARD_SHOWN -> onKeyguardShown(t)
                UsageEventType.KEYGUARD_HIDDEN -> onKeyguardHidden(t)
                else -> Unit
            }
        }

        private fun onResumed(pkg: String, cls: String?, t: Long) {
            if (pkg == fgPkg) {
                // 이미 앞에 있는 패키지 — 같은 패키지 안에서 다른 액티비티(서브 액티비티)로 바뀐 경우만
                // 세션을 끊지 않고 새 액티비티로 이어 준다.
                if (!sameClass(fgCls, cls)) {
                    if (screenOn && t > fgStart) emit(pkg, fgStart, t)
                    fgCls = cls
                    fgStart = t
                }
                return
            }
            if (pkg == pendingPkg) {
                // 일시정지(또는 잠금)됐던 같은 앱이 다시 앞으로 → 끊긴 구간을 그대로 이어서 복구
                val from = pendingAt
                val pCls = pendingCls
                val recover = canRecoverFromKeyguard(t)
                clearPending()
                if (recover) {
                    startFg(pkg, cls ?: pCls, from)
                } else {
                    // 잠금 화면이 오래 유지된 뒤 복귀 → 잠금 구간은 세지 않고 지금부터 새로 센다
                    startFg(pkg, cls, t)
                }
                return
            }
            // 다른 앱이 앞으로 나옴 — 지금 세션은 여기서 닫고, 이전 앱의 일시정지는 확정한다
            closeFg(t)
            clearPending()
            startFg(pkg, cls, t)
        }

        private fun onPaused(pkg: String, cls: String?, t: Long) {
            if (pkg != fgPkg) return // 앞에 있지 않은 앱(또는 이미 일시정지된 앱)의 PAUSED/STOPPED 는 무시
            // 앞에 있는 액티비티가 아니라 그 전 서브 액티비티가 늦게 뒤로 간 이벤트면 무시 —
            // 같은 패키지의 지금 액티비티는 계속 앞에 있으므로 세션을 닫지 않는다.
            if (!sameClass(fgCls, cls)) return

            val p = fgPkg ?: return
            val pCls = fgCls
            val s = fgStart
            if (screenOn && t > s) emit(p, s, t)
            // 바로 지우지 않고 "일시정지"로 기억한다 → 다른 앱의 RESUMED 가 오지 않고
            // 같은 패키지의 USER_INTERACTION · RESUMED · KEYGUARD_HIDDEN 이 이어지면 [pendingAt, 복귀] 를 복구한다.
            pendingPkg = p
            pendingCls = pCls
            pendingAt = t
            pendingKeyguard = false
            keyguardAt = 0L
            fgPkg = null
            fgCls = null
            fgStart = 0L
        }

        private fun onUserInteraction(pkg: String, t: Long) {
            if (pkg == fgPkg) return // 이미 세고 있는 중
            if (pkg != pendingPkg) return // 앞에 있지도, 일시정지도 아닌 앱의 터치 이벤트는 무시
            if (!canRecoverFromKeyguard(t)) return
            // 앱이 뒤로 간 뒤에도 같은 앱을 계속 만지고 있었다 → 그 앱이 계속 앞에 있었던 것으로 보고 끊긴 구간 복구
            val pCls = pendingCls
            val from = pendingAt
            clearPending()
            startFg(pkg, pCls, from)
        }

        private fun onScreenInteractive(t: Long) {
            val wasOn = screenOn
            // 잠금(KEYGUARD_SHOWN)으로 멈춰 둔 뒤 화면이 다시 켜졌다 → 잠금 상태가 실제로 이어졌던 것으로 보고
            // 잠금 전 끊긴 구간은 복구하지 않는다 (잠금 화면에서 켜 둔 시간을 앱 사용으로 세지 않는다).
            if (pendingPkg != null && pendingKeyguard) clearPending()
            screenOn = true
            val p = fgPkg
            if (p != null) {
                // 화면이 꺼져 있는 동안 RESUMED 가 먼저 와 있던 경우 → 화면이 켜진 지금부터 다시 센다
                if (wasOn && t > fgStart) emit(p, fgStart, t)
                fgStart = t
            }
        }

        private fun onScreenOff(t: Long) {
            // 진짜 화면 꺼짐 — 앞 세션은 여기서 닫고(꺼진 뒤 시간은 절대 세지 않는다),
            // 일시정지·잠금 복구 후보도 확정해서 버린다 (밤새 유령 시간 금지).
            closeFg(t)
            clearPending()
            screenOn = false
        }

        private fun onKeyguardShown(t: Long) {
            // KEYGUARD_SHOWN 은 화면이 켜진 채일 수도 있다(Android 문서: whether or not the screen is off).
            // 여기서 screenOn 을 false 로 만들지 않는다 — 진짜 화면 꺼짐은 SCREEN_NON_INTERACTIVE 가 알려 준다.
            if (fgPkg != null) {
                val p = fgPkg ?: return
                val pCls = fgCls
                val s = fgStart
                if (screenOn && t > s) emit(p, s, t)
                pendingPkg = p
                pendingCls = pCls
                pendingAt = t
                fgPkg = null
                fgCls = null
                fgStart = 0L
            }
            if (pendingPkg != null) {
                // 잠금 화면에 가려짐 — 잠깐(KEYGUARD_GRACE_MS 이내) 풀리면 그 구간까지 복구, 오래 유지되면 세지 않는다
                pendingKeyguard = true
                keyguardAt = t
            }
        }

        private fun onKeyguardHidden(t: Long) {
            screenOn = true
            val p = pendingPkg ?: return // 잠금 전에 앞 앱이 없었으면 그대로 — 다음 RESUMED 부터 센다
            val pCls = pendingCls
            val from = if (canRecoverFromKeyguard(t)) pendingAt else t
            clearPending()
            // 잠금이 잠깐 떴다가 풀리면 끊긴 구간까지 이어서 복구, 오래 유지됐으면 잠금 해제 시점부터 다시 센다
            startFg(p, pCls, from)
        }

        fun finish(isToday: Boolean, interactiveNow: Boolean): UsageCalc {
            // 진행 중인 세션은 end 까지.
            // 오늘이고 지금 화면이 실제로 켜져 있으면(PowerManager.isInteractive) 마지막이 화면 꺼짐 이벤트 없이
            // 끊겼어도 끝 지점(end)까지 안전하게 잇는다. 지난 날짜는 추정하지 않는다.
            val trustScreenOn = isToday && interactiveNow
            val p = fgPkg
            if (p != null && (screenOn || trustScreenOn)) {
                if (end > fgStart) emit(p, fgStart, end)
            }
            fgPkg = null
            fgCls = null
            fgStart = 0L
            // 일시정지로 남은 후보는 여기서 임의로 연장하지 않는다 — 실제 복귀 신호가 있을 때만 위에서 복구했다.
            clearPending()
            return UsageCalc(spans, totalsOf(spans), screenOn)
        }
    }
}
