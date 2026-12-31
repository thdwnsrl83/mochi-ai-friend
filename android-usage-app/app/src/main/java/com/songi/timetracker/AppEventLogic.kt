package com.songi.timetracker

/**
 * v2.9 — 앱 설치/삭제 이벤트 한 건.
 *  - ts  : 발생 시각 (epoch ms)
 *  - k   : "install" | "uninstall"
 *  - pkg : 패키지명
 *  - app : 앱 이름 (설치면 그때 라벨, 삭제면 캐시에서 복원한 이름 — 없으면 패키지명)
 */
data class AppEvent(val ts: Long, val k: String, val pkg: String, val app: String)

/**
 * v2.9 — 앱 설치·삭제 시각을 타임라인에 합치는 순수 로직 (Android 의존성 없음 → JVM 단위 테스트 대상).
 *
 *  - 기존 타임라인 항목은 {s, e, app, sec} 그대로 (k 없음 = "use" 로 읽는다 → 기존 데이터 100% 호환).
 *  - 설치/삭제 항목은 {s: "HH:mm", e: "HH:mm", app, sec: 0, k: "install" | "uninstall"} —
 *    시작·끝 시각이 같고 사용 시간은 0초.
 *  - 같은 시각(HH:mm)이면 설치 → 사용 → 삭제 순서.
 *  - 최대 max 개를 넘으면 사용 구간 중 이른 것부터 덜어 내고 설치/삭제 이벤트는 남긴다.
 */
object AppEventLogic {

    const val ACTION_PACKAGE_ADDED = "android.intent.action.PACKAGE_ADDED"
    const val ACTION_PACKAGE_REMOVED = "android.intent.action.PACKAGE_REMOVED"
    const val K_INSTALL = "install"
    const val K_UNINSTALL = "uninstall"
    const val K_USE = "use"

    /**
     * 패키지 브로드캐스트 action + EXTRA_REPLACING → "install" | "uninstall" | null.
     *  - EXTRA_REPLACING == true 는 단순 업데이트(같은 앱 덮어쓰기)라서 설치/삭제 이벤트로 남기지 않는다(null).
     */
    fun kindFor(action: String?, replacing: Boolean): String? {
        if (replacing) return null
        return when (action) {
            ACTION_PACKAGE_ADDED -> K_INSTALL
            ACTION_PACKAGE_REMOVED -> K_UNINSTALL
            else -> null
        }
    }

    /** 알 수 없는 k 는 "use" 로 (기존 데이터 호환) */
    fun normalizeKind(k: String?): String = when (k?.trim()) {
        K_INSTALL -> K_INSTALL
        K_UNINSTALL -> K_UNINSTALL
        else -> K_USE
    }

    fun isEvent(k: String?): Boolean {
        val n = normalizeKind(k)
        return n == K_INSTALL || n == K_UNINSTALL
    }

    /** 이벤트 → 타임라인 항목. 앱 이름이 비면 패키지명, 그래도 비면 null */
    fun toTimelineEntry(e: AppEvent): TimelineEntry? {
        val kind = normalizeKind(e.k)
        if (kind == K_USE) return null
        val name = UsageReportLogic.cleanAppName(e.app.ifBlank { e.pkg })
        if (name.isEmpty()) return null
        val hh = UsageReportLogic.hhmm(e.ts)
        return TimelineEntry(s = hh, e = hh, app = name, sec = 0, k = kind)
    }

    private fun rank(k: String): Int = when (k) {
        K_INSTALL -> 0
        K_USE -> 1
        else -> 2
    }

    private val ORDER: Comparator<TimelineEntry> =
        compareBy<TimelineEntry> { it.s }
            .thenBy { rank(normalizeKind(it.k)) }
            .thenBy { it.e }
            .thenBy { it.app }

    /**
     * 사용 타임라인 + 설치/삭제 이벤트 → 시각순 통합 타임라인 (최대 max개 · 이벤트 우선 보존).
     *  - events 가 비어 있으면 기존 타임라인을 시각순으로 그대로 돌려준다 (v2.8 과 동일).
     */
    fun merge(
        timeline: List<TimelineEntry>,
        events: List<AppEvent>,
        max: Int = UsageReportLogic.MAX_TIMELINE
    ): List<TimelineEntry> {
        val evEntries = ArrayList<TimelineEntry>()
        for (e in events) toTimelineEntry(e)?.let { evEntries.add(it) }
        val all = ArrayList<TimelineEntry>(timeline.size + evEntries.size)
        all.addAll(timeline)
        all.addAll(evEntries)
        val sorted = all.sortedWith(ORDER)
        if (sorted.size <= max) return sorted
        val eventsOnly = sorted.filter { normalizeKind(it.k) != K_USE }
        val uses = sorted.filter { normalizeKind(it.k) == K_USE }
        val room = max - eventsOnly.size
        if (room <= 0) return eventsOnly.subList(eventsOnly.size - max, eventsOnly.size).toList()
        val keptUses = if (uses.size > room) uses.subList(uses.size - room, uses.size) else uses
        val out = ArrayList<TimelineEntry>(keptUses.size + eventsOnly.size)
        out.addAll(keptUses)
        out.addAll(eventsOnly)
        return out.sortedWith(ORDER)
    }

    /**
     * 보완용: 이 날짜(KST [dayStartMs, dayEndMs))에 firstInstallTime 이 들어온 앱 중
     * 아직 "install" 이벤트가 없는 앱 → 그 설치 시각으로 만들 AppEvent 목록.
     *
     * @param firstInstalls packageName → firstInstallTime(ms)
     * @param existing      그 날짜에 이미 저장된 이벤트 (receiver 가 기록한 것 포함)
     * @param labelOf       패키지 → 앱 이름 (비면 패키지명 사용)
     */
    fun missingInstalls(
        firstInstalls: Map<String, Long>,
        existing: List<AppEvent>,
        dayStartMs: Long,
        dayEndMs: Long,
        labelOf: (String) -> String
    ): List<AppEvent> {
        val have = HashSet<String>()
        for (e in existing) {
            if (normalizeKind(e.k) == K_INSTALL && e.pkg.isNotEmpty()) have.add(e.pkg)
        }
        val out = ArrayList<AppEvent>()
        for ((pkg, fit) in firstInstalls) {
            if (pkg.isEmpty()) continue
            if (fit < dayStartMs || fit >= dayEndMs) continue
            if (have.contains(pkg)) continue
            val label = labelOf(pkg).ifBlank { pkg }
            out.add(AppEvent(fit, K_INSTALL, pkg, label))
            have.add(pkg)
        }
        return out
    }
}
