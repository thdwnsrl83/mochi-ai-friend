package com.songi.parentapp

import android.annotation.SuppressLint
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.DateFormat
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 「우리집 부모님」 v1.0 (com.songi.parentapp · versionCode 1)
 *
 *  - 홈: 큼직한 아이콘 카드 5개 (📱 핸드폰 사용시간 · 🖥️ PC 사용시간 · 🛒 키오스크 · 📒 용돈기입장 · 📚 영단어 공부)
 *        상단 [↻ 실시간 새로고침] · 화면 진입 시 & 20초 주기 자동 갱신
 *  - 모든 하위 화면: 상단 왼쪽 [← 홈] · 오른쪽 [↻ 새로고침]
 *  - 실시간 데이터: vacation-time Apps Script(list/CRUD) + chip-ledger Apps Script(pull/CRUD)
 *  - 기존 애들용 앱(com.songi.timetracker)과 별도 패키지 — 동시 설치 가능
 */
class MainActivity : AppCompatActivity() {

    companion object {
        private const val SCR_HOME = 0
        private const val SCR_PHONE = 1
        private const val SCR_PC = 2
        private const val SCR_KIOSK = 3
        private const val SCR_ALLOW = 4
        private const val SCR_STUDY = 5
        private const val SCR_SCHEDULE = 6
        /** v1.3 — 📍 위치 · 동선 (카카오맵 WebView) */
        private const val SCR_LOCATION = 7

        /** 20초 주기 자동 갱신 */
        private const val REFRESH_MS = 20_000L
        /** 화면 진입 등 자동 갱신 최소 간격 (연속 진입으로 요청이 몰리지 않게) */
        private const val AUTO_GAP_MS = 1_200L
    }

    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val avatarCache = HashMap<Int, Bitmap>()

    private lateinit var root: FrameLayout
    private val screens = HashMap<Int, View>()
    private var currentScreen = SCR_HOME
    private var resumed = false

    /* ── 실시간 데이터 ── */
    private var vac: VacationData? = null
    private var kiosk: KioskData? = null
    private var lastRefreshAt = 0L
    private var lastRefreshError = ""
    private var refreshing = false
    private var lastRefreshStart = 0L
    private val statusLabels = ArrayList<TextView>()
    /** v1.4: Optimistic 쓰기 전송 중 건수 — 그동안은 refreshAll 결과로 덮지 않는다 (서버의 옛 값 flicker 방지) */
    private var pendingWrites = 0

    /* ── 1탭 핸드폰 사용시간 ── */
    private var phoneDate = Ui.todayStr()
    private var phoneKid = K.ALL
    /** v1.11 — 1탭 상단 전환 탭: "days"(일별 사용시간) | "unpaid"(미정산 내역) */
    private var phoneMode = "days"
    /** v1.2 — 아이를 선택했을 때만 보이는 세부 카드 상태 */
    private var phoneDetailTab = "apps"        // "apps"(📊 앱별 사용시간) | "timeline"(🕒 타임라인)
    private var phoneNewest = false            // 타임라인: false=시간순, true=최신순
    private var phoneDevice = DeviceFilter.ALL // 전체 | 핸드폰 | 태블릿
    private lateinit var phoneBar: DateBarView
    private lateinit var phonePill: PillStrip
    private lateinit var phoneRule: TextView
    private lateinit var phoneBox: LinearLayout

    /* ── 2탭 PC 사용시간 ── */
    private var pcDate = Ui.todayStr()
    private var pcFilter = K.ALL
    private var pcKid = K.ALL
    private val pcSelected = LinkedHashSet<String>()
    private lateinit var pcBar: DateBarView
    private lateinit var pcSeg: SegTabs
    private lateinit var pcKidStrip: PillStrip
    private lateinit var pcStatusBox: LinearLayout
    private lateinit var pcTodayBuyTv: TextView
    private lateinit var pcSelBtn: TextView
    private lateinit var pcCountTv: TextView
    private lateinit var pcRowsBox: LinearLayout
    private lateinit var pcBuyBox: LinearLayout

    /* ── 3탭 키오스크 (장부·정산 전용) ── */
    private var kioskDate = Ui.todayStr()
    private var kioskKid = K.ALL
    private lateinit var kioskBar: DateBarView
    private lateinit var kioskKidStrip: PillStrip
    private lateinit var kioskSummaryBox: LinearLayout
    private lateinit var kioskListBox: LinearLayout
    private lateinit var kioskMenuBox: LinearLayout
    private lateinit var kioskMenuTitle: TextView

    /* ── 4탭 용돈기입장 ── */
    private var allowKid = K.ALL
    private var allowYear = 2026
    private var allowMonth = 12
    private var allowType = 0
    private val allowCatsOn = LinkedHashSet(K.EXPENSE_CATS)
    // v1.10 — 내역 줄 '제외' 체크된 내역 id (로컬 SharedPreferences 전용 — 통계 계산에서만 빠짐)
    private val excludedAllowIds = LinkedHashSet<String>()
    private lateinit var allowAvatarRow: LinearLayout
    private lateinit var allowBalTv: TextView
    private lateinit var allowMonthTv: TextView
    private lateinit var allowInTv: TextView
    private lateinit var allowOutTv: TextView
    private lateinit var allowTypeSeg: SegTabs
    private lateinit var allowCatGrid: LinearLayout
    private lateinit var allowRatioTv: TextView
    private lateinit var allowRatioBar: LinearLayout
    private lateinit var allowRatioSub: TextView
    private lateinit var allowCatBars: LinearLayout
    private lateinit var allowCatExcluded: TextView
    private lateinit var allowCountTv: TextView
    private lateinit var allowListBox: LinearLayout

    /* ── 5탭 영단어 공부 ── */
    private var studyDate = Ui.todayStr()
    private var studyKid = K.ALL
    private lateinit var studyBar: DateBarView
    private lateinit var studyKidStrip: PillStrip
    private lateinit var studySummaryTv: TextView
    private lateinit var studyBox: LinearLayout

    /* ── 5탭 영단어 공부 · 📄 시험지 PDF 만들기 (v1.1) ── */
    private var examWords: List<WordEntry> = emptyList()
    /** v1.4: 기본 28단어(assets) · 시트 Words 원격 단어 · 단어장 목록 UI */
    private var assetWords: List<WordEntry> = emptyList()
    private var remoteWords: List<RemoteWord> = emptyList()
    private lateinit var wordsBox: LinearLayout
    private lateinit var wordsSummaryTv: TextView
    /** v1.5: 📖 단어장 목록 펼침 여부 — 기본 접힘(시험지 PDF 카드가 바로 보이도록) */
    private lateinit var wordsToggleBtn: TextView
    private var wordsExpanded = false
    private lateinit var examSpanTv: TextView
    private var examStart = EXAM_FULL_START
    private var examEnd = EXAM_FULL_END
    private var examKid = "이산"
    private lateinit var examStartEt: EditText
    private lateinit var examEndEt: EditText
    private lateinit var examCountTv: TextView
    private lateinit var examGradeTv: TextView
    private lateinit var examPill: PillStrip
    private lateinit var examMakeBtn: TextView
    private lateinit var examResultBox: LinearLayout
    private var examLastPaper: ExamPaper? = null
    private var examLastBytes: ByteArray? = null
    private var examLastSaved: ExamPdf.SavedPdf? = null

    /* ── 6탭 가족 스케줄 ── */
    private var schedYear = 2026
    private var schedMonth = 12
    private var schedSelectedDate = Ui.todayStr()
    private var schedWho = "전체"
    private lateinit var schedMonthTv: TextView
    private lateinit var schedGrid: LinearLayout
    private lateinit var schedWhoStrip: PillStrip
    private lateinit var schedDayTv: TextView
    private lateinit var schedListBox: LinearLayout
    private lateinit var schedUpcomingBox: LinearLayout

    /* ── 7탭 위치 · 동선 (v1.3) ── */
    private var locKid = K.ALL
    private var locDate = Ui.todayStr()
    private var locData: LocationData? = null
    private var locError = ""
    private var locFetching = false
    private var locFetchedAt = 0L
    private lateinit var locKidStrip: PillStrip
    private lateinit var locBar: DateBarView
    private lateinit var locSummary: TextView
    private lateinit var locCurrentBox: LinearLayout
    private lateinit var locMap: WebView
    private lateinit var locMapCaption: TextView
    private lateinit var locLogBox: LinearLayout
    /* ── v1.6 전체화면 동선 지도 (◎ 머묾 · 작은 이동점 · 말풍선) ── */
    private var routeOpen = false
    private lateinit var routeOverlay: FrameLayout
    private lateinit var routeMap: WebView
    private lateinit var routeDateTv: TextView
    private lateinit var routePrevBtn: TextView
    private lateinit var routeNextBtn: TextView
    private var routeMapLoaded = false
    /** v1.6 부드러운 갱신 — 마지막으로 지도에 보낸 데이터(같으면 redraw 생략) · 범위 맞춤 기준(date|kid) */
    private var lastLocMapPayload = ""
    private var lastLocFitKey = ""
    private var lastRoutePayload = ""
    private var lastRouteFitKey = ""

    /* ── 홈 카드 부제 ── */
    private val homeSubs = ArrayList<TextView>()

    private val ticker = object : Runnable {
        override fun run() {
            if (resumed) refreshAll(manual = false)
            handler.postDelayed(this, REFRESH_MS)
        }
    }

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            // v1.6: 전체화면 동선 지도가 열려 있으면 먼저 닫는다
            if (routeOpen) {
                closeRouteMap()
                return
            }
            if (currentScreen != SCR_HOME) showScreen(SCR_HOME)
        }
    }

    /* ─────────────────────────── 생명주기 ─────────────────────────── */

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val today = LocalDate.now(K.KST)
        allowYear = today.year
        allowMonth = today.monthValue
        schedYear = today.year
        schedMonth = today.monthValue
        phoneDate = Ui.todayStr()
        pcDate = phoneDate
        kioskDate = phoneDate
        studyDate = phoneDate
        schedSelectedDate = phoneDate

        // 📄 시험지 PDF — assets/words28.json (기본 28단어) + 마지막 원격 Words 캐시를 병합해 시험지 대상으로
        assetWords = runCatching {
            assets.open("words28.json").bufferedReader(Charsets.UTF_8).use { ParentsApi.parseWordsJson(it.readText()) }
        }.getOrElse { emptyList() }
        remoteWords = ParentCacheStore.loadWords(this)
        // v1.10 — 용돈기입장 '제외' 체크(로컬 SharedPreferences) 불러오기
        excludedAllowIds.addAll(ParentCacheStore.loadExcludedAllowIds(this))
        examWords = WordsLogic.merge(assetWords, remoteWords)
        val (fs, fe) = examQuickRange("전체 28개", phoneDate, examWords)
        examStart = fs
        examEnd = fe
        examKid = K.KIDS[0]

        root = FrameLayout(this).apply { setBackgroundColor(color(R.color.bg)) }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this, backCallback)

        buildHomeScreen()
        buildPhoneScreen()
        buildPcScreen()
        buildKioskScreen()
        buildAllowScreen()
        buildStudyScreen()
        buildScheduleScreen()
        buildLocationScreen()

        // v1.4: 마지막 캐시를 먼저 당장에 표시 (0초) — 뒤에서 onResume·20초 tick 의 refreshAll 이 조용히 최신화
        ParentCacheStore.loadData(this)?.let { c ->
            vac = c.vacation
            kiosk = c.kiosk
            if (c.savedAt > 0) lastRefreshAt = c.savedAt
        }

        showScreen(SCR_HOME)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        try {
            if (::locMap.isInitialized) locMap.onResume()
            if (::routeMap.isInitialized && routeOpen) routeMap.onResume()
        } catch (_: Throwable) {
        }
        refreshAll(manual = false)
        handler.removeCallbacks(ticker)
        handler.postDelayed(ticker, REFRESH_MS)
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        handler.removeCallbacks(ticker)
        try {
            if (::locMap.isInitialized) locMap.onPause()
            if (::routeMap.isInitialized) routeMap.onPause()
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        io.shutdownNow()
        try {
            if (::locMap.isInitialized) locMap.destroy()
            if (::routeMap.isInitialized) routeMap.destroy()
        } catch (_: Throwable) {
        }
    }

    /* ─────────────────────────── 새로고침 · 스레드 ─────────────────────────── */

    private fun refreshAll(manual: Boolean, announce: Boolean = false) {
        val now = System.currentTimeMillis()
        if (refreshing) return
        // v1.4: Optimistic 쓰기 전송 중에는 서버 스냅샷이 아직 옛 값일 수 있어 건너뛴다 (끝나면 다음 tick 에서 최신화)
        if (pendingWrites > 0) return
        if (!manual && now - lastRefreshStart < AUTO_GAP_MS) return
        refreshing = true
        lastRefreshStart = now
        updateStatusLabels("불러오는 중…")
        val reqLocDate = locDate
        val reqLocKid = locKid
        val onLocScreen = currentScreen == SCR_LOCATION
        io.execute {
            val r = runCatching {
                val v = ParentsApi.fetchVacation()
                val k = ParentsApi.fetchKiosk()
                Pair(v, k)
            }
            // v1.4: 단어장 Words — 가벼운 ?action=words (서버 60초 캐시). 실패해도 다른 화면·갱신에 영향 없음
            val wordsRes = if (r.isSuccess) runCatching { ParentsApi.fetchWords() } else null
            // v1.4: 위치 · 동선 — **현재 위치 화면이 열려 있을 때만** 조회 (20초 자동 갱신의 불필요한 네트워크 부하 제거)
            val locRes = if (r.isSuccess && onLocScreen) runCatching { ParentsApi.fetchLocations(reqLocDate, reqLocKid) } else null
            handler.post {
                if (isFinishing || isDestroyed) return@post
                refreshing = false
                r.onSuccess { (v, k) ->
                    vac = v
                    kiosk = k
                    lastRefreshAt = System.currentTimeMillis()
                    lastRefreshError = ""
                    if (announce) toast("새로고침 완료 · ${fmtClockKor(lastRefreshAt)}")
                    // v1.4: 로컬 캐시에도 저장 — 다음에 앱을 열거나 탭을 옮길 때 0초 표시
                    val snapV = v
                    val snapK = k
                    val snapAt = lastRefreshAt
                    io.execute { ParentCacheStore.saveData(this@MainActivity, snapV, snapK, snapAt) }
                }.onFailure { e ->
                    lastRefreshError = e.message ?: e.javaClass.simpleName
                    if (announce) toast("불러오기 실패: $lastRefreshError")
                }
                val wr = wordsRes?.getOrNull()
                if (wr != null && wr.ok) {
                    remoteWords = wr.words
                    applyExamWords()
                    val wsnap = wr.words
                    io.execute { ParentCacheStore.saveWords(this@MainActivity, wsnap) }
                    if (currentScreen == SCR_STUDY) renderStudy()
                }
                if (locRes != null && locDate == reqLocDate && locKid == reqLocKid) {
                    locRes.onSuccess { d ->
                        locData = d
                        locError = ""
                        locFetchedAt = System.currentTimeMillis()
                        io.execute { ParentCacheStore.saveLocation(this@MainActivity, reqLocDate, reqLocKid, d) }
                    }.onFailure { e ->
                        locError = e.message ?: e.javaClass.simpleName
                    }
                }
                updateStatusLabels(null)
                renderCurrent()
            }
        }
    }

    private fun runNet(block: () -> Unit, onResult: (Result<Unit>) -> Unit) {
        io.execute {
            val r = runCatching { block() }
            handler.post {
                if (isFinishing || isDestroyed) return@post
                onResult(r)
            }
        }
    }

    /**
     * v1.4 Optimistic 쓰기 공통 — 누른 순간 apply() 로 메모리 상태·화면을 0초에 바꾸고,
     * 백그라운드에서 request() 를 보낸다.
     *  - 성공: onSuccess(결과) → 화면 다시 그리고 성공 토스트, 캐시 저장. (전체 refreshAll 호출 없음 — 중복 조회 제거)
     *  - 실패: 이전 스냅샷(prevVac·prevKiosk) 복원 + onRollback() + 화면 다시 그리기 + 에러 토스트
     *  - 전송 중에는 refreshAll 이 건너뛰어 서버의 옛 값으로 덮이지 않는다.
     */
    private fun <T> optimisticWrite(
        okMessage: String,
        apply: () -> Unit,
        request: () -> T,
        errLabel: String = "저장 실패",
        onSuccess: (T) -> Unit = {},
        onRollback: () -> Unit = {}
    ) {
        val prevVac = vac
        val prevKiosk = kiosk
        pendingWrites++
        apply()
        renderCurrent()
        io.execute {
            val r = runCatching { request() }
            handler.post {
                pendingWrites = (pendingWrites - 1).coerceAtLeast(0)
                if (isFinishing || isDestroyed) return@post
                r.onSuccess { value ->
                    onSuccess(value)
                    renderCurrent()
                    if (okMessage.isNotEmpty()) toast(okMessage)
                    io.execute { ParentCacheStore.saveData(this@MainActivity, vac, kiosk, lastRefreshAt) }
                }.onFailure { e ->
                    // 실패 → 이전 상태로 복원 + 에러 토스트
                    vac = prevVac
                    kiosk = prevKiosk
                    onRollback()
                    renderCurrent()
                    toast("$errLabel: ${e.message ?: "연결 실패"}")
                }
            }
        }
    }

    private fun updateStatusLabels(override: String?) {
        val text = override ?: when {
            lastRefreshAt <= 0L && lastRefreshError.isNotEmpty() -> "불러오기 실패: $lastRefreshError"
            lastRefreshAt <= 0L -> "불러오는 중…"
            lastRefreshError.isNotEmpty() -> "최근 확인 ${fmtClockKor(lastRefreshAt)} · 갱신 실패 ($lastRefreshError)"
            else -> "최근 확인 ${fmtClockKor(lastRefreshAt)} · 20초마다 자동 갱신"
        }
        for (tv in statusLabels) {
            tv.text = text
            tv.setTextColor(color(if (lastRefreshError.isNotEmpty() && override == null) R.color.red_600 else R.color.text_secondary))
        }
    }

    private fun renderCurrent() {
        when (currentScreen) {
            SCR_HOME -> renderHome()
            SCR_PHONE -> renderPhone()
            SCR_PC -> renderPc()
            SCR_KIOSK -> renderKiosk()
            SCR_ALLOW -> renderAllowance()
            SCR_STUDY -> renderStudy()
            SCR_SCHEDULE -> renderSchedule()
            SCR_LOCATION -> renderLocation()
        }
    }

    private fun showScreen(s: Int) {
        // v1.6: 다른 화면으로 이동하면 열려 있던 전체화면 동선 지도를 닫는다
        if (routeOpen && s != SCR_LOCATION) closeRouteMap()
        currentScreen = s
        for ((id, v) in screens) v.visibility = if (id == s) View.VISIBLE else View.GONE
        backCallback.isEnabled = s != SCR_HOME
        // v1.4: 위치 화면은 마지막 캐시·이전 데이터를 먼저 그린다 (0초)
        if (s == SCR_LOCATION && locData == null) {
            locData = ParentCacheStore.loadLocation(this, locDate, locKid)
        }
        renderCurrent()
        // v1.4: 위치 화면이 열려 있을 때만 위치를 조회한다 (보고 있으면 들어올 때 바로 최신화)
        if (s == SCR_LOCATION && (locData == null || System.currentTimeMillis() - locFetchedAt > 5_000L)) reloadLocation()
        refreshAll(manual = false)
    }

    private fun goHome() {
        if (currentScreen != SCR_HOME) showScreen(SCR_HOME)
    }

    /* ─────────────────────────── 공통 뷰 도우미 ─────────────────────────── */

    private fun color(id: Int): Int = ContextCompat.getColor(this, id)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun newScreen(key: Int): LinearLayout {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(color(R.color.bg))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            visibility = View.GONE
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(30))
        }
        scroll.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        screens[key] = scroll
        root.addView(scroll)
        return col
    }

    /** 상단 왼쪽 [← 홈] + 제목 + (선택) [↻ 새로고침] */
    private fun addTopBar(col: LinearLayout, title: String, withRefresh: Boolean = true) {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bar.addView(Ui.button(this, "← 홈", 14.5f, R.color.green_100, R.color.green_700, 0, 12, 12, 9) { goHome() })
        val t = Ui.text(this, title, 20f, R.color.green_900, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(10), 0, 0, 0)
        }
        bar.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (withRefresh) {
            bar.addView(Ui.button(this, "↻ 새로고침", 13.5f, R.color.white, R.color.green_700, R.color.green_200, 12, 11, 8) {
                refreshAll(manual = true, announce = true)
            })
        }
        addV(col, bar, 0)
    }

    /** '최근 확인 …' 상태 한 줄 (모든 새로고침에서 함께 갱신) */
    private fun addStatusLine(col: LinearLayout, topDp: Int = 4) {
        val tv = Ui.text(this, "불러오는 중…", 12.5f, R.color.text_secondary, false)
        statusLabels.add(tv)
        addV(col, tv, topDp)
    }

    private fun addV(parent: LinearLayout, v: View, topDp: Int = 0, bottomDp: Int = 0) {
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(topDp)
        lp.bottomMargin = dp(bottomDp)
        parent.addView(v, lp)
    }

    private fun card(radiusDp: Int = 18, padDp: Int = 14, fillRes: Int = R.color.card_bg, strokeRes: Int = R.color.card_stroke): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, radiusDp, fillRes, strokeRes)
            setPadding(dp(padDp), dp(padDp), dp(padDp), dp(padDp))
        }

    private fun divider(topDp: Int = 8, bottomDp: Int = 8): View = View(this).apply {
        setBackgroundColor(color(R.color.divider))
    }.also { v ->
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        lp.topMargin = dp(topDp)
        lp.bottomMargin = dp(bottomDp)
        v.layoutParams = lp
    }

    private fun addDivider(parent: LinearLayout, topDp: Int = 8, bottomDp: Int = 8) {
        val v = View(this).apply { setBackgroundColor(color(R.color.divider)) }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        lp.topMargin = dp(topDp)
        lp.bottomMargin = dp(bottomDp)
        parent.addView(v, lp)
    }

    private fun hRow(gravityV: Int = Gravity.CENTER_VERTICAL): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = gravityV
    }

    private fun vCol(gravityH: Int = Gravity.START): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = gravityH
    }

    private fun avatarRes(kid: String?): Int = when (kid) {
        "이산" -> R.drawable.kid_isan
        "이서" -> R.drawable.kid_iseo
        "이설" -> R.drawable.kid_iseol
        "이수" -> R.drawable.kid_isu
        "이솔" -> R.drawable.kid_isol
        else -> 0
    }

    private fun circleBitmap(kid: String?): Bitmap? {
        val res = avatarRes(kid ?: return null)
        if (res == 0) return null
        avatarCache[res]?.let { return it }
        val bmp = Ui.circleBitmap(this, res) ?: return null
        avatarCache[res] = bmp
        return bmp
    }

    private fun avatarView(kid: String, sizeDp: Int = 44): ImageView = ImageView(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        scaleType = ImageView.ScaleType.CENTER_CROP
        val bmp = circleBitmap(kid)
        if (bmp != null) setImageBitmap(bmp)
        background = Ui.pillBg(this@MainActivity, R.color.gray_100, 999, 0)
    }

    private fun smallActionBtn(label: String, onClick: () -> Unit): TextView =
        Ui.button(this, label, 12.5f, R.color.green_100, R.color.green_700, 0, 9, 10, 6, onClick)

    private fun dangerActionBtn(label: String, onClick: () -> Unit): TextView =
        Ui.button(this, label, 12.5f, R.color.red_100, R.color.red_600, 0, 9, 10, 6, onClick)

    /* ─────────────────────────── 폼 도우미 ─────────────────────────── */

    private fun fieldLabel(s: String): TextView = Ui.text(this, s, 13f, R.color.text_secondary, true).apply {
        setPadding(0, dp(10), 0, dp(3))
    }

    private fun editBox(hint: String, inputType: Int = InputType.TYPE_CLASS_NUMBER, text: String = ""): EditText =
        EditText(this).apply {
            this.hint = hint
            this.inputType = inputType
            setText(text)
            textSize = 16f
            setSingleLine(true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = Ui.pillBg(this@MainActivity, R.color.gray_100, 10, R.color.card_stroke)
            setTextColor(color(R.color.text_primary))
            setHintTextColor(color(R.color.text_muted))
        }

    private fun attachDatePicker(et: EditText) {
        et.isFocusable = false
        et.isClickable = true
        et.setOnClickListener {
            val d = try {
                LocalDate.parse(et.text.toString().trim())
            } catch (_: Throwable) {
                LocalDate.now(K.KST)
            }
            DatePickerDialog(this, { _, y, m, dd ->
                et.setText(String.format(Locale.KOREA, "%04d-%02d-%02d", y, m + 1, dd))
            }, d.year, d.monthValue - 1, d.dayOfMonth).show()
        }
    }

    /** "8:00" · "08.30" → "08:00" · 빈 값/해석 불가 → "" (시간 선택기 초기값·표시용) */
    private fun normalizeTimeInput(raw: String?): String {
        val s = (raw ?: "").trim()
        if (s.isEmpty()) return ""
        val m = Regex("^(\\d{1,2})[:.\\s]?(\\d{2})$").find(s) ?: return ""
        val h = m.groupValues[1].toIntOrNull() ?: return ""
        val mi = m.groupValues[2].toIntOrNull() ?: return ""
        if (h < 0 || h > 23 || mi < 0 || mi > 59) return ""
        return String.format(Locale.KOREA, "%02d:%02d", h, mi)
    }

    private fun checkBox(label: String, checked: Boolean): CheckBox = CheckBox(this).apply {
        text = label
        textSize = 14.5f
        isChecked = checked
        setTextColor(color(R.color.text_primary))
        buttonTintList = ColorStateList.valueOf(color(R.color.green_600))
        setPadding(0, dp(6), 0, dp(2))
    }

    private fun formDialog(title: String, body: LinearLayout, positive: String = "저장", onPositive: (AlertDialog) -> Unit): AlertDialog {
        val sv = ScrollView(this).apply { setPadding(dp(4), dp(4), dp(4), dp(4)) }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(6), dp(20), dp(6))
        }
        wrap.addView(body)
        sv.addView(wrap)
        val d = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(sv)
            .setPositiveButton(positive, null)
            .setNegativeButton("취소", null)
            .create()
        d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { onPositive(d) }
        }
        d.show()
        return d
    }

    private fun confirmDialog(title: String, message: String, positive: String = "삭제", onYes: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(positive) { _, _ -> onYes() }
            .setNegativeButton("취소", null)
            .show()
    }

    /* ═══════════════════════════════ 홈 화면 ═══════════════════════════════ */

    private fun buildHomeScreen() {
        val col = newScreen(SCR_HOME)

        val head = hRow()
        val titleCol = vCol()
        titleCol.addView(Ui.text(this, "우리집 부모님", 26f, R.color.green_900, true))
        titleCol.addView(Ui.text(this, "가족 현황 한눈에 보기", 13f, R.color.text_secondary))
        head.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(Ui.button(this, "↻ 실시간 새로고침", 14.5f, R.color.green_600, R.color.white, 0, 14, 13, 11) {
            refreshAll(manual = true, announce = true)
        })
        addV(col, head, 0)
        addStatusLine(col, 6)

        val cards = listOf(
            Triple("📱", "핸드폰 사용시간", SCR_PHONE),
            Triple("🖥️", "PC 사용시간", SCR_PC),
            Triple("🛒", "키오스크", SCR_KIOSK),
            Triple("📒", "용돈기입장", SCR_ALLOW),
            Triple("📚", "영단어 공부", SCR_STUDY),
            Triple("📅", "가족 스케줄", SCR_SCHEDULE)
        )
        // 2열 × 3줄 그리드 (영단어 공부 오른쪽에 가족 스케줄)
        for (r in 0 until 3) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (cIdx in 0..1) {
                val (emoji, title, scr) = cards[r * 2 + cIdx]
                val c = card(20, 14).apply {
                    orientation = LinearLayout.VERTICAL
                    isClickable = true
                }
                c.addView(Ui.text(this, emoji, 30f, R.color.text_primary))
                c.addView(Ui.text(this, title, 16.5f, R.color.text_primary, true).apply {
                    setPadding(0, dp(4), 0, 0)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                val sub = Ui.text(this, "", 12.5f, R.color.text_secondary).apply {
                    setPadding(0, dp(3), 0, 0)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
                c.addView(sub)
                homeSubs.add(sub)
                c.setOnClickListener { showScreen(scr) }
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                if (cIdx == 0) lp.marginEnd = dp(5) else lp.marginStart = dp(5)
                row.addView(c, lp)
            }
            addV(col, row, 10)
        }

        // v1.3: 📍 위치 · 동선 — 6칸 아래 전체폭 카드
        val locCard = card(20, 14).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
        }
        locCard.addView(Ui.text(this, "📍", 30f, R.color.text_primary))
        val locTxt = vCol()
        locTxt.addView(Ui.text(this, "위치 · 동선", 16.5f, R.color.text_primary, true).apply {
            setPadding(dp(10), 0, 0, 0)
        })
        val locSub = Ui.text(this, "", 12.5f, R.color.text_secondary).apply {
            setPadding(dp(10), dp(3), 0, 0)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        locTxt.addView(locSub)
        homeSubs.add(locSub)
        locCard.addView(locTxt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        locCard.setOnClickListener { showScreen(SCR_LOCATION) }
        addV(col, locCard, 10)

        val foot = Ui.text(
            this,
            "20초마다 자동으로 새로고침돼요 · 가족 구글 시트와 실시간으로 움직여요.\n수정·삭제는 되돌릴 수 없으니 확인 팝업에서 한 번 더 확인해요.",
            12f, R.color.text_muted
        ).apply { setLineSpacing(dp(2).toFloat(), 1.15f) }
        addV(col, foot, 18)
    }

    private fun renderHome() {
        val v = vac
        val k = kiosk
        if (v == null && k == null) {
            for (s in homeSubs) s.text = "불러오는 중…"
            return
        }
        val now = System.currentTimeMillis()
        val today = todayKst(now)

        // 📱 핸드폰
        if (v != null) {
            val days = phoneDays(today, v.deviceUsage, K.ALL)
            if (days.isEmpty()) {
                homeSubs[0].text = "오늘 기록 없음"
            } else {
                val total = days.sumOf { it.totalMin }
                var waiting = 0
                for (d in days) {
                    val rec = v.records.firstOrNull { it.date == today && it.kid == d.kid }
                    if (phoneSettleState(today, rec, now) == PhoneSettle.WAITING) waiting++
                }
                homeSubs[0].text = "오늘 ${days.size}명 · ${fmtMin(total)}" + if (waiting > 0) " · 미정산 ${waiting}명" else ""
            }
        }

        // 🖥️ PC
        if (v != null) {
            val st = pcStatuses(v.pcUsage, now)
            val online = st.count { it.online }
            val cnt = v.pcUsage.count { it.date == today }
            homeSubs[1].text = "온라인 ${online}대 · 오늘 ${cnt}건"
        }

        // 🛒 키오스크
        if (k != null) {
            val recs = k.records.filter { it.date == today }
            val sum = kioskSummary(recs)
            homeSubs[2].text = if (recs.isEmpty()) "오늘 구매 없음" else "오늘 ${sum.count}건 · ${fmtNum(sum.totalNeeded)}칩"
        }

        // 📒 용돈기입장
        if (v != null) {
            val bal = allowanceBalance(v.allowances)
            val monthCount = inMonth(v.allowances, allowYear, allowMonth).size
            homeSubs[3].text = "전체 잔액 ${fmtNum(bal)}원 · 이번 달 ${monthCount}건"
        }

        // 📚 영단어 공부
        if (v != null) {
            val logs = v.studyLogs.filter { it.date == today }
            if (logs.isEmpty()) {
                homeSubs[4].text = "오늘 기록 없음"
            } else {
                val secs = logs.sumOf { it.seconds }
                val chips = logs.sumOf { it.chips }
                homeSubs[4].text = "오늘 ${logs.size}명 · ${fmtStudyTime(secs)} · 보상 ${fmtNum(chips)}칩"
            }
        }

        // 📅 가족 스케줄
        if (v != null) {
            val todayList = schedulesOnDate(v.schedules, today, K.ALL)
            if (todayList.isNotEmpty()) {
                val first = todayList.first()
                homeSubs[5].text = "오늘 일정 ${todayList.size}건 · " + (if (first.time.isNotEmpty()) "${first.time} " else "") + first.title
            } else {
                val next = upcomingSchedules(v.schedules, today, K.ALL, 1).firstOrNull()
                homeSubs[5].text = if (next == null) "다가오는 일정 없음"
                else "다음: ${shortDateLabel(next.date)}" + (if (next.time.isNotEmpty()) " ${next.time}" else "") + " ${next.title}"
            }
        }

        // 📍 위치 · 동선 (v1.4: 마지막으로 받은 위치 캐시·위치 화면에서 받은 데이터 기준 — 탭에 들어가면 최신화)
        homeSubs[6].text = when {
            locData != null -> LocationLogic.homeSubtitle(locData!!.current, now)
            locError.isNotEmpty() -> "불러오기 실패"
            else -> "탭해서 확인"
        }
    }

    /* ═════════════════════════ 1탭 · 핸드폰 사용시간 ═════════════════════════ */

    private fun buildPhoneScreen() {
        val col = newScreen(SCR_PHONE)
        addTopBar(col, "핸드폰 사용시간")
        addStatusLine(col)

        val labels = listOf(K.ALL) + K.KIDS
        phonePill = PillStrip(this, labels, labels, phoneKid) { v ->
            phoneKid = v
            // 아이를 바꾸면 기기 필터는 전체로 (그 아이에게 태블릿이 없을 수 있으니)
            phoneDevice = DeviceFilter.ALL
            renderPhone()
        }
        addV(col, phonePill.root, 8)

        // v1.11 — 일별 사용시간 | 미정산 내역 전환 탭
        val modeSeg = SegTabs(
            this,
            listOf("일별 사용시간", "미정산 내역"),
            listOf("days", "unpaid"),
            phoneMode
        ) { v ->
            phoneMode = v
            renderPhone()
        }
        addV(col, modeSeg.root, 6)

        phoneBar = DateBarView(this, phoneDate, Ui.todayStr()) { d ->
            phoneDate = d
            renderPhone()
        }
        addV(col, phoneBar.root, 4)

        phoneRule = Ui.text(this, "", 12.5f, R.color.text_secondary)
        addV(col, phoneRule, 4)

        phoneBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addV(col, phoneBox, 6)
    }

    private fun renderPhone() {
        phoneBar.root.visibility = if (phoneMode == "days") View.VISIBLE else View.GONE
        val v = vac ?: run {
            phoneBox.removeAllViews()
            phoneBox.addView(Ui.text(this, "불러오는 중…", 14f, R.color.text_secondary).apply { setPadding(0, dp(20), 0, 0) })
            return
        }
        val cfg = v.config
        phoneRule.text = "무료 ${cfg.freeMin}분 · 초과 30분당 ${cfg.chipPer30}칩 · ${if (cfg.payoutMode == "exact") "정확 칩" else "100칩 단위 반올림"} · 매일 밤 9시 정산"

        if (phoneMode == "unpaid") {
            renderUnpaid(v)
            return
        }

        val now = System.currentTimeMillis()
        val days = phoneDays(phoneDate, v.deviceUsage, phoneKid, onlyWithData = true)
        phoneBox.removeAllViews()
        if (days.isEmpty()) {
            val c = card()
            c.addView(Ui.text(this, "이 날짜에는 핸드폰 사용 기록이 없어요", 15f, R.color.text_primary, true))
            c.addView(Ui.text(this, "「핸드폰 사용시간」 앱이 보내면 여기에 자동으로 나타나요.", 13f, R.color.text_secondary).apply {
                setPadding(0, dp(4), 0, 0)
            })
            phoneBox.addView(c)
            return
        }

        for (day in days) {
            val rec = v.records.firstOrNull { it.date == day.date && it.kid == day.kid }
            val calc = calcChips(day.totalMin, cfg)
            val settle = phoneSettleState(day.date, rec, now)

            val c = card(18, 14)
            val top = hRow()
            top.addView(avatarView(day.kid, 44))
            val nameCol = vCol()
            nameCol.setPadding(dp(10), 0, dp(6), 0)
            nameCol.addView(Ui.text(this, day.kid, 18f, R.color.text_primary, true))
            nameCol.addView(Ui.text(this, Ui.dateLabel(day.date), 12.5f, R.color.text_secondary))
            top.addView(nameCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val badge = when (settle) {
                PhoneSettle.DONE -> Ui.badge(this, R.color.green_100, R.color.green_700)
                PhoneSettle.BEFORE -> Ui.badge(this, R.color.amber_100, R.color.warn_text)
                PhoneSettle.WAITING -> Ui.badge(this, R.color.red_100, R.color.red_600)
            }
            badge.text = settle.label
            top.addView(badge)
            c.addView(top)

            c.addView(Ui.text(this, "실시간 합계 ${fmtMin(day.totalMin)}", 22f, R.color.green_900, true).apply {
                setPadding(0, dp(10), 0, 0)
            })
            c.addView(Ui.text(this, "📱 핸드폰 ${fmtMin(day.phoneMin)} · 📟 태블릿 ${fmtMin(day.tabletMin)}", 14f, R.color.text_secondary).apply {
                setPadding(0, dp(3), 0, 0)
            })
            val payTxt = "초과 ${calc.overMin}분 · 지불할 칩 ${fmtNum(calc.payoutChips)}칩" +
                if (cfg.payoutMode == "exact") " (정확 ${fmtNum(calc.exactChips)}칩)" else " (정확 ${fmtNum(calc.exactChips)}칩)"
            c.addView(Ui.text(this, payTxt, 14.5f, if (calc.payoutChips > 0) R.color.warn_text else R.color.text_secondary, true).apply {
                setPadding(0, dp(5), 0, 0)
            })

            addDivider(c, 10, 6)
            val deviceRows = v.deviceUsage.filter { it.date == day.date && it.kid == day.kid }
            if (deviceRows.isEmpty()) {
                c.addView(Ui.text(this, "기기별 기록 없음", 13.5f, R.color.text_muted))
            } else {
                for (row in deviceRows) {
                    val label = if (row.device == "태블릿") "태블릿" else "핸드폰"
                    val r = hRow()
                    val icon = if (row.device == "태블릿") "📟" else "📱"
                    r.addView(Ui.text(this, "$icon $label ${row.minutes}분", 15f, R.color.text_primary, true),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    r.addView(smallActionBtn("수정") { showDeviceEditDialog(row) })
                    val del = dangerActionBtn("삭제") { askDeleteDevice(row) }
                    val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    dlp.marginStart = dp(6)
                    r.addView(del, dlp)
                    addV(c, r, 6)
                }
            }
            val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            clp.topMargin = dp(10)
            phoneBox.addView(c, clp)

            // v1.2 — 특정 아이를 선택했을 때만: 그 아이 카드 바로 아래에 📊 앱별 사용시간 | 🕒 타임라인
            if (phoneKid != K.ALL) {
                val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                dlp.topMargin = dp(10)
                phoneBox.addView(buildPhoneDetailCard(day, v), dlp)
            }
        }
    }

    /* ── 1탭 v1.11 — 미정산 내역 (date < 오늘 KST · !paid · payoutChips > 0 만) ── */

    private fun renderUnpaid(v: VacationData) {
        phoneBox.removeAllViews()
        val items = unpaidSettleItems(v.records, v.deviceUsage, v.config, phoneKid, Ui.todayStr())
        val sum = unpaidSummary(items)

        val sc = card(18, 14)
        sc.addView(Ui.text(this, "미정산 내역", 13f, R.color.text_secondary, true))
        sc.addView(
            Ui.text(this, "미정산 ${sum.count}건 · 합계 ${fmtNum(sum.totalChips)}칩", 19f, if (sum.count > 0) R.color.warn_text else R.color.green_900, true).apply {
                setPadding(0, dp(3), 0, 0)
            }
        )
        sc.addView(Ui.text(this, "지난 날 기록 중 아직 정산하지 않은 내역만 보여요", 12f, R.color.text_muted).apply {
            setPadding(0, dp(4), 0, 0)
        })
        phoneBox.addView(sc)

        if (items.isEmpty()) {
            val c = card(18, 18)
            c.addView(Ui.text(this, "미정산 내역이 없어요! 🎉", 16f, R.color.green_900, true))
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(10)
            phoneBox.addView(c, lp)
            return
        }

        for (it in items) {
            val c = card(18, 14)
            val top = hRow()
            top.addView(
                Ui.text(this, unpaidItemTitle(it), 15.5f, R.color.text_primary, true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            val badge = Ui.badge(this, R.color.red_100, R.color.red_600)
            badge.text = "미정산"
            top.addView(badge)
            c.addView(top)
            c.addView(Ui.text(this, unpaidItemDetail(it), 14f, R.color.text_secondary).apply {
                setPadding(0, dp(6), 0, 0)
            })
            c.addView(Ui.text(this, "${fmtNum(it.payoutChips)}칩", 18f, R.color.green_900, true).apply {
                setPadding(0, dp(4), 0, 0)
            })
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(10)
            phoneBox.addView(c, lp)
        }
    }

    /* ── 1탭 v1.2 — 아이별 📊 앱별 사용시간 · 🕒 타임라인 카드 ── */

    private fun badgeTv(label: String, fillRes: Int, textRes: Int): TextView {
        val b = Ui.badge(this, fillRes, textRes, 11.5f)
        b.text = label
        return b
    }

    private fun addRowBadge(row: LinearLayout, label: String, fillRes: Int, textRes: Int) {
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.marginEnd = dp(5)
        row.addView(badgeTv(label, fillRes, textRes), lp)
    }

    private fun buildPhoneDetailCard(day: PhoneDay, v: VacationData): LinearLayout {
        val c = card(18, 14)

        // 세그먼트: 📊 앱별 사용시간 | 🕒 타임라인
        val seg = SegTabs(
            this,
            listOf("📊 앱별 사용시간", "🕒 타임라인"),
            listOf("apps", "timeline"),
            phoneDetailTab
        ) { sel ->
            phoneDetailTab = sel
            renderPhone()
        }
        c.addView(seg.root)

        // 기기 필터 — 태블릿이 있는 아이만 전체 / 핸드폰 / 태블릿
        val tabletExists = hasTablet(day.kid, v.deviceUsage)
        if (tabletExists) {
            val filters = listOf(DeviceFilter.ALL, DeviceFilter.PHONE, DeviceFilter.TABLET)
            val strip = PillStrip(this, filters, filters, phoneDevice, true) { sel ->
                phoneDevice = sel
                renderPhone()
            }
            addV(c, strip.root, 8)
        } else if (phoneDevice != DeviceFilter.ALL) {
            phoneDevice = DeviceFilter.ALL
        }

        if (phoneDetailTab == "timeline") renderPhoneTimeline(c, day, v)
        else renderPhoneApps(c, day, v)
        return c
    }

    private fun renderPhoneApps(c: LinearLayout, day: PhoneDay, v: VacationData) {
        val filter = if (hasTablet(day.kid, v.deviceUsage)) phoneDevice else DeviceFilter.ALL
        val sum = appUsageSummary(day.date, v.deviceUsage, day.kid, filter)

        // 맨 위 요약: 오늘 앱별 총합 (N개 앱 · 총 X시간 Y분)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.pillBg(this@MainActivity, R.color.green_50, 14, 0)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val title = if (filter == DeviceFilter.ALL) "오늘 앱별 총합" else "오늘 앱별 총합 · $filter"
        box.addView(Ui.text(this, title, 12.5f, R.color.green_700, true))
        val totalTxt = if (sum.appCount > 0) "${sum.appCount}개 앱 · 총 ${fmtSecDur(sum.totalSec)}" else "0개 앱 · 총 0분"
        box.addView(Ui.text(this, totalTxt, 17f, R.color.green_900, true).apply { setPadding(0, dp(2), 0, 0) })
        addV(c, box, 10)

        if (!sum.hasAnyData) {
            addV(c, Ui.text(this, APPS_EMPTY_GUIDE, 13.5f, R.color.text_secondary).apply { setPadding(0, dp(10), 0, 0) }, 6)
            return
        }
        if (sum.entries.isEmpty()) {
            addV(c, Ui.text(this, "선택한 기기의 앱별 기록이 없어요", 13.5f, R.color.text_secondary).apply { setPadding(0, dp(10), 0, 0) }, 6)
            return
        }
        sum.entries.forEachIndexed { i, e ->
            addV(c, buildAppUsageRow(e, i, sum.totalSec, filter), if (i == 0) 4 else 0)
        }
    }

    private fun buildAppUsageRow(e: AppTotal, index: Int, totalSec: Int, filter: String): LinearLayout {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, 0) }

        val line1 = hRow()
        line1.addView(
            Ui.text(this, e.app, 15.5f, R.color.text_primary, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        // 기기 필터 전체에서 양쪽 다 쓴 앱은 합산한 '총 시간'을 굵게
        val durTxt = if (filter == DeviceFilter.ALL && e.bothDevices) "총 ${fmtSecDur(e.totalSec)}" else fmtSecDur(e.totalSec)
        line1.addView(Ui.text(this, durTxt, 15.5f, R.color.green_900, true))
        col.addView(line1)

        // 기기 배지 + 새로 설치 / 삭제됨
        val line2 = hRow()
        if (filter == DeviceFilter.ALL) {
            if (e.phoneSec > 0) addRowBadge(line2, "핸드폰", R.color.green_100, R.color.green_700)
            if (e.tabletSec > 0) addRowBadge(line2, "태블릿", R.color.amber_100, R.color.warn_text)
        } else {
            addRowBadge(
                line2,
                if (filter == DeviceFilter.TABLET) "태블릿" else "핸드폰",
                if (filter == DeviceFilter.TABLET) R.color.amber_100 else R.color.green_100,
                if (filter == DeviceFilter.TABLET) R.color.warn_text else R.color.green_700
            )
        }
        if (e.inst) addRowBadge(line2, "새로 설치", R.color.blue_100, R.color.blue_700)
        if (e.del) addRowBadge(line2, "삭제됨", R.color.gray_100, R.color.text_secondary)
        if (line2.childCount > 0) addV(col, line2, 5)

        // 색깔 비율 막대
        addV(col, ratioBarView(appSharePct(e.totalSec, totalSec), catColorRes(index), 8), 8)

        // 전체 필터에서 양쪽 다 쓴 앱은 기기별 분해
        if (filter == DeviceFilter.ALL && e.bothDevices) {
            col.addView(
                Ui.text(
                    this,
                    "핸드폰 ${fmtSecDur(e.phoneSec)} · 태블릿 ${fmtSecDur(e.tabletSec)}",
                    12.5f, R.color.text_secondary
                ).apply { setPadding(0, dp(5), 0, 0) }
            )
        }
        return col
    }

    private fun renderPhoneTimeline(c: LinearLayout, day: PhoneDay, v: VacationData) {
        val filter = if (hasTablet(day.kid, v.deviceUsage)) phoneDevice else DeviceFilter.ALL
        val rows = timelineRows(day.date, v.deviceUsage, day.kid, filter, phoneNewest)
        val hasAny = v.deviceUsage.any {
            it.date == day.date && it.kid == day.kid && (it.apps.isNotEmpty() || it.timeline.isNotEmpty())
        }

        val top = hRow()
        val sortSeg = SegTabs(
            this,
            listOf("시간순", "최신순"),
            listOf("asc", "desc"),
            if (phoneNewest) "desc" else "asc"
        ) { sel ->
            phoneNewest = sel == "desc"
            renderPhone()
        }
        top.addView(sortSeg.root, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(
            Ui.text(this, "${rows.size}개 구간", 12.5f, R.color.text_secondary).apply { setPadding(dp(10), 0, dp(2), 0) }
        )
        addV(c, top, 10)

        if (!hasAny) {
            addV(c, Ui.text(this, APPS_EMPTY_GUIDE, 13.5f, R.color.text_secondary).apply { setPadding(0, dp(10), 0, 0) }, 6)
            return
        }
        if (rows.isEmpty()) {
            addV(c, Ui.text(this, "선택한 기기의 타임라인 기록이 없어요", 13.5f, R.color.text_secondary).apply { setPadding(0, dp(10), 0, 0) }, 6)
            return
        }
        addDivider(c, 10, 2)
        for (r in rows) {
            val row = hRow()
            row.setPadding(0, dp(8), 0, 0)
            // v1.6: 설치/삭제 이벤트는 "HH:mm · 앱 · 설치됨/삭제됨" + 배지(📲 설치 / 🗑️ 삭제), 사용 구간은 기존과 동일
            val tv = Ui.text(
                this,
                timelineRowTitle(r),
                14.5f, R.color.text_primary, true
            )
            row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val kindBadge = timelineKindBadge(r.k)
            if (kindBadge != null) {
                val klp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                klp.marginStart = dp(5)
                if (r.k == "install") {
                    row.addView(badgeTv(kindBadge, R.color.blue_100, R.color.blue_700), klp)
                } else {
                    row.addView(badgeTv(kindBadge, R.color.red_100, R.color.red_600), klp)
                }
            }
            val isTablet = r.device == "태블릿"
            val blp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            blp.marginStart = dp(if (kindBadge == null) 8 else 5)
            row.addView(
                badgeTv(
                    if (isTablet) "태블릿" else "핸드폰",
                    if (isTablet) R.color.amber_100 else R.color.green_100,
                    if (isTablet) R.color.warn_text else R.color.green_700
                ),
                blp
            )
            addV(c, row, 0)
        }
    }

    private fun totalDeviceMinutes(date: String, kid: String, v: VacationData?): Int =
        (v?.deviceUsage ?: emptyList()).filter { it.date == date && it.kid == kid }.sumOf { it.minutes }

    private fun showDeviceEditDialog(row: DeviceUse) {
        val label = if (row.device == "태블릿") "태블릿" else "핸드폰"
        val rec = vac?.records?.firstOrNull { it.date == row.date && it.kid == row.kid }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        body.addView(Ui.text(this, "${row.kid} · $label · ${Ui.dateLabel(row.date)}", 14f, R.color.green_700, true))

        body.addView(fieldLabel("사용 시간 (분)"))
        val etMin = editBox("예: 120", InputType.TYPE_CLASS_NUMBER, row.minutes.toString())
        body.addView(etMin)

        body.addView(fieldLabel("밤 9시 정산 상태"))
        val cbPaid = checkBox("정산완료로 표시 (Records 의 paid)", rec?.paid == true)
        body.addView(cbPaid)

        body.addView(Ui.text(
            this,
            "분을 고치면 DeviceUsage 기록이 바뀌고,\n정산 상태를 바꾸면 그 날짜·아이의 정산표(Records)가 바뀌어요.",
            12.5f, R.color.text_secondary
        ).apply { setPadding(0, dp(8), 0, 0) })

        formDialog("${label} 사용시간 수정", body) { d ->
            val mins = etMin.text.toString().trim().toIntOrNull()
            if (mins == null || mins < 0 || mins > 1440) {
                toast("분은 0~1440 사이 숫자로 넣어 주세요")
                return@formDialog
            }
            val paidChanged = (cbPaid.isChecked != (rec?.paid == true))
            val minutesChanged = mins != row.minutes
            if (!minutesChanged && !paidChanged) {
                d.dismiss()
                return@formDialog
            }
            // v1.4 Optimistic: 다이얼로그를 바로 닫고 화면을 먼저 바꿀 뒤 백그라운드로 전송 (실패하면 롤백 + 토스트)
            val nowIso = OptimisticLogic.nowIso()
            val usedTotal = (vac?.deviceUsage ?: emptyList())
                .filter { it.date == row.date && it.kid == row.kid }
                .sumOf { if (it.device == row.device) mins else it.minutes }
            val paidNew = cbPaid.isChecked
            d.dismiss()
            optimisticWrite(
                errLabel = "수정 실패",
                okMessage = "수정했어요",
                apply = {
                    val cur = vac
                    if (cur != null) {
                        var nv = cur
                        if (minutesChanged) nv = OptimisticLogic.upsertDevice(nv, row.copy(minutes = mins, updatedAt = nowIso))
                        if (paidChanged) {
                            val base = cur.records.firstOrNull { it.date == row.date && it.kid == row.kid }
                            val newRec = if (base != null) {
                                base.copy(paid = paidNew, updatedAt = nowIso)
                            } else {
                                val calc = calcChips(usedTotal, cur.config)
                                SettleRec(
                                    date = row.date, kid = row.kid, minutes = usedTotal,
                                    overMin = calc.overMin, exactChips = calc.exactChips, payoutChips = calc.payoutChips,
                                    paid = paidNew, confirmed = true, updatedAt = nowIso
                                )
                            }
                            nv = OptimisticLogic.upsertRecord(nv, newRec)
                        }
                        vac = nv
                    }
                },
                request = {
                    if (minutesChanged) ParentsApi.updateDeviceUsage(row.date, row.kid, row.device, mins)
                    if (paidChanged) {
                        if (rec != null) ParentsApi.updateRecord(row.date, row.kid, null, paid = paidNew)
                        else ParentsApi.updateRecord(row.date, row.kid, usedTotal, paid = paidNew)
                    }
                }
            )
        }
    }

    private fun askDeleteDevice(row: DeviceUse) {
        val label = if (row.device == "태블릿") "태블릿" else "핸드폰"
        confirmDialog(
            "기록 삭제",
            "${Ui.dateLabel(row.date)} · ${row.kid} · $label ${row.minutes}분\n이 기록을 삭제할까요?\n되돌릴 수 없어요.",
            "삭제"
        ) {
            optimisticWrite(
                errLabel = "삭제 실패",
                okMessage = "삭제했어요",
                apply = { vac?.let { vac = OptimisticLogic.deleteDevice(it, row.date, row.kid, row.device) } },
                request = { ParentsApi.deleteDeviceUsage(row.date, row.kid, row.device) }
            )
        }
    }

    /* ═════════════════════════ 2탭 · PC 사용시간 ═════════════════════════ */

    private fun buildPcScreen() {
        val col = newScreen(SCR_PC)
        addTopBar(col, "PC 사용시간")
        addStatusLine(col, 5)

        pcStatusBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addV(col, pcStatusBox, 8)

        pcTodayBuyTv = Ui.text(this, "", 13f, R.color.text_secondary, true)
        addV(col, pcTodayBuyTv, 8)

        // ── 최근 사용 기록 카드 ──
        val recCard = card(20, 14)
        val headRow = hRow()
        headRow.addView(Ui.text(this, "최근 사용 기록", 18.5f, R.color.text_primary, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        pcSelBtn = Ui.text(this, "선택 삭제 (0)", 13.5f, R.color.red_600, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = Ui.pillBg(this@MainActivity, R.color.white, 12, R.color.red_200)
            setOnClickListener { doPcBulkDelete() }
        }
        headRow.addView(pcSelBtn)
        recCard.addView(headRow)

        pcSeg = SegTabs(this, listOf("전체", "1컴", "2컴", "3컴"), listOf(K.ALL, "1컴", "2컴", "3컴"), pcFilter) { v ->
            pcFilter = v
            pcSelected.clear()
            renderPc()
        }
        addV(recCard, pcSeg.root, 10)

        val kidLabels = listOf(K.ALL) + K.KIDS
        pcKidStrip = PillStrip(this, kidLabels, kidLabels, pcKid, small = true) { v ->
            pcKid = v
            pcSelected.clear()
            renderPc()
        }
        addV(recCard, pcKidStrip.root, 6)

        pcBar = DateBarView(this, pcDate, Ui.todayStr()) { d ->
            pcDate = d
            pcSelected.clear()
            renderPc()
        }
        addV(recCard, pcBar.root, 2)

        val countRow = hRow()
        pcCountTv = Ui.text(this, "", 13.5f, R.color.text_secondary, true)
        countRow.addView(pcCountTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        countRow.addView(Ui.button(this, "＋ 기록 추가", 12.5f, R.color.green_100, R.color.green_700, 0, 9, 10, 6) {
            showPcEditDialog(null)
        })
        addV(recCard, countRow, 6)

        recCard.addView(Ui.text(this, "삭제할 기록의 체크박스를 선택하세요 · 수정 버튼으로 이벤트·시간을 고칠 수 있어요.", 12f, R.color.text_muted).apply {
            setPadding(0, dp(3), 0, dp(2))
        })

        pcRowsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addV(recCard, pcRowsBox, 2)
        addV(col, recCard, 6)

        // ── PC 구매 내역 (chip-ledger PC 기록 병합 표시) ──
        val buyTitle = Ui.text(this, "🖥️ PC 구매 내역 (키오스크 결제)", 17f, R.color.text_primary, true)
        addV(col, buyTitle, 14)
        pcBuyBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addV(col, pcBuyBox, 6)
    }

    private fun renderPc() {
        val v = vac
        val now = System.currentTimeMillis()
        val statuses = pcStatuses(v?.pcUsage ?: emptyList(), now)

        // 상단 PC 상태 카드 3개
        pcStatusBox.removeAllViews()
        for (st in statuses) {
            val c = card(18, 16)
            val row = hRow()
            val lc = vCol()
            lc.addView(Ui.text(this, st.pc, 18f, R.color.text_primary, true))
            val lastTxt = if (st.lastMs > 0) "마지막 수신 ${fmtDateTimeKor(st.lastMs)}" else "마지막 수신 없음"
            lc.addView(Ui.text(this, lastTxt, 12.5f, R.color.text_secondary).apply { setPadding(0, dp(3), 0, 0) })
            row.addView(lc, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val b = Ui.text(this, if (st.online) "온라인" else "오프라인", 13f,
                if (st.online) R.color.green_700 else R.color.text_secondary, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(6), dp(14), dp(6))
                background = Ui.pillBg(this@MainActivity, if (st.online) R.color.online_bg else R.color.offline_bg, 999, 0)
            }
            row.addView(b)
            c.addView(row)

            val usedLine = if (st.hasToday) {
                "오늘 사용 ${fmtHms(st.todayUsedSec)} · 남은 ${fmtHms(st.todayRemainSec)}" +
                    if (st.todayEvent.isNotEmpty()) " · ${st.todayEvent}" else ""
            } else {
                "오늘 사용 기록 없음"
            }
            c.addView(Ui.text(this, usedLine, 13f, R.color.text_secondary).apply { setPadding(0, dp(8), 0, 0) })
            addV(pcStatusBox, c, 8)
        }

        // 오늘 PC 구매 내역 (chip-ledger PC 기록 합계 — PC별 구분 없이 오늘 전체)
        val today = todayKst(now)
        val todayBuy = pcPurchases(kiosk?.records ?: emptyList(), today, K.ALL)
        pcTodayBuyTv.text = if (todayBuy.isEmpty()) {
            "오늘 PC 구매 내역 없음"
        } else {
            "오늘 PC 구매 ${todayBuy.size}건 · ${fmtNum(todayBuy.sumOf { pcChipsOf(it.minutes.firstOrNull() ?: 0) })}칩 (키오스크 결제)"
        }

        // 최근 사용 기록
        val rows = filterPcUsage(v?.pcUsage ?: emptyList(), pcDate, pcFilter, pcKid)
        val pcLabel = if (pcFilter == K.ALL) "전체 컴퓨터" else pcFilter
        val kidLabel = if (pcKid == K.ALL) "" else " · $pcKid"
        pcCountTv.text = "$pcLabel$kidLabel · ${shortDateLabel(pcDate)} · 최근 ${rows.size}건"
        updatePcSelBtn()

        pcRowsBox.removeAllViews()
        if (rows.isEmpty()) {
            val empty = Ui.text(this, "이 날짜에는 PC 사용 기록이 없어요.\nPC 프로그램이 보내면 여기에 자동으로 나타나요.", 13.5f, R.color.text_secondary).apply {
                setPadding(0, dp(14), 0, dp(14))
            }
            pcRowsBox.addView(empty)
        } else {
            for (r in rows) {
                pcRowsBox.addView(buildPcUsageRow(r, now))
                addDivider(pcRowsBox, 0, 0)
            }
        }

        // PC 구매 내역 카드
        pcBuyBox.removeAllViews()
        val buys = pcPurchases(kiosk?.records ?: emptyList(), pcDate, pcKid)
        if (kiosk == null) {
            pcBuyBox.addView(Ui.text(this, "불러오는 중…", 13f, R.color.text_secondary))
        } else if (buys.isEmpty()) {
            pcBuyBox.addView(Ui.text(this, "이 날짜에는 PC 구매 내역이 없어요.", 13.5f, R.color.text_secondary).apply {
                setPadding(0, dp(6), 0, dp(6))
            })
        } else {
            val c = card(18, 12)
            for (r in buys) {
                val row = hRow()
                val lc = vCol()
                lc.addView(Ui.text(this, "${r.who} · PC ${r.minutes.firstOrNull() ?: 0}분 · ${fmtNum(pcChipsOf(r.minutes.firstOrNull() ?: 0))}칩", 15f, R.color.text_primary, true))
                lc.addView(Ui.text(this, "${Ui.dateLabel(r.date)} ${r.time} · 필요 ${fmtNum(r.needed)}칩 · 낸 칩 ${fmtNum(r.paid)}칩", 12.5f, R.color.text_secondary).apply {
                    setPadding(0, dp(2), 0, 0)
                })
                row.addView(lc, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(smallActionBtn("수정") { showPcPurchaseEditDialog(r) })
                val del = dangerActionBtn("삭제") { askDeleteChipRecord(r, "PC 구매 내역") }
                val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                dlp.marginStart = dp(6)
                row.addView(del, dlp)
                addV(c, row, 6)
            }
            pcBuyBox.addView(c)
        }
    }

    private fun buildPcUsageRow(r: PcUsageRec, nowMs: Long = System.currentTimeMillis()): LinearLayout {
        val row = hRow()
        row.setPadding(0, dp(9), 0, dp(9))

        val cb = CheckBox(this).apply {
            isChecked = pcSelected.contains(r.id)
            buttonTintList = ColorStateList.valueOf(color(R.color.green_600))
            layoutParams = LinearLayout.LayoutParams(dp(34), ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnCheckedChangeListener { _, checked ->
                if (checked) pcSelected.add(r.id) else pcSelected.remove(r.id)
                updatePcSelBtn()
            }
        }
        row.addView(cb)

        val mid = vCol()
        mid.setPadding(dp(2), 0, dp(6), 0)
        // v1.9 — 부제 "사용 HH:MM:SS · 남은 HH:MM:SS"(사용/남은 시간은 위 상태 카드에서 확인) → 이벤트 종류별 시각 라벨 한 줄(pcRowText)
        //   예: 컴퓨터 켜짐 · 12:55 / 1컴 · 이산 로그인 (사용 시작) + 로그인 시각 12:58 / 종료 시각 14:02 / 꺼진 시각 14:03
        //   상태 행(하트비트)만 "현재 사용 중 · 남은 03:28:34" — 오프라인이면 "마지막 상태 · …"
        // v1.10 — 사용 시작·일시정지·종료 행은 시각 옆에 남은 시간만: "로그인 시각 17:13 · 남은 02:02:59" / "일시정지 시각 18:48 · 남은 00:28:24" / "종료 시각 18:48 · 남은 00:28:24"
        val rowText = pcRowText(r, nowMs)
        mid.addView(Ui.text(this, rowText.title, 15.5f, R.color.text_primary, true))
        mid.addView(Ui.text(this, rowText.subtitle, 13f, R.color.text_secondary).apply { setPadding(0, dp(2), 0, 0) })
        row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // v1.8 — 오른쪽 시각: KST "HH:mm"(예: 10:52, 진한 초록 굵게) + 아래 날짜 "01. 01." (짧은 두 조각 · 한 줄 고정)
        val right = vCol(Gravity.END)
        val stamp = pcRowStamp(r.updatedAt, r.date)
        if (stamp.time.isNotEmpty()) {
            right.addView(Ui.text(this, stamp.time, 14.5f, R.color.green_700, true).apply {
                maxLines = 1
                setHorizontallyScrolling(true)
            })
        }
        if (stamp.date.isNotEmpty()) {
            right.addView(Ui.text(this, stamp.date, 12f, R.color.text_secondary).apply {
                maxLines = 1
                setHorizontallyScrolling(true)
                if (stamp.time.isNotEmpty()) setPadding(0, dp(1), 0, 0)
            })
        }
        val edit = smallActionBtn("수정") { showPcEditDialog(r) }
        val elp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        elp.topMargin = dp(6)
        right.addView(edit, elp)
        row.addView(right)

        // 행 아무 곳이나 눌러도 체크박스 토글
        row.setOnClickListener { cb.isChecked = !cb.isChecked }
        return row
    }

    private fun updatePcSelBtn() {
        val n = pcSelected.size
        pcSelBtn.text = "선택 삭제 ($n)"
        pcSelBtn.alpha = if (n > 0) 1f else 0.45f
    }

    private fun doPcBulkDelete() {
        if (pcSelected.isEmpty()) {
            toast("삭제할 기록의 체크박스를 먼저 선택해 주세요")
            return
        }
        val ids = pcSelected.toList()
        confirmDialog(
            "선택 기록 삭제",
            "선택한 ${ids.size}건의 PC 사용 기록을 삭제할까요?\n되돌릴 수 없어요.",
            "삭제"
        ) {
            val idSet = ids.toSet()
            val prevSel = LinkedHashSet(pcSelected)
            optimisticWrite(
                errLabel = "삭제 실패",
                okMessage = "${ids.size}건을 삭제했어요",
                apply = {
                    vac?.let { vac = OptimisticLogic.deletePcUsage(it, idSet) }
                    pcSelected.clear()
                },
                request = { ParentsApi.deletePCUsage(ids) },
                onRollback = {
                    pcSelected.clear()
                    pcSelected.addAll(prevSel)
                }
            )
        }
    }

    /** PCUsage 기록 수정/추가 다이얼로그 (r == null 이면 새 기록) */
    private fun showPcEditDialog(r: PcUsageRec?) {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        var selPc = r?.pc ?: (if (pcFilter != K.ALL) pcFilter else "1컴")
        var selKid = r?.kid ?: if (pcKid != K.ALL) pcKid else ""

        body.addView(fieldLabel("PC"))
        val pcStrip = PillStrip(this, K.PCS, K.PCS, selPc) { v -> selPc = v }
        body.addView(pcStrip.root)

        body.addView(fieldLabel("아이 (전원 켜짐·재시작처럼 아이가 정해지지 않은 기록은 '없음')"))
        val kidLabels = listOf("없음") + K.KIDS
        val kidValues = listOf("") + K.KIDS
        val kidStrip = PillStrip(this, kidLabels, kidValues, selKid, small = true) { v -> selKid = v }
        body.addView(kidStrip.root)

        body.addView(fieldLabel("이벤트명"))
        val etEvent = editBox("예: 전원 켜짐 · 사용 시작 · 일시정지 · 시간 만료 · 전원 끄기 · 재시작",
            InputType.TYPE_CLASS_TEXT, r?.event ?: "")
        body.addView(etEvent)

        body.addView(fieldLabel("상태 (선택)"))
        val etStatus = editBox("예: 사용중 · 일시정지 · 만료 · 꺼짐", InputType.TYPE_CLASS_TEXT, r?.status ?: "")
        body.addView(etStatus)

        body.addView(fieldLabel("날짜"))
        val etDate = editBox("YYYY-MM-DD", InputType.TYPE_CLASS_TEXT, r?.date ?: pcDate)
        attachDatePicker(etDate)
        body.addView(etDate)

        val usedSec0 = r?.usedSec ?: 0
        val remainSec0 = r?.remainSec ?: 0

        body.addView(fieldLabel("사용 시간 — 분"))
        val etUsedMin = editBox("분", InputType.TYPE_CLASS_NUMBER, (usedSec0 / 60).toString())
        body.addView(etUsedMin)
        body.addView(fieldLabel("사용 시간 — 초 (0~59)"))
        val etUsedSec = editBox("초", InputType.TYPE_CLASS_NUMBER, (usedSec0 % 60).toString())
        body.addView(etUsedSec)

        body.addView(fieldLabel("남은 시간 — 분"))
        val etRemainMin = editBox("분", InputType.TYPE_CLASS_NUMBER, (remainSec0 / 60).toString())
        body.addView(etRemainMin)
        body.addView(fieldLabel("남은 시간 — 초 (0~59)"))
        val etRemainSec = editBox("초", InputType.TYPE_CLASS_NUMBER, (remainSec0 % 60).toString())
        body.addView(etRemainSec)

        body.addView(Ui.text(this, "저장하면 PCUsage 시트의 이 기록이 수정돼요. (새 기록은 '이제 막 받은 기록'으로 추가)", 12.5f, R.color.text_secondary).apply {
            setPadding(0, dp(8), 0, 0)
        })

        formDialog(if (r == null) "PC 기록 추가" else "PC 기록 수정", body) { d ->
            val date = etDate.text.toString().trim()
            if (!validDateStr(date)) {
                toast("날짜는 YYYY-MM-DD 형식으로 넣어 주세요")
                return@formDialog
            }
            val um = etUsedMin.text.toString().trim().toIntOrNull() ?: -1
            val us = etUsedSec.text.toString().trim().toIntOrNull() ?: 0
            val rm = etRemainMin.text.toString().trim().toIntOrNull() ?: -1
            val rs = etRemainSec.text.toString().trim().toIntOrNull() ?: 0
            if (um < 0 || rm < 0 || us < 0 || us > 59 || rs < 0 || rs > 59) {
                toast("시간은 0 이상 숫자, 초는 0~59 로 넣어 주세요")
                return@formDialog
            }
            val usedSec = um * 60 + us
            val remainSec = rm * 60 + rs
            val minutes = Math.round(usedSec / 60.0).toInt()
            val remainingMinutes = Math.round(remainSec / 60.0).toInt()
            val updatedAt = if (r != null && r.updatedAt.isNotEmpty()) r.updatedAt else Instant.now().toString()
            val eventTxt = etEvent.text.toString().trim()
            val statusTxt = etStatus.text.toString().trim()
            // v1.4: 새 기록은 클라이언트 임시 id(p…) — 서버가 그대로 채택
            val newId = if (r != null) r.id else OptimisticLogic.newClientId("p")
            val obj = JSONObject()
                .put("id", newId)
                .put("date", date)
                .put("pc", selPc)
                .put("kid", selKid)
                .put("event", eventTxt)
                .put("minutes", minutes)
                .put("usedSec", usedSec)
                .put("remainSec", remainSec)
                .put("remainingMinutes", remainingMinutes)
                .put("status", statusTxt)
                .put("updatedAt", updatedAt)
            val isNew = r == null
            d.dismiss()
            optimisticWrite(
                errLabel = "저장 실패",
                okMessage = if (isNew) "PC 기록을 추가했어요" else "수정했어요",
                apply = {
                    val cur = vac
                    if (cur != null) {
                        vac = OptimisticLogic.upsertPcUsage(
                            cur,
                            PcUsageRec(
                                id = newId, date = date, pc = selPc, kid = selKid, event = eventTxt,
                                minutes = minutes, usedSec = usedSec, remainSec = remainSec,
                                remainingMinutes = remainingMinutes, status = statusTxt, updatedAt = updatedAt
                            )
                        )
                    }
                },
                request = { ParentsApi.savePCUsage(obj) }
            )
        }
    }

    /** chip-ledger PC 구매 기록의 PC 시간(분)만 수정 */
    private fun showPcPurchaseEditDialog(r: ChipRecord) {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(Ui.text(this, "${r.who} · ${Ui.dateLabel(r.date)} ${r.time}", 14f, R.color.green_700, true))
        body.addView(Ui.text(this, itemsSummary(r), 13f, R.color.text_secondary).apply { setPadding(0, dp(4), 0, 4) })

        body.addView(fieldLabel("PC 시간 (분)"))
        val etPc = editBox("30분 단위 (예: 30, 60)", InputType.TYPE_CLASS_NUMBER, (r.minutes.firstOrNull() ?: 0).toString())
        body.addView(etPc)

        val preview = Ui.text(this, "", 13f, R.color.text_primary, true).apply { setPadding(0, dp(10), 0, 0) }
        body.addView(preview)

        fun refreshPreview() {
            val pcMin = etPc.text.toString().trim().toIntOrNull() ?: 0
            val newMin = listOf(Math.max(0, pcMin), r.minutes.getOrNull(1) ?: 0, r.minutes.getOrNull(2) ?: 0, r.minutes.getOrNull(3) ?: 0)
            val need = calcNeeded(newMin, r.ptChips, r.snacks)
            preview.text = "필요 칩 ${fmtNum(need)}칩 (PC ${Math.max(0, pcMin)}분 → ${fmtNum(pcChipsOf(pcMin))}칩) · 낸 칩 ${fmtNum(r.paid)}칩"
        }
        etPc.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { refreshPreview() }
        })
        refreshPreview()

        body.addView(Ui.text(this, "PC 시간만 고치고 필요 칩을 다시 계산해요. 낸 칩·거스름돈은 그대로 둬요.", 12.5f, R.color.text_secondary).apply {
            setPadding(0, dp(8), 0, 0)
        })

        formDialog("PC 구매 내역 수정", body) { d ->
            val pcMin = etPc.text.toString().trim().toIntOrNull()
            if (pcMin == null || pcMin < 0 || pcMin > 1440) {
                toast("PC 시간(분)은 0~1440 숫자로 넣어 주세요")
                return@formDialog
            }
            if (pcMin == (r.minutes.firstOrNull() ?: 0)) {
                d.dismiss()
                return@formDialog
            }
            val newMin = listOf(pcMin, r.minutes.getOrNull(1) ?: 0, r.minutes.getOrNull(2) ?: 0, r.minutes.getOrNull(3) ?: 0)
            val need = calcNeeded(newMin, r.ptChips, r.snacks)
            val nowIso = Instant.now().toString()
            val updated = r.copy(minutes = newMin, needed = need, updatedAt = nowIso)
            d.dismiss()
            optimisticWrite(
                errLabel = "수정 실패",
                okMessage = "수정했어요",
                apply = { kiosk?.let { kiosk = OptimisticLogic.upsertChipRecord(it, updated) } },
                request = { ParentsApi.updateChipRecord(updated, nowIso) }
            )
        }
    }

    /* ═════════════════════════ 3탭 · 키오스크 (장부 전용) ═════════════════════════ */

    private fun buildKioskScreen() {
        val col = newScreen(SCR_KIOSK)
        addTopBar(col, "키오스크 장부")
        addStatusLine(col)
        addV(col, Ui.text(this, "장부·정산 화면 전용 — 주문 입력은 태블릿 키오스크에서 해요. 송이네 키오스크 시트(records · snacks · photo)와 실시간 연동.", 12.5f, R.color.text_secondary), 4)

        kioskBar = DateBarView(this, kioskDate, Ui.todayStr()) { d ->
            kioskDate = d
            renderKiosk()
        }
        addV(col, kioskBar.root, 6)

        val kidLabels = listOf(K.ALL) + K.KIDS
        kioskKidStrip = PillStrip(this, kidLabels, kidLabels, kioskKid) { v ->
            kioskKid = v
            renderKiosk()
        }
        addV(col, kioskKidStrip.root, 4)

        addV(col, Ui.button(this, "＋ 물품 등록 (바코드 · 간식명 · 정가 → 50% 칩 자동)", 15f, R.color.green_600, R.color.white, 0, 14, 14, 12) {
            showSnackDialog(null)
        }, 8)

        kioskSummaryBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addV(col, kioskSummaryBox, 8)

        addV(col, Ui.text(this, "구매내역 목록", 17.5f, R.color.text_primary, true), 14)
        kioskListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addV(col, kioskListBox, 6)

        kioskMenuTitle = Ui.text(this, "우리집 간식 메뉴판", 17.5f, R.color.text_primary, true)
        addV(col, kioskMenuTitle, 14)
        kioskMenuBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addV(col, kioskMenuBox, 6)
    }

    private fun renderKiosk() {
        val k = kiosk ?: run {
            kioskSummaryBox.removeAllViews()
            kioskListBox.removeAllViews()
            kioskMenuBox.removeAllViews()
            kioskSummaryBox.addView(Ui.text(this, "불러오는 중…", 14f, R.color.text_secondary))
            return
        }
        val recs = k.records
            .filter { it.date == kioskDate && (kioskKid == K.ALL || it.who == kioskKid) }
            .sortedByDescending { it.ts }

        /* ── 총 구매내역 합계 ── */
        kioskSummaryBox.removeAllViews()
        val sc = card(20, 16)
        sc.addView(Ui.text(this, "총 구매내역 합계 · ${Ui.dateLabel(kioskDate)}" + if (kioskKid != K.ALL) " · $kioskKid" else "",
            13f, R.color.text_secondary, true))
        val sum = kioskSummary(recs)
        val totalRow = hRow(Gravity.BOTTOM)
        totalRow.addView(Ui.text(this, "${fmtNum(sum.totalNeeded)}칩", 27f, R.color.green_900, true))
        totalRow.addView(Ui.text(this, "  ·  ${sum.count}건", 16f, R.color.text_secondary, true).apply { setPadding(0, 0, 0, dp(3)) })
        addV(sc, totalRow, 4)
        if (sum.totalPaid > 0) {
            sc.addView(Ui.text(this, "낸 칩 합계 ${fmtNum(sum.totalPaid)}칩" + if (sum.totalPaid != sum.totalNeeded) " (필요 ${fmtNum(sum.totalNeeded)}칩)" else "",
                13.5f, R.color.text_secondary).apply { setPadding(0, dp(2), 0, 0) })
        }

        // 칩 단위·색상별 개수 배지 (낸 칩)
        addV(sc, chipBadgeRow("낸 칩", sum.chipCounts), 8)
        if (sum.changeCounts.any { it > 0 }) {
            addV(sc, chipBadgeRow("거스름", sum.changeCounts), 6)
        }
        kioskSummaryBox.addView(sc)

        /* ── 구매내역 목록 ── */
        kioskListBox.removeAllViews()
        if (recs.isEmpty()) {
            val c = card(18, 14)
            c.addView(Ui.text(this, "이 날짜에는 구매내역이 없어요.", 14.5f, R.color.text_primary, true))
            c.addView(Ui.text(this, "태블릿 키오스크에서 결제하면 여기에 바로 나타나요.", 12.5f, R.color.text_secondary).apply {
                setPadding(0, dp(4), 0, 0)
            })
            kioskListBox.addView(c)
        } else {
            for (r in recs) {
                kioskListBox.addView(buildKioskRecordRow(r))
            }
        }

        /* ── 우리집 간식 메뉴판 ── */
        kioskMenuTitle.text = "우리집 간식 메뉴판 (${k.snacks.size})"
        kioskMenuBox.removeAllViews()
        if (k.snacks.isEmpty()) {
            kioskMenuBox.addView(Ui.text(this, "등록된 간식이 없어요 — 위 '＋ 물품 등록'으로 첫 간식을 등록해 보세요.", 13.5f, R.color.text_secondary).apply {
                setPadding(0, dp(6), 0, dp(6))
            })
        } else {
            val mc = card(18, 12)
            for (s in k.snacks) {
                val row = hRow()
                val lc = vCol()
                lc.addView(Ui.text(this, s.name, 15.5f, R.color.text_primary, true))
                lc.addView(Ui.text(this, "바코드/번호 ${s.code} · 정가 ${fmtNum(s.origPrice)}원 → ${fmtNum(s.chipPrice)}칩", 12.5f, R.color.text_secondary).apply {
                    setPadding(0, dp(2), 0, 0)
                })
                row.addView(lc, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(smallActionBtn("수정") { showSnackDialog(s) })
                val del = dangerActionBtn("삭제") { askDeleteSnack(s) }
                val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                dlp.marginStart = dp(6)
                row.addView(del, dlp)
                addV(mc, row, 6)
            }
            kioskMenuBox.addView(mc)
        }
    }

    /**
     * "낸 칩  ● 초록×1 500칩  ● 빨강×2 400칩" 배지 줄.
     * v1.7 — 가로 스크롤(화면 밖으로 잘림) 대신 줄바꿈 FlowLayout: 한 줄에 다 안 들어가면 통째로 다음 줄로 내려간다.
     */
    private fun chipBadgeRow(label: String, counts: List<Int>): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(Ui.text(this, label, 12.5f, R.color.text_secondary, true))
        val flow = FlowLayout(this).apply {
            hGap = dp(6)
            vGap = dp(6)
        }
        var any = false
        for (i in 0 until 5) {
            val n = counts.getOrNull(i) ?: 0
            if (n <= 0) continue
            any = true
            val ct = K.CHIP_TYPES[i]
            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.pillBg(this@MainActivity, R.color.gray_100, 999, R.color.card_stroke)
                setPadding(dp(9), dp(5), dp(11), dp(5))
            }
            pill.addView(Ui.dotView(this, Ui.chipColor(ct.value), 11))
            pill.addView(Ui.text(this, " ${ct.name}×$n ", 13f, R.color.text_primary, true).apply { maxLines = 1 })
            pill.addView(Ui.text(this, "${fmtNum(ct.value)}칩", 12f, R.color.text_secondary).apply { maxLines = 1 })
            flow.addView(pill)
        }
        if (!any) {
            flow.addView(Ui.text(this, "없음", 13f, R.color.text_muted).apply { maxLines = 1 })
        }
        box.addView(flow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })
        return box
    }

    private fun buildKioskRecordRow(r: ChipRecord): LinearLayout {
        val c = card(18, 12)
        val row = hRow(Gravity.TOP)

        val lc = vCol()
        // 머리: 시각 · 아이 · 부족/거스름 배지
        val head = hRow()
        head.addView(Ui.text(this, r.time.ifEmpty { "--:--" }, 13.5f, R.color.green_700, true))
        head.addView(Ui.text(this, "  ${r.who}", 16f, R.color.text_primary, true))
        if (r.paid < r.needed) {
            val b = Ui.badge(this, R.color.red_100, R.color.red_600)
            b.text = "${fmtNum(r.needed - r.paid)}칩 부족"
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.marginStart = dp(6)
            head.addView(b, lp)
        } else if (r.paid > r.needed) {
            val b = Ui.badge(this, R.color.amber_100, R.color.warn_text)
            b.text = "거스름돈 ${fmtNum(r.paid - r.needed)}칩"
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.marginStart = dp(6)
            head.addView(b, lp)
        }
        lc.addView(head)

        val items = itemsSummary(r)
        lc.addView(Ui.text(this, items.ifEmpty { "내역 없음" }, 14f, R.color.text_primary, true).apply { setPadding(0, dp(3), 0, 0) })

        // 낸 칩 배지 — v1.7: 가로 LinearLayout(좁으면 글자가 두 줄로 찌그러짐) 대신 줄바꿈 FlowLayout
        val chipsRow = FlowLayout(this).apply {
            hGap = dp(5)
            vGap = dp(5)
        }
        chipsRow.addView(Ui.text(this, "냄", 12.5f, R.color.text_secondary, true).apply { maxLines = 1 })
        var anyChip = false
        for (i in 0 until 5) {
            val n = r.chips.getOrNull(i) ?: 0
            if (n <= 0) continue
            anyChip = true
            val ct = K.CHIP_TYPES[i]
            val p = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.pillBg(this@MainActivity, R.color.gray_100, 999, R.color.card_stroke)
                setPadding(dp(7), dp(3), dp(9), dp(3))
            }
            p.addView(Ui.dotView(this, Ui.chipColor(ct.value), 9))
            p.addView(Ui.text(this, " ${ct.name}×$n", 12.5f, R.color.text_primary, true).apply { maxLines = 1 })
            chipsRow.addView(p)
        }
        if (!anyChip) chipsRow.addView(Ui.text(this, "낸 칩 없음", 12.5f, R.color.text_muted).apply { maxLines = 1 })
        addV(lc, chipsRow, 4)

        // 거스름돈 — v1.7: 줄바꿈 FlowLayout
        if (r.change.isNotEmpty()) {
            val chRow = FlowLayout(this).apply {
                hGap = dp(5)
                vGap = dp(5)
            }
            chRow.addView(Ui.text(this, "거스름", 12.5f, R.color.text_secondary, true).apply { maxLines = 1 })
            for (ct in K.CHIP_TYPES) {
                val n = r.change[ct.value] ?: 0
                if (n <= 0) continue
                val p = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = Ui.pillBg(this@MainActivity, R.color.amber_100, 999, 0)
                    setPadding(dp(7), dp(3), dp(9), dp(3))
                }
                p.addView(Ui.dotView(this, Ui.chipColor(ct.value), 9))
                p.addView(Ui.text(this, " ${ct.name}×$n", 12.5f, R.color.warn_text, true).apply { maxLines = 1 })
                chRow.addView(p)
            }
            addV(lc, chRow, 4)
        }

        if (r.photoId.isNotEmpty()) {
            val photoBtn = Ui.text(this, "📸 CCTV 인증샷 보기", 12.5f, R.color.green_700, true).apply {
                setPadding(0, dp(5), 0, 0)
                setOnClickListener { showPhotoDialog(r) }
            }
            lc.addView(photoBtn)
        }

        val btnRow = hRow()
        btnRow.addView(smallActionBtn("수정") { showChipRecordDialog(r) })
        val del = dangerActionBtn("삭제") { askDeleteChipRecord(r, "구매 내역") }
        val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlp.marginStart = dp(6)
        btnRow.addView(del, dlp)
        addV(lc, btnRow, 8)

        row.addView(lc, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        val rc = vCol(Gravity.END)
        rc.addView(Ui.text(this, "${fmtNum(r.needed)}칩", 16.5f, R.color.green_900, true))
        if (r.paid > 0) {
            rc.addView(Ui.text(this, "냄 ${fmtNum(r.paid)}칩", 12f, R.color.text_secondary).apply { setPadding(0, dp(2), 0, 0) })
        }
        rc.setPadding(dp(6), 0, 0, 0)
        row.addView(rc)

        c.addView(row)
        return c
    }

    private fun showSnackDialog(existing: SnackMenu?) {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        body.addView(fieldLabel("바코드 / 간편번호 (1~3자리 번호 가능)"))
        val etCode = editBox("예: 8801019300013 또는 101", InputType.TYPE_CLASS_TEXT, existing?.code ?: "")
        if (existing != null) {
            etCode.isEnabled = false
            etCode.alpha = 0.7f
        }
        body.addView(etCode)

        body.addView(fieldLabel("간식 이름"))
        val etName = editBox("예: 포카칩", InputType.TYPE_CLASS_TEXT, existing?.name ?: "")
        body.addView(etName)

        body.addView(fieldLabel("편의점 정가 (원)"))
        val etPrice = editBox("예: 1700", InputType.TYPE_CLASS_NUMBER, if ((existing?.origPrice ?: 0) > 0) existing!!.origPrice.toString() else "")
        body.addView(etPrice)

        body.addView(fieldLabel("칩 (100~3000, 100 단위) — 정가의 50% 자동 계산"))
        val etChips = editBox("칩", InputType.TYPE_CLASS_NUMBER, if ((existing?.chipPrice ?: 0) > 0) existing!!.chipPrice.toString() else "")
        body.addView(etChips)

        val note = Ui.text(this, "", 12.5f, R.color.text_secondary).apply { setPadding(0, dp(6), 0, 0) }
        body.addView(note)

        fun onPrice() {
            val raw = etPrice.text.toString().trim()
            val p = raw.toIntOrNull()
            if (raw.isNotEmpty() && p != null && p > 0) {
                val half = p * 0.5
                val chips = priceToChips(p)
                etChips.setText(chips.toString())
                note.text = "50% = ${fmtNum(half.toInt())}원 → ${fmtNum(chips)}칩" +
                    when {
                        half > 3000 -> " (최대 3,000칩으로 맞췄어요)"
                        (half % 100).toInt() != 0 -> " (100칩 단위로 반올림했어요 — 필요하면 칩을 직접 고쳐도 돼요)"
                        else -> ""
                    }
            } else {
                note.text = ""
            }
        }
        etPrice.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { onPrice() }
        })
        if (existing != null) {
            note.text = "바코드는 바꿀 수 없어요 — 새 물품은 새로 등록해 주세요."
        }

        formDialog(if (existing == null) "물품 등록" else "간식 수정", body) { d ->
            val code = etCode.text.toString().replace("\\s".toRegex(), "").trim()
            val name = etName.text.toString().replace("\\s+".toRegex(), " ").trim()
            val price = etPrice.text.toString().trim().toIntOrNull() ?: 0
            val chips = etChips.text.toString().trim().toIntOrNull()
            if (code.isEmpty()) {
                toast("바코드 또는 간편번호를 넣어 주세요")
                return@formDialog
            }
            if (name.isEmpty()) {
                toast("간식 이름을 넣어 주세요")
                return@formDialog
            }
            if (chips == null || chips < 100 || chips > 3000 || chips % 100 != 0) {
                toast("칩은 100칩부터 3,000칩까지 100칩 단위로 넣어 주세요")
                return@formDialog
            }
            val obj = JSONObject()
                .put("code", code)
                .put("name", name)
                .put("origPrice", Math.max(0, price))
                .put("chipPrice", chips)
            val snackRec = SnackMenu(code = code, name = name, origPrice = Math.max(0, price), chipPrice = chips, updatedAt = Instant.now().toString())
            d.dismiss()
            optimisticWrite(
                errLabel = if (existing == null) "등록 실패" else "수정 실패",
                okMessage = "${name} · ${fmtNum(chips)}칩 등록 완료",
                apply = { kiosk?.let { kiosk = OptimisticLogic.upsertSnack(it, snackRec) } },
                request = { ParentsApi.saveSnack(obj) }
            )
        }
    }

    private fun askDeleteSnack(s: SnackMenu) {
        confirmDialog("간식 삭제", "메뉴판에서 '${s.name}' (${fmtNum(s.chipPrice)}칩)을 삭제할까요?\n되돌릴 수 없어요.", "삭제") {
            optimisticWrite(
                errLabel = "삭제 실패",
                okMessage = "삭제했어요",
                apply = { kiosk?.let { kiosk = OptimisticLogic.deleteSnack(it, s.code) } },
                request = { ParentsApi.deleteSnack(s.code) }
            )
        }
    }

    private fun showPhotoDialog(r: ChipRecord) {
        runNet({
            val dataUrl = ParentsApi.fetchPhoto(r.photoId) ?: throw IllegalStateException("사진을 찾을 수 없어요")
            val b64 = dataUrl.substringAfter("base64,", "")
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IllegalStateException("사진을 읽을 수 없어요")
            PhotoHolder.bitmap = bmp
        }) { res ->
            res.onSuccess {
                val bmp = PhotoHolder.bitmap ?: return@onSuccess
                val iv = ImageView(this).apply {
                    setImageBitmap(bmp)
                    adjustViewBounds = true
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }
                AlertDialog.Builder(this)
                    .setTitle("${r.who} · ${r.date} ${r.time} CCTV 인증샷")
                    .setView(iv)
                    .setPositiveButton("닫기", null)
                    .show()
            }.onFailure { toast(it.message ?: "사진을 불러오지 못했어요") }
        }
    }

    private object PhotoHolder {
        var bitmap: Bitmap? = null
    }

    /** 구매 내역 수정 — 아이 · PC 시간 · 핸드폰&태블릿 칩 · 간식(메뉴판에서 담기/빼기) */
    private fun showChipRecordDialog(r: ChipRecord) {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        body.addView(Ui.text(this, "${r.date} ${r.time} 결제", 14f, R.color.green_700, true))

        var who = r.who
        var pcMin = r.minutes.firstOrNull() ?: 0
        var ptChips = r.ptChips
        val snacks = ArrayList(r.snacks)

        body.addView(fieldLabel("아이"))
        val whoStrip = PillStrip(this, K.KIDS, K.KIDS, if (who in K.KIDS) who else K.KIDS[0]) { v -> who = v }
        body.addView(whoStrip.root)

        body.addView(fieldLabel("PC 시간 (분)"))
        val etPc = editBox("예: 30", InputType.TYPE_CLASS_NUMBER, pcMin.toString())
        body.addView(etPc)

        body.addView(fieldLabel("핸드폰&태블릿 칩 (직접 입력한 칩)"))
        val etPt = editBox("예: 500", InputType.TYPE_CLASS_NUMBER, ptChips.toString())
        body.addView(etPt)

        body.addView(fieldLabel("간식 (메뉴판에서 담기 · 누르면 빠져요)"))
        val snackBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(snackBox)

        val preview = Ui.text(this, "", 13.5f, R.color.text_primary, true).apply { setPadding(0, dp(10), 0, 0) }
        body.addView(preview)

        fun curMinutes(): List<Int> = listOf(Math.max(0, pcMin), r.minutes.getOrNull(1) ?: 0, r.minutes.getOrNull(2) ?: 0, r.minutes.getOrNull(3) ?: 0)

        fun refreshPreview() {
            val need = calcNeeded(curMinutes(), Math.max(0, ptChips), snacks)
            val diff = when {
                r.paid < need -> " · ${fmtNum(need - r.paid)}칩 부족"
                r.paid > need -> " · 거스름 ${fmtNum(r.paid - need)}칩"
                else -> ""
            }
            preview.text = "필요 칩 ${fmtNum(need)}칩 (PC ${fmtNum(pcChipsOf(pcMin))} · 핸드폰&태블릿 ${fmtNum(Math.max(0, ptChips))} · 간식 ${fmtNum(sumSnackChips(snacks))})\n낸 칩 ${fmtNum(r.paid)}칩$diff"
        }

        fun renderSnacks() {
            snackBox.removeAllViews()
            if (snacks.isEmpty()) {
                snackBox.addView(Ui.text(this, "담긴 간식 없음", 13f, R.color.text_muted).apply { setPadding(0, dp(2), 0, dp(2)) })
            } else {
                val hs = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                hs.addView(row)
                for ((idx, s) in snacks.withIndex()) {
                    val label = (if (s.label.isBlank()) "간식" else s.label) + " ${fmtNum(s.chips)}칩 ✕"
                    val p = Ui.button(this, label, 13f, R.color.green_100, R.color.green_700, 0, 999, 10, 6) {
                        snacks.removeAt(idx)
                        renderSnacks()
                        refreshPreview()
                    }
                    val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    lp.marginEnd = dp(6)
                    lp.topMargin = dp(3)
                    row.addView(p, lp)
                }
                snackBox.addView(hs)
            }
            // 메뉴판에서 담기
            val menu = kiosk?.snacks ?: emptyList()
            if (menu.isEmpty()) {
                snackBox.addView(Ui.text(this, "메뉴판에 등록된 간식이 없어요 — 키오스크 화면의 '＋ 물품 등록'으로 먼저 등록하세요.", 12.5f, R.color.text_secondary).apply {
                    setPadding(0, dp(6), 0, 0)
                })
            } else {
                snackBox.addView(Ui.text(this, "＋ 메뉴판에서 담기", 12.5f, R.color.text_secondary, true).apply { setPadding(0, dp(6), 0, 2) })
                val hs2 = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                hs2.addView(row2)
                for (m in menu) {
                    val p = Ui.button(this, "＋ ${m.name} ${fmtNum(m.chipPrice)}칩", 13f, R.color.white, R.color.green_700, R.color.green_200, 999, 10, 6) {
                        snacks.add(SnackItem(m.name, m.chipPrice))
                        renderSnacks()
                        refreshPreview()
                    }
                    val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    lp.marginEnd = dp(6)
                    lp.topMargin = dp(3)
                    row2.addView(p, lp)
                }
                snackBox.addView(hs2)
            }
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                pcMin = etPc.text.toString().trim().toIntOrNull() ?: 0
                ptChips = etPt.text.toString().trim().toIntOrNull() ?: 0
                refreshPreview()
            }
        }
        etPc.addTextChangedListener(watcher)
        etPt.addTextChangedListener(watcher)

        renderSnacks()
        refreshPreview()

        body.addView(Ui.text(this, "저장하면 필요 칩을 다시 계산해 키오스크 시트에 반영해요. 낸 칩·거스름돈은 그대로 둬요.", 12.5f, R.color.text_secondary).apply {
            setPadding(0, dp(8), 0, 0)
        })

        formDialog("구매 내역 수정", body) { d ->
            if (pcMin < 0 || pcMin > 1440 || ptChips < 0 || ptChips > 99999) {
                toast("PC 시간·칩을 0 이상 숫자로 넣어 주세요")
                return@formDialog
            }
            val newMin = curMinutes()
            val need = calcNeeded(newMin, ptChips, snacks)
            val nowIso = Instant.now().toString()
            val updated = r.copy(who = who, minutes = newMin, ptChips = ptChips, snacks = snacks.toList(), needed = need, updatedAt = nowIso)
            d.dismiss()
            optimisticWrite(
                errLabel = "수정 실패",
                okMessage = "수정했어요",
                apply = { kiosk?.let { kiosk = OptimisticLogic.upsertChipRecord(it, updated) } },
                request = { ParentsApi.updateChipRecord(updated, nowIso) }
            )
        }
    }

    private fun askDeleteChipRecord(r: ChipRecord, what: String) {
        confirmDialog(
            "$what 삭제",
            "${r.who} · ${r.date} ${r.time} 기록 (${fmtNum(r.needed)}칩)\n이 $what 기록을 삭제할까요?\n되돌릴 수 없어요. (연결된 CCTV 인증샷도 함께 지워져요)",
            "삭제"
        ) {
            optimisticWrite(
                errLabel = "삭제 실패",
                okMessage = "삭제했어요",
                apply = { kiosk?.let { kiosk = OptimisticLogic.deleteChipRecord(it, r.id) } },
                request = { ParentsApi.deleteChipRecord(r.id) }
            )
        }
    }

    /* ═════════════════════════ 4탭 · 용돈기입장 ═════════════════════════ */

    private fun buildAllowScreen() {
        val col = newScreen(SCR_ALLOW)
        addTopBar(col, "용돈기입장")
        addStatusLine(col)

        // 5명 원형 캐리커처 + 전체 선택
        allowAvatarRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        addV(col, allowAvatarRow, 8)

        // 누적 잔액 + 월별 총 수입/총 지출
        val balCard = card(20, 16)
        balCard.addView(Ui.text(this, "누적 잔액", 13.5f, R.color.text_secondary, true))
        allowBalTv = Ui.text(this, "0원", 30f, R.color.green_900, true)
        addV(balCard, allowBalTv, 2)

        val monthRow = hRow()
        monthRow.addView(Ui.button(this, "◀", 15f, R.color.green_100, R.color.green_700, 0, 12, 14, 8) { moveAllowMonth(-1) })
        allowMonthTv = Ui.text(this, "2026년 12월", 17f, R.color.green_900, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        monthRow.addView(allowMonthTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        monthRow.addView(Ui.button(this, "▶", 15f, R.color.green_100, R.color.green_700, 0, 12, 14, 8) { moveAllowMonth(1) })
        addV(balCard, monthRow, 8)

        val sumRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val inCell = vCol(Gravity.CENTER_HORIZONTAL)
        inCell.setPadding(0, dp(8), 0, dp(2))
        inCell.addView(Ui.text(this, "총 수입", 12.5f, R.color.text_secondary))
        allowInTv = Ui.text(this, "+0원", 18f, R.color.green_700, true).apply { setPadding(0, dp(2), 0, 0) }
        inCell.addView(allowInTv)
        val outCell = vCol(Gravity.CENTER_HORIZONTAL)
        outCell.setPadding(0, dp(8), 0, dp(2))
        outCell.addView(Ui.text(this, "총 지출", 12.5f, R.color.text_secondary))
        allowOutTv = Ui.text(this, "−0원", 18f, R.color.red_600, true).apply { setPadding(0, dp(2), 0, 0) }
        outCell.addView(allowOutTv)
        sumRow.addView(inCell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sumRow.addView(outCell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addV(balCard, sumRow, 0)
        addV(col, balCard, 8)

        // 내역 필터 (전체 / 수입만 / 지출만)
        allowTypeSeg = SegTabs(this, listOf("전체", "수입만", "지출만"), listOf("0", "1", "2"), "0") { v ->
            allowType = v.toIntOrNull() ?: 0
            renderAllowance()
        }
        addV(col, allowTypeSeg.root, 8)

        // 지출 분류 비율 & 수입 대비 지출 비율
        val statCard = card(20, 16)
        statCard.addView(Ui.text(this, "지출 분류 비율", 16.5f, R.color.text_primary, true))
        statCard.addView(Ui.text(this, "이번 달 수입 대비 지출", 12.5f, R.color.text_secondary).apply { setPadding(0, dp(6), 0, 0) })
        allowRatioTv = Ui.text(this, "—", 25f, R.color.green_900, true)
        addV(statCard, allowRatioTv, 0)
        allowRatioBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        addV(statCard, allowRatioBar, 6)
        allowRatioSub = Ui.text(this, "", 12.5f, R.color.text_secondary)
        addV(statCard, allowRatioSub, 4)

        statCard.addView(Ui.text(this, "지출 분류 (빼고 싶은 항목은 눌러서 끄세요 — 바로 다시 계산돼요)", 12.5f, R.color.text_secondary, true).apply {
            setPadding(0, dp(12), 0, dp(4))
        })
        allowCatGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addV(statCard, allowCatGrid, 0)

        allowCatBars = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addV(statCard, allowCatBars, 8)
        allowCatExcluded = Ui.text(this, "", 12f, R.color.text_muted)
        addV(statCard, allowCatExcluded, 4)
        addV(col, statCard, 8)

        // 내역 목록
        val listCard = card(20, 16)
        val head = hRow()
        head.addView(Ui.text(this, "내역", 17.5f, R.color.text_primary, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        allowCountTv = Ui.text(this, "0건", 13.5f, R.color.text_secondary, true)
        head.addView(allowCountTv)
        listCard.addView(head)
        allowListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addV(listCard, allowListBox, 4)
        addV(col, listCard, 8)

        addV(col, Ui.button(this, "＋ 용돈 내역 추가", 15.5f, R.color.green_600, R.color.white, 0, 14, 14, 13) {
            showAllowanceDialog(null)
        }, 10)
    }

    private fun moveAllowMonth(delta: Int) {
        var y = allowYear
        var m = allowMonth + delta
        if (m < 1) {
            m = 12
            y -= 1
        } else if (m > 12) {
            m = 1
            y += 1
        }
        allowYear = y
        allowMonth = m
        renderAllowance()
    }

    private fun renderAllowAvatars() {
        allowAvatarRow.removeAllViews()
        val items = listOf(K.ALL) + K.KIDS
        for (v in items) {
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(2), 0, dp(2))
            }
            val on = v == allowKid
            val frame = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    if (on) {
                        setColor(color(R.color.green_100))
                        setStroke(dp(2), color(R.color.green_600))
                    } else {
                        setColor(color(R.color.gray_100))
                        setStroke(dp(1), color(R.color.card_stroke))
                    }
                }
            }
            if (v == K.ALL) {
                val tv = Ui.text(this, "전체", 13.5f, if (on) R.color.green_700 else R.color.text_secondary, true).apply {
                    gravity = Gravity.CENTER
                }
                frame.addView(tv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            } else {
                val iv = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    val bmp = circleBitmap(v)
                    if (bmp != null) setImageBitmap(bmp)
                }
                frame.addView(iv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply {
                    setMargins(dp(3), dp(3), dp(3), dp(3))
                })
            }
            cell.addView(frame)
            cell.addView(Ui.text(this, if (v == K.ALL) "전체" else v, 12.5f, if (on) R.color.green_700 else R.color.text_secondary, on).apply {
                setPadding(0, dp(3), 0, 0)
            })
            cell.isClickable = true
            cell.setOnClickListener {
                allowKid = v
                renderAllowance()
            }
            allowAvatarRow.addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    private fun ratioBarView(pct: Double, colorRes: Int, heightDp: Int = 10): LinearLayout {
        val track = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val p = Math.max(0.0, Math.min(100.0, pct))
        val fill = View(this).apply { setBackgroundColor(color(colorRes)) }
        val rest = View(this)
        if (p > 0.0) {
            track.addView(fill, LinearLayout.LayoutParams(0, dp(heightDp), p.toFloat()))
            if (p < 100.0) track.addView(rest, LinearLayout.LayoutParams(0, dp(heightDp), (100.0 - p).toFloat()))
        } else {
            track.addView(rest, LinearLayout.LayoutParams(0, dp(heightDp), 100f))
        }
        track.background = Ui.pillBg(this, R.color.cat_track, 999, 0)
        // 라운드 클리핑이 필요 없을 만큼 얇으니 배경 트랙 위에 채운 막대를 겹치기 위해 FrameLayout 대신 단순 사용
        return track
    }

    private fun renderAllowance() {
        allowMonthTv.text = String.format(Locale.KOREA, "%d년 %d월", allowYear, allowMonth)
        renderAllowAvatars()
        val v = vac ?: return
        val pool = if (allowKid == K.ALL) v.allowances else v.allowances.filter { it.kid == allowKid }
        val monthList = inMonth(pool, allowYear, allowMonth)

        val bal = allowanceBalance(pool)
        allowBalTv.text = "${fmtNum(bal)}원"
        allowBalTv.setTextColor(color(if (bal < 0) R.color.red_600 else R.color.green_900))

        val ps = periodSummary(pool, allowYear, allowMonth, excludedAllowIds)
        allowInTv.text = "+${fmtNum(ps.totalIn)}원"
        allowOutTv.text = "−${fmtNum(ps.totalOut)}원"

        // ── 지출 분류 비율 & 수입 대비 지출 비율 (v1.10: 내역 줄 '제외' 체크된 항목은 통계에서 빠짐) ──
        val ev = expenseView(monthList, allowCatsOn, excludedAllowIds)
        allowRatioTv.text = if (ev.percent != null) String.format(Locale.KOREA, "%.1f%%", ev.percent) else "— (수입 없음)"
        allowRatioTv.setTextColor(color(if (ev.percent != null && ev.percent > 100.0) R.color.red_600 else R.color.green_900))
        allowRatioBar.removeAllViews()
        val pctBar = ratioBarView((ev.percent ?: 0.0).coerceAtMost(100.0), if ((ev.percent ?: 0.0) > 100.0) R.color.red_600 else R.color.green_600, 12)
        allowRatioBar.addView(pctBar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(12)))
        allowRatioSub.text = "선택한 지출 ${fmtNum(ev.expense)}원 / 수입 ${fmtNum(ev.income)}원" +
            if (ev.percent != null && ev.percent > 100.0) " · 수입보다 ${String.format(Locale.KOREA, "%.1f", ev.percent - 100.0)}% 더 썼어요" else ""

        // 분류 토글 (기본 전부 ON · 3열 × 2줄)
        allowCatGrid.removeAllViews()
        var idx = 0
        while (idx < K.EXPENSE_CATS.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until 3) {
                val cat = K.EXPENSE_CATS.getOrNull(idx + c)
                if (cat == null) {
                    row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                    continue
                }
                val on = allowCatsOn.contains(cat)
                val tv = Ui.text(this, (if (on) "✓ " else "○ ") + cat, 13.5f, if (on) R.color.green_700 else R.color.text_muted, true).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(4), dp(8), dp(4), dp(8))
                    background = Ui.pillBg(
                        this@MainActivity,
                        if (on) R.color.green_100 else R.color.gray_100,
                        10,
                        if (on) R.color.green_200 else R.color.card_stroke
                    )
                    setOnClickListener {
                        if (allowCatsOn.contains(cat)) allowCatsOn.remove(cat) else allowCatsOn.add(cat)
                        renderAllowance()
                    }
                }
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                lp.marginEnd = if (c < 2) dp(5) else 0
                lp.topMargin = dp(4)
                row.addView(tv, lp)
            }
            allowCatGrid.addView(row)
            idx += 3
        }

        // 분류별 비율 막대 (선택된 지출 기준)
        allowCatBars.removeAllViews()
        var anyCat = false
        K.EXPENSE_CATS.forEachIndexed { i, cat ->
            val st = ev.cats.getOrNull(i) ?: return@forEachIndexed
            if (!st.enabled || st.amount <= 0) return@forEachIndexed
            anyCat = true
            val row = hRow()
            row.addView(Ui.text(this, cat, 13.5f, R.color.text_primary, true),
                LinearLayout.LayoutParams(dp(54), ViewGroup.LayoutParams.WRAP_CONTENT))
            val colorRes = catColorRes(i)
            val bar = ratioBarView(st.pct, colorRes, 10)
            row.addView(bar, LinearLayout.LayoutParams(0, dp(10), 1f).apply { marginStart = dp(4); marginEnd = dp(6) })
            row.addView(Ui.text(this, "${fmtNum(st.amount)}원 · ${String.format(Locale.KOREA, "%.1f%%", st.pct)}", 12.5f, R.color.text_secondary, true),
                LinearLayout.LayoutParams(dp(118), ViewGroup.LayoutParams.WRAP_CONTENT))
            addV(allowCatBars, row, 5)
        }
        if (!anyCat) {
            allowCatBars.addView(Ui.text(this, "선택한 지출 분류에 이번 달 내역이 없어요.", 12.5f, R.color.text_muted).apply { setPadding(0, dp(4), 0, 0) })
        }
        val off = K.EXPENSE_CATS.filter { !allowCatsOn.contains(it) }
        allowCatExcluded.text = if (off.isEmpty()) "" else "제외 중: ${off.joinToString(" · ")} (합계·비율에서 빠져 있어요)"

        // ── 내역 목록 ──
        val filtered = sortAllowanceDesc(filterAllowanceByType(monthList, allowType))
        allowCountTv.text = "${filtered.size}건"
        allowListBox.removeAllViews()
        if (filtered.isEmpty()) {
            allowListBox.addView(Ui.text(this, "이 달에는 내역이 없어요 — '＋ 용돈 내역 추가'로 첫 내역을 남겨 보세요.", 13.5f, R.color.text_secondary).apply {
                setPadding(0, dp(12), 0, dp(8))
            })
            return
        }
        val balances = runningBalances(pool)
        for (e in filtered) {
            allowListBox.addView(buildAllowRow(e, balances[e.id] ?: 0))
            addDivider(allowListBox, 0, 0)
        }
    }

    private fun catColorRes(i: Int): Int = when (i % 6) {
        0 -> R.color.cat_0
        1 -> R.color.cat_1
        2 -> R.color.cat_2
        3 -> R.color.cat_3
        4 -> R.color.cat_4
        else -> R.color.cat_5
    }

    private fun buildAllowRow(e: AllowanceRec, runningBalance: Int): LinearLayout {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.setPadding(0, dp(10), 0, dp(10))
        // v1.10 — 내역 줄 '제외' 체크: 목록·잔액에는 그대로 두고(체크된 줄은 살짝 흐리게) 통계 계산에서만 뺀다
        val excluded = excludedAllowIds.contains(e.id)

        val line1 = hRow(Gravity.TOP)
        val catBadge = Ui.badge(
            this,
            if (e.isIncome) R.color.green_100 else R.color.amber_100,
            if (e.isIncome) R.color.green_700 else R.color.warn_text
        )
        catBadge.text = e.category
        line1.addView(catBadge)
        val memo = Ui.text(this, e.memo.ifBlank { "(내용 없음)" }, 15.5f, R.color.text_primary, true).apply {
            setPadding(dp(8), 0, dp(6), 0)
        }
        line1.addView(memo, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val amt = Ui.text(
            this,
            (if (e.isIncome) "+" else "−") + fmtNum(e.amount) + "원",
            17f,
            if (e.isIncome) R.color.green_700 else R.color.red_600,
            true
        )
        line1.addView(amt)
        col.addView(line1)

        val meta = (if (allowKid == K.ALL) "${e.kid} · " else "") + "${e.date} · 최초 입력: ${fmtIsoDateTime(e.createdAt)}"
        val metaTv = Ui.text(this, meta, 12.5f, R.color.text_muted).apply { setPadding(0, dp(3), 0, 0) }
        col.addView(metaTv)

        val line3 = hRow()
        // v1.10 — 내역(수입·지출 모두) 각 줄에 작은 CheckBox("제외") 하나 — 상태는 로컬 SharedPreferences 에만 저장
        val exCb = CheckBox(this).apply {
            text = "제외"
            textSize = 12.5f
            isChecked = excluded
            setTextColor(color(if (excluded) R.color.text_muted else R.color.text_secondary))
            buttonTintList = ColorStateList.valueOf(color(R.color.green_600))
            setPadding(0, 0, dp(4), 0)
            minimumWidth = 0
            minimumHeight = 0
            setOnCheckedChangeListener { _, _ ->
                val next = toggleExcludedId(excludedAllowIds, e.id)
                excludedAllowIds.clear()
                excludedAllowIds.addAll(next)
                ParentCacheStore.saveExcludedAllowIds(this@MainActivity, excludedAllowIds)
                renderAllowance()
            }
        }
        line3.addView(exCb)
        val balTv = Ui.text(this, "잔액 ${fmtNum(runningBalance)}원", 13.5f, if (runningBalance < 0) R.color.red_600 else R.color.green_700, true)
        line3.addView(balTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        line3.addView(smallActionBtn("수정") { showAllowanceDialog(e) })
        val del = dangerActionBtn("삭제") { askDeleteAllowance(e) }
        val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlp.marginStart = dp(6)
        line3.addView(del, dlp)
        addV(col, line3, 6)
        // 체크된 항목은 살짝 흐리게 (체크박스·수정·삭제는 그대로 보이게 둔다)
        if (excluded) {
            line1.alpha = 0.45f
            metaTv.alpha = 0.45f
            balTv.alpha = 0.45f
        }
        return col
    }

    private fun askDeleteAllowance(e: AllowanceRec) {
        confirmDialog(
            "용돈 내역 삭제",
            "${e.kid} · ${e.date} · ${e.category} · ${if (e.isIncome) "+" else "−"}${fmtNum(e.amount)}원" +
                (if (e.memo.isNotBlank()) " (${e.memo})" else "") + "\n이 내역을 삭제할까요?\n되돌릴 수 없어요.",
            "삭제"
        ) {
            optimisticWrite(
                errLabel = "삭제 실패",
                okMessage = "삭제했어요",
                apply = { vac?.let { vac = OptimisticLogic.deleteAllowance(it, e.id) } },
                request = { ParentsApi.deleteAllowance(e.id) }
            )
        }
    }

    private fun showAllowanceDialog(edit: AllowanceRec?) {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        var selKid = edit?.kid ?: (if (allowKid != K.ALL) allowKid else K.KIDS[0])
        var selType = edit?.type ?: "out"
        var selCat = edit?.category ?: "기타"

        body.addView(fieldLabel("아이"))
        val kidStrip = PillStrip(this, K.KIDS, K.KIDS, selKid, small = true) { v -> selKid = v }
        body.addView(kidStrip.root)

        body.addView(fieldLabel("종류"))
        val typeSeg = SegTabs(this, listOf("수입", "지출"), listOf("in", "out"), selType) { v ->
            selType = v
            val cats = if (selType == "in") K.INCOME_CATS else K.EXPENSE_CATS
            if (selCat !in cats) selCat = "기타"
        }
        body.addView(typeSeg.root)

        body.addView(fieldLabel("금액 (원)"))
        val etAmt = editBox("예: 5000", InputType.TYPE_CLASS_NUMBER, if (edit != null) edit.amount.toString() else "")
        body.addView(etAmt)

        body.addView(fieldLabel("날짜"))
        val etDate = editBox("YYYY-MM-DD", InputType.TYPE_CLASS_TEXT, edit?.date ?: Ui.todayStr())
        attachDatePicker(etDate)
        body.addView(etDate)

        body.addView(fieldLabel("분류"))
        val catBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(catBox)

        fun renderCats() {
            catBox.removeAllViews()
            val cats = if (selType == "in") K.INCOME_CATS else K.EXPENSE_CATS
            // 4개씩 줄바꿈
            var i = 0
            while (i < cats.size) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 0 until 4) {
                    val cat = cats.getOrNull(i + c)
                    if (cat == null) {
                        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                        continue
                    }
                    val on = cat == selCat
                    val tv = Ui.text(this, cat, 13.5f, if (on) R.color.white else R.color.green_700, true).apply {
                        gravity = Gravity.CENTER
                        setPadding(dp(4), dp(8), dp(4), dp(8))
                        background = Ui.pillBg(this@MainActivity, if (on) R.color.green_600 else R.color.white, 999, if (on) 0 else R.color.green_200)
                        setOnClickListener {
                            selCat = cat
                            renderCats()
                        }
                    }
                    val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    lp.marginEnd = if (c < 3) dp(5) else 0
                    lp.topMargin = dp(4)
                    row.addView(tv, lp)
                }
                catBox.addView(row)
                i += 4
            }
        }
        renderCats()

        body.addView(fieldLabel("내용 (선택)"))
        val etMemo = editBox("예: 편의점 과자", InputType.TYPE_CLASS_TEXT, edit?.memo ?: "")
        body.addView(etMemo)

        body.addView(Ui.text(this, "수정해도 최초 입력 시각(createdAt)은 그대로 유지돼요.", 12.5f, R.color.text_secondary).apply {
            setPadding(0, dp(8), 0, 0)
        })

        formDialog(if (edit == null) "용돈 내역 추가" else "용돈 내역 수정", body) { d ->
            val amount = etAmt.text.toString().trim().toIntOrNull()
            val date = etDate.text.toString().trim()
            if (amount == null || amount <= 0) {
                toast("금액을 1원 이상 숫자로 넣어 주세요")
                return@formDialog
            }
            if (!validDateStr(date)) {
                toast("날짜는 YYYY-MM-DD 형식으로 넣어 주세요")
                return@formDialog
            }
            val memo = etMemo.text.toString().trim()
            // v1.4: 새 내역은 클라이언트 임시 id(a…) · createdAt 을 보낸다 (수정이면 기존 id·createdAt 유지)
            val nowIso = OptimisticLogic.nowIso()
            val id = edit?.id?.takeIf { it.isNotBlank() } ?: OptimisticLogic.newClientId("a")
            val createdAt = edit?.createdAt?.takeIf { it.isNotBlank() } ?: nowIso
            val obj = JSONObject()
                .put("id", id)
                .put("kid", selKid)
                .put("type", selType)
                .put("amount", amount)
                .put("date", date)
                .put("category", selCat)
                .put("memo", memo)
                .put("createdAt", createdAt)
            val isNew = edit == null
            d.dismiss()
            optimisticWrite(
                errLabel = "저장 실패",
                okMessage = if (isNew) "내역을 추가했어요" else "수정했어요",
                apply = {
                    val cur = vac
                    if (cur != null) {
                        vac = OptimisticLogic.upsertAllowance(
                            cur,
                            AllowanceRec(id = id, kid = selKid, type = selType, amount = amount, date = date, category = selCat, memo = memo, createdAt = createdAt)
                        )
                    }
                },
                request = { ParentsApi.saveAllowance(obj) }
            )
        }
    }

    /* ═════════════════════════ 5탭 · 영단어 공부 ═════════════════════════ */

    private fun buildStudyScreen() {
        val col = newScreen(SCR_STUDY)
        addTopBar(col, "영단어 공부")
        addStatusLine(col)

        val kidLabels = listOf(K.ALL) + K.KIDS
        studyKidStrip = PillStrip(this, kidLabels, kidLabels, studyKid) { v ->
            studyKid = v
            renderStudy()
        }
        addV(col, studyKidStrip.root, 8)

        studyBar = DateBarView(this, studyDate, Ui.todayStr()) { d ->
            studyDate = d
            renderStudy()
        }
        addV(col, studyBar.root, 4)

        addV(col, Ui.text(this, "30분당 500칩 · 매일 밤 9시 정산완료 배지", 12.5f, R.color.text_secondary), 4)

        val sumRow = hRow()
        studySummaryTv = Ui.text(this, "", 14f, R.color.green_900, true)
        sumRow.addView(studySummaryTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sumRow.addView(Ui.button(this, "＋ 추가", 13f, R.color.green_600, R.color.white, 0, 12, 12, 8) {
            showStudyDialog(null)
        })
        addV(col, sumRow, 8)

        studyBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addV(col, studyBox, 6)

        // v1.4: 단어장(기본 28 + 시트 Words) — + 단어 추가로 앱 재설치 없이 새 단어를 넣는다
        buildWordsCard(col)

        buildExamCard(col)
    }

    /* ══════════ 5탭+ 📄 시험지 PDF 만들기 — 기간 · 아이(학년 난이도) · 저장/공유/인쇄 ══════════ */

    /* ══════════ 5탭+ 📖 단어장 (기본 28단어 + 시트 Words) · ＋ 단어 추가 ══════════ */

    private fun buildWordsCard(col: LinearLayout) {
        val c = card(18, 14)
        c.addView(Ui.text(this, "📖 단어장", 19.5f, R.color.green_900, true))
        wordsSummaryTv = Ui.text(this, "", 12.5f, R.color.text_secondary).apply { setPadding(0, dp(3), 0, 0) }
        c.addView(wordsSummaryTv)
        // v1.5: 단어 목록은 기본 접힘(GONE) — 토글 버튼을 누르면 펼쳐지고, 시험지 PDF 카드가 바로 아래 보인다
        val headRow = hRow()
        wordsToggleBtn = Ui.button(this, "📖 단어장 보기", 13f, R.color.green_100, R.color.green_700, 0, 12, 12, 8) {
            wordsExpanded = !wordsExpanded
            paintWordsToggle()
        }
        headRow.addView(wordsToggleBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        headRow.addView(Ui.button(this, "＋ 단어 추가", 13f, R.color.green_600, R.color.white, 0, 12, 12, 8) { showWordDialog() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
        addV(c, headRow, 8)
        wordsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        addV(c, wordsBox, 6)
        addV(col, c, 10)
        renderWordsList()
    }

    /** v1.5: 단어장 토글 — 접힘 "📖 단어장 보기 (N개)" · 펼침 "▲ 단어장 접기" (+ 목록 visibility) */
    private fun paintWordsToggle() {
        if (::wordsBox.isInitialized) wordsBox.visibility = if (wordsExpanded) View.VISIBLE else View.GONE
        if (::wordsToggleBtn.isInitialized) {
            wordsToggleBtn.text = if (wordsExpanded) "▲ 단어장 접기" else "📖 단어장 보기 (${examWords.size}개)"
        }
    }

    /** 기본 28단어 + 원격 Words 병합 결과를 시험지 대상(examWords)·단어장 목록·대상 수에 반영 */
    private fun applyExamWords() {
        examWords = WordsLogic.merge(assetWords, remoteWords)
        updateExamCount()
        renderWordsList()
        if (::examSpanTv.isInitialized) examSpanTv.text = examSpanCaption()
    }

    private fun examSpanCaption(): String =
        "A4 2쪽 — 1쪽 시험지 · 2쪽 정답 및 변형 해설표 · 단어 날짜 ${examSpanLabel()} · 대상 ${examWords.size}개"

    private fun renderWordsList() {
        if (!::wordsBox.isInitialized) return
        if (::wordsSummaryTv.isInitialized) {
            wordsSummaryTv.text = "전체 ${examWords.size}개 · 기본 ${assetWords.size} · 시트 ${remoteWords.size}"
        }
        paintWordsToggle()
        wordsBox.removeAllViews()
        if (examWords.isEmpty()) {
            wordsBox.addView(Ui.text(this, "단어가 없어요", 13f, R.color.text_muted))
            return
        }
        val remoteKeys = remoteWords.map { WordsLogic.key(it.word) }.toSet()
        val sorted = examWords.sortedWith(compareByDescending<WordEntry> { it.date }.thenBy { it.word.lowercase(Locale.ROOT) })
        for (w in sorted) {
            val row = hRow()
            row.setPadding(0, dp(7), 0, dp(7))
            val k = WordsLogic.key(w.word)
            val fromRemote = k in remoteKeys
            val col1 = vCol()
            col1.addView(Ui.text(this, "${w.word}  ${if (w.pos.isNotBlank()) "(${w.pos}) " else ""}${w.mean}", 14.5f, R.color.text_primary, true))
            val meta = (if (validDateStr(w.date)) w.date else "날짜 없음") + if (fromRemote) " · 시트 Words" else " · 기본 28단어"
            col1.addView(Ui.text(this, meta, 11.5f, R.color.text_muted).apply { setPadding(0, dp(2), 0, 0) })
            row.addView(col1, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (fromRemote) {
                val rw = remoteWords.firstOrNull { WordsLogic.key(it.word) == k }
                if (rw != null && rw.id.isNotBlank()) {
                    row.addView(dangerActionBtn("삭제") { askDeleteWord(rw) })
                }
            }
            wordsBox.addView(row)
            addDivider(wordsBox, 0, 0)
        }
    }

    /** v1.4: ＋ 단어 추가 — Optimistic 으로 목록·시험지 대상 수에 즉시 반영 후 백그라운드 saveWord */
    private fun showWordDialog() {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(fieldLabel("날짜 (시험지 기간 필터에 쓰여요)"))
        val etDate = editBox("YYYY-MM-DD", InputType.TYPE_CLASS_TEXT, Ui.todayStr())
        attachDatePicker(etDate)
        body.addView(etDate)
        body.addView(fieldLabel("영단어 (원형 — 예: judge)"))
        val etWord = editBox("예: judge", InputType.TYPE_CLASS_TEXT)
        body.addView(etWord)
        body.addView(fieldLabel("뜻 (한글 — 예: 판사; 판단하다)"))
        val etMean = editBox("예: 판사; 판단하다", InputType.TYPE_CLASS_TEXT)
        body.addView(etMean)
        body.addView(fieldLabel("품사 (선택 — 예: 명·동)"))
        val etPos = editBox("예: 명·동", InputType.TYPE_CLASS_TEXT)
        body.addView(etPos)
        body.addView(fieldLabel("예문 (영어 · 선택) — 원형 단어가 들어가면 빈칸 문제로도 나와요"))
        val etExEn = editBox("예: The judge made a fair decision.", InputType.TYPE_CLASS_TEXT)
        body.addView(etExEn)
        body.addView(fieldLabel("예문 해석 (한글 · 선택)"))
        val etExKo = editBox("예: 판사님이 공정한 판결을 내렸어요.", InputType.TYPE_CLASS_TEXT)
        body.addView(etExKo)
        body.addView(fieldLabel("암기 팁 (선택)"))
        val etTip = editBox("예: e를 빼고 judging!", InputType.TYPE_CLASS_TEXT)
        body.addView(etTip)
        body.addView(Ui.text(this, "저장하면 시트 Words 탭에 들어가고, 아이들 앱 단어장·퀴즈와 시험지 PDF 에 자동으로 합쳐져요. 같은 단어가 이미 있으면 그 단어를 바꿔요.", 12f, R.color.text_secondary).apply {
            setPadding(0, dp(8), 0, 0)
            setLineSpacing(dp(2).toFloat(), 1.12f)
        })

        formDialog("단어 추가", body) { d ->
            val date = etDate.text.toString().trim()
            val word = etWord.text.toString().replace(Regex("\\s+"), " ").trim()
            val mean = etMean.text.toString().trim()
            if (!validDateStr(date)) {
                toast("날짜는 YYYY-MM-DD 형식으로 넣어 주세요")
                return@formDialog
            }
            if (word.isEmpty()) {
                toast("영단어를 넣어 주세요")
                return@formDialog
            }
            if (mean.isEmpty()) {
                toast("뜻(한글)을 넣어 주세요")
                return@formDialog
            }
            val pos = etPos.text.toString().trim()
            val exEn = etExEn.text.toString().trim()
            val exKo = etExKo.text.toString().trim()
            val tip = etTip.text.toString().trim()
            val id = OptimisticLogic.newClientId("w")
            val nowIso = OptimisticLogic.nowIso()
            val rw = RemoteWord(id = id, date = date, word = word, pos = pos, meaning = mean, exEn = exEn, exKo = exKo, tip = tip, createdAt = nowIso)
            val obj = JSONObject()
                .put("id", id).put("date", date).put("word", word).put("pos", pos).put("meaning", mean)
                .put("exEn", exEn).put("exKo", exKo).put("tip", tip).put("createdAt", nowIso)
            d.dismiss()
            // Optimistic: 즉시 단어장·시험지 대상 수에 반영
            val prevWords = remoteWords
            remoteWords = WordsLogic.upsertRemote(remoteWords, rw)
            applyExamWords()
            renderStudy()
            optimisticWrite(
                errLabel = "단어 저장 실패",
                okMessage = "단어를 추가했어요",
                apply = {},
                request = { ParentsApi.saveWord(obj) },
                onSuccess = { saved ->
                    if (saved != null) {
                        remoteWords = WordsLogic.upsertRemote(remoteWords, saved)
                        applyExamWords()
                        if (currentScreen == SCR_STUDY) renderStudy()
                    }
                    val snap = remoteWords
                    io.execute { ParentCacheStore.saveWords(this@MainActivity, snap) }
                },
                onRollback = {
                    remoteWords = prevWords
                    applyExamWords()
                    if (currentScreen == SCR_STUDY) renderStudy()
                }
            )
        }
    }

    /** v1.4: 시트 Words 의 단어 삭제 — Optimistic 제거 후 백그라운드 deleteWord (기본 28단어는 대상 아님) */
    private fun askDeleteWord(w: RemoteWord) {
        confirmDialog(
            "단어 삭제",
            "'${w.word}' (${w.meaning.ifBlank { "뜻 없음" }}) 단어를 삭제할까요?\n시트 Words 탭에서 지워지고 아이들 앱·시험지 목록에서도 빠져요.\n※ 기본 28단어(앱 내장)는 삭제 대상이 아니에요.",
            "삭제"
        ) {
            val prevWords = remoteWords
            remoteWords = WordsLogic.deleteRemote(remoteWords, w.id, w.word)
            applyExamWords()
            renderStudy()
            optimisticWrite(
                errLabel = "단어 삭제 실패",
                okMessage = "단어를 삭제했어요",
                apply = {},
                request = { ParentsApi.deleteWord(w.id) },
                onSuccess = {
                    val snap = remoteWords
                    io.execute { ParentCacheStore.saveWords(this@MainActivity, snap) }
                },
                onRollback = {
                    remoteWords = prevWords
                    applyExamWords()
                    if (currentScreen == SCR_STUDY) renderStudy()
                }
            )
        }
    }

    private fun examSpanLabel(): String = if (examWords.isEmpty()) {
        "$EXAM_FULL_START ~ $EXAM_FULL_END"
    } else {
        val ds = examWords.map { it.date }.filter { validDateStr(it) }
        "${ds.minOrNull() ?: EXAM_FULL_START} ~ ${ds.maxOrNull() ?: EXAM_FULL_END}"
    }

    private fun buildExamCard(col: LinearLayout) {
        val examCard = card(18, 14)
        examCard.addView(Ui.text(this, "📄 시험지 PDF 만들기", 19.5f, R.color.green_900, true))
        examCard.addView(Ui.text(this, "기간에 속한 단어로 랜덤 10문제 × 10점 (100점 만점) · 워드뱅크 없음 · 모든 문항 [한글 해석] · 주관식 (첫 글자, 글자 수) 힌트 · 원형 단어만 출제", 12f, R.color.text_secondary).apply {
            setPadding(0, dp(3), 0, 0)
        })
        examSpanTv = Ui.text(this, examSpanCaption(), 12f, R.color.text_muted).apply {
            setPadding(0, dp(2), 0, 0)
        }
        examCard.addView(examSpanTv)

        // 빠른 선택 — 전체 28개 · 최근 7일 · 최근 14일 · 직접 선택
        val quickRow = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val quickBox = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (q in listOf("전체 28개", "최근 7일", "최근 14일", "직접 선택")) {
            val b = Ui.button(this, q, 12.5f, R.color.green_100, R.color.green_700, 0, 10, 11, 7) { applyExamQuick(q) }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.marginEnd = dp(6)
            quickBox.addView(b, lp)
        }
        quickRow.addView(quickBox)
        addV(examCard, quickRow, 8)

        examCard.addView(fieldLabel("기간 — 시작일 ~ 종료일 (눌러서 달력 선택)"))
        examStartEt = editBox("YYYY-MM-DD", InputType.TYPE_CLASS_TEXT, examStart)
        attachDatePicker(examStartEt)
        examEndEt = editBox("YYYY-MM-DD", InputType.TYPE_CLASS_TEXT, examEnd)
        attachDatePicker(examEndEt)
        val dateWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateExamCount()
            }
        }
        examStartEt.addTextChangedListener(dateWatcher)
        examEndEt.addTextChangedListener(dateWatcher)
        val dateRow = hRow()
        dateRow.addView(examStartEt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        dateRow.addView(Ui.text(this, " ~ ", 15f, R.color.text_secondary, true).apply { setPadding(dp(4), 0, dp(4), 0) })
        dateRow.addView(examEndEt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addV(examCard, dateRow, 0)

        examCountTv = Ui.text(this, "", 14.5f, R.color.green_700, true).apply { setPadding(0, dp(8), 0, 0) }
        examCard.addView(examCountTv)

        examCard.addView(fieldLabel("대상 아이 (학년별 난이도 자동)"))
        examPill = PillStrip(this, K.KIDS, K.KIDS, examKid, small = true) { v ->
            examKid = v
            updateExamCount()
        }
        examCard.addView(examPill.root)
        examGradeTv = Ui.text(this, "", 13.5f, R.color.text_primary, true).apply { setPadding(0, dp(6), 0, 0) }
        examCard.addView(examGradeTv)

        examMakeBtn = Ui.button(this, "📄 시험지 PDF 만들기", 15f, R.color.green_600, R.color.white, 0, 12, 14, 12) {
            makeExamPdf()
        }
        addV(examCard, examMakeBtn, 10)
        examCard.addView(Ui.text(this, "저장: 다운로드 폴더 (영단어_시험지_이름_학년_날짜.pdf) · 공유 / 인쇄로 카카오톡·프린터로 보내요", 11.5f, R.color.text_muted).apply {
            setPadding(0, dp(6), 0, 0)
        })

        examResultBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addV(examCard, examResultBox, 0)

        addV(col, examCard, 22)
        updateExamCount()
    }

    /** 기간 · 대상 아이가 바뀔 때마다 대상 단어 수와 학년 난이도를 실시간 표시 */
    private fun updateExamCount() {
        if (!::examCountTv.isInitialized || !::examGradeTv.isInitialized) return
        val kid = examKid
        val level = examLevelFor(kid)
        examGradeTv.text = "$kid → ${level.grade} 난이도 · ${level.desc}"
        if (examWords.isEmpty()) {
            examCountTv.text = "단어 데이터(words28.json)를 읽지 못했어요"
            examCountTv.setTextColor(color(R.color.red_600))
            return
        }
        val s = examStartEt.text.toString().trim()
        val e = examEndEt.text.toString().trim()
        if (!validDateStr(s) || !validDateStr(e)) {
            examCountTv.text = "날짜를 YYYY-MM-DD 형식으로 넣어 주세요"
            examCountTv.setTextColor(color(R.color.red_600))
            return
        }
        if (s > e) {
            examCountTv.text = "시작일이 종료일보다 늦어요"
            examCountTv.setTextColor(color(R.color.red_600))
            return
        }
        val n = wordsInRange(examWords, s, e).size
        if (n == 0) {
            examCountTv.text = "이 기간에는 단어가 없어요 (단어 날짜 ${examSpanLabel()})"
            examCountTv.setTextColor(color(R.color.red_600))
            return
        }
        val qn = Math.min(EXAM_MAX_QUESTIONS, n)
        examCountTv.setTextColor(color(R.color.green_700))
        examCountTv.text = "대상 단어 ${n}개 → ${qn}문제 × ${EXAM_POINTS_PER_Q}점 = ${qn * EXAM_POINTS_PER_Q}점 만점"
    }

    private fun applyExamQuick(q: String) {
        if (q == "직접 선택") {
            val start0 = examStartEt.text.toString().trim().let { if (validDateStr(it)) it else EXAM_FULL_START }
            pickExamDate(start0) { picked ->
                examStartEt.setText(picked)
                val curEnd = examEndEt.text.toString().trim()
                if (!validDateStr(curEnd) || curEnd < picked) {
                    examEndEt.setText(picked)
                } else {
                    updateExamCount()
                }
                val end0 = examEndEt.text.toString().trim().let { if (validDateStr(it)) it else picked }
                pickExamDate(end0) { e2 -> examEndEt.setText(e2) }
            }
            return
        }
        val (s, e) = examQuickRange(q, Ui.todayStr(), examWords)
        examStartEt.setText(s)
        examEndEt.setText(e)
        updateExamCount()
    }

    private fun pickExamDate(initial: String, onPick: (String) -> Unit) {
        val d = try {
            LocalDate.parse(initial.trim())
        } catch (_: Throwable) {
            LocalDate.now(K.KST)
        }
        DatePickerDialog(this, { _, y, m, dd ->
            onPick(String.format(Locale.KOREA, "%04d-%02d-%02d", y, m + 1, dd))
        }, d.year, d.monthValue - 1, d.dayOfMonth).show()
    }

    /** 시험지 만들기 — 랜덤 10문제(기간 단어가 10개 미만이면 그만큼) → A4 PDF 2쪽 → 다운로드 저장 */
    private fun makeExamPdf() {
        if (examWords.isEmpty()) {
            toast("단어 데이터를 읽지 못했어요")
            return
        }
        val s = examStartEt.text.toString().trim()
        val e = examEndEt.text.toString().trim()
        if (!validDateStr(s) || !validDateStr(e)) {
            toast("날짜는 YYYY-MM-DD 형식으로 넣어 주세요")
            return
        }
        if (s > e) {
            toast("시작일이 종료일보다 늦어요")
            return
        }
        if (wordsInRange(examWords, s, e).isEmpty()) {
            toast("이 기간에는 단어가 없어요")
            return
        }
        val kid = examKid
        examMakeBtn.isEnabled = false
        examMakeBtn.alpha = 0.6f
        val seed = System.nanoTime() xor java.util.Random().nextLong()
        toast("시험지 PDF 만드는 중…")
        io.execute {
            val r = runCatching {
                val paper = generateExam(examWords, kid, s, e, seed)
                val bytes = ExamPdf.build(paper)
                val name = examFileName(paper.kid, paper.grade, Ui.todayStr())
                val saved = ExamPdf.save(this, name, bytes)
                Triple(paper, bytes, saved)
            }
            handler.post {
                if (isFinishing || isDestroyed) return@post
                examMakeBtn.isEnabled = true
                examMakeBtn.alpha = 1f
                r.onSuccess { (paper, bytes, saved) ->
                    examLastPaper = paper
                    examLastBytes = bytes
                    examLastSaved = saved
                    renderExamResult(paper, saved)
                    toast("시험지 PDF 저장 완료 · ${saved.location}")
                }.onFailure { ex ->
                    toast("시험지 PDF 만들기 실패: ${ex.message ?: ex.javaClass.simpleName}")
                }
            }
        }
    }

    private fun renderExamResult(paper: ExamPaper, saved: ExamPdf.SavedPdf) {
        examResultBox.removeAllViews()
        addDivider(examResultBox, 12, 10)
        examResultBox.addView(Ui.text(this, "✅ 시험지 저장 완료", 16.5f, R.color.green_900, true))
        examResultBox.addView(Ui.text(this, "${paper.kid} · ${paper.grade} · ${paper.count}문제 × ${EXAM_POINTS_PER_Q}점 (만점 ${paper.totalPoints}점) · ${paper.start} ~ ${paper.end} (${paper.poolCount}단어 중 랜덤)", 12.5f, R.color.text_secondary).apply {
            setPadding(0, dp(3), 0, 0)
        })
        examResultBox.addView(Ui.text(this, "📁 ${saved.location}", 13f, R.color.green_700, true).apply {
            setPadding(0, dp(6), 0, 0)
        })
        examResultBox.addView(Ui.text(this, saved.fileName, 11.5f, R.color.text_muted).apply {
            setPadding(0, dp(2), 0, 0)
        })
        val ansLine = paper.questions.joinToString(" · ") { "${it.no} ${examAnswerDisplay(it)}" }
        examResultBox.addView(Ui.text(this, "정답: $ansLine", 12.5f, R.color.text_primary).apply {
            setPadding(0, dp(8), 0, 0)
        })

        val btnRow = hRow()
        btnRow.addView(Ui.button(this, "📤 공유 / 인쇄", 13.5f, R.color.green_600, R.color.white, 0, 11, 12, 9) { shareExam() })
        val pBtn = Ui.button(this, "🖨️ 인쇄", 13.5f, R.color.green_100, R.color.green_700, 0, 11, 12, 9) { printExam() }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.marginStart = dp(6)
        btnRow.addView(pBtn, lp)
        addV(examResultBox, btnRow, 10)

        val again = Ui.button(this, "🔄 다른 문제로 다시 만들기", 13f, R.color.green_100, R.color.green_700, 0, 11, 12, 8) { makeExamPdf() }
        addV(examResultBox, again, 6)
        examResultBox.addView(Ui.text(this, "공유 / 인쇄 → 카카오톡·드라이브·프린터 앱으로 2쪽 PDF 를 보내요. 다시 만들면 같은 기간에서 새로운 랜덤 문제가 나와요.", 11.5f, R.color.text_muted).apply {
            setPadding(0, dp(5), 0, 0)
        })
    }

    private fun shareExam() {
        val saved = examLastSaved ?: return
        try {
            startActivity(ExamPdf.shareIntent(this, saved))
        } catch (e: Throwable) {
            toast("공유할 앱을 찾지 못했어요: ${e.message ?: ""}")
        }
    }

    private fun printExam() {
        val saved = examLastSaved ?: return
        val bytes = examLastBytes ?: return
        try {
            ExamPdf.print(this, saved, bytes)
        } catch (e: Throwable) {
            toast("인쇄를 열지 못했어요: ${e.message ?: ""}")
        }
    }

    private fun renderStudy() {
        updateExamCount()
        val v = vac ?: return
        val logs = filterStudyLogs(v.studyLogs, studyDate, studyKid)
        val totalSec = logs.sumOf { it.seconds }
        val totalChips = logs.sumOf { it.chips }
        studySummaryTv.text = if (logs.isEmpty()) "이 날 공부 기록 없음"
        else "${logs.size}명 · 총 ${fmtStudyTime(totalSec)} · 보상 ${fmtNum(totalChips)}칩"

        studyBox.removeAllViews()
        if (logs.isEmpty()) {
            val c = card(18, 14)
            c.addView(Ui.text(this, "이 날짜에는 영단어 공부 기록이 없어요.", 14.5f, R.color.text_primary, true))
            c.addView(Ui.text(this, "'＋ 추가'로 공부 시간을 직접 남기면 보상 칩(30분당 500칩)과 밤 9시 정산 상태를 관리할 수 있어요.", 12.5f, R.color.text_secondary).apply {
                setPadding(0, dp(4), 0, 0)
            })
            studyBox.addView(c)
            return
        }
        for (log in logs) {
            val c = card(18, 14)
            val top = hRow()
            top.addView(avatarView(log.kid, 42))
            val nc = vCol()
            nc.setPadding(dp(10), 0, dp(6), 0)
            nc.addView(Ui.text(this, log.kid, 17.5f, R.color.text_primary, true))
            nc.addView(Ui.text(this, Ui.dateLabel(log.date), 12.5f, R.color.text_secondary))
            top.addView(nc, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val b = Ui.badge(
                this,
                if (log.settled) R.color.green_100 else R.color.amber_100,
                if (log.settled) R.color.green_700 else R.color.warn_text
            )
            b.text = if (log.settled) "밤 9시 정산완료 ✓" else "매일 밤 9시 정산 예정"
            top.addView(b)
            c.addView(top)

            c.addView(Ui.text(this, "공부 시간 ${fmtStudyTime(log.seconds)}", 20f, R.color.green_900, true).apply {
                setPadding(0, dp(10), 0, 0)
            })
            c.addView(Ui.text(this, "보상 칩 ${fmtNum(log.chips)}칩 (30분당 500칩)", 15f, R.color.green_700, true).apply {
                setPadding(0, dp(3), 0, 0)
            })
            c.addView(Ui.text(this, "최근 수정 ${fmtIsoDateTime(log.updatedAt)}", 12f, R.color.text_muted).apply {
                setPadding(0, dp(3), 0, 0)
            })

            val btnRow = hRow()
            btnRow.addView(smallActionBtn("수정") { showStudyDialog(log) })
            val del = dangerActionBtn("삭제") { askDeleteStudy(log) }
            val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            dlp.marginStart = dp(6)
            btnRow.addView(del, dlp)
            addV(c, btnRow, 8)

            addV(studyBox, c, 8)
        }
    }

    private fun askDeleteStudy(log: StudyLogRec) {
        confirmDialog(
            "공부 기록 삭제",
            "${log.kid} · ${log.date} · ${fmtStudyTime(log.seconds)} · 보상 ${fmtNum(log.chips)}칩\n이 기록을 삭제할까요?\n되돌릴 수 없어요.",
            "삭제"
        ) {
            optimisticWrite(
                errLabel = "삭제 실패",
                okMessage = "삭제했어요",
                apply = { vac?.let { vac = OptimisticLogic.deleteStudyLog(it, log.date, log.kid) } },
                request = { ParentsApi.deleteStudyLog(log.date, log.kid) }
            )
        }
    }

    private fun showStudyDialog(edit: StudyLogRec?) {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        var selKid = edit?.kid ?: (if (studyKid != K.ALL) studyKid else K.KIDS[0])

        body.addView(fieldLabel("아이"))
        val kidStrip = PillStrip(this, K.KIDS, K.KIDS, selKid, small = true) { v -> selKid = v }
        body.addView(kidStrip.root)

        body.addView(fieldLabel("날짜"))
        val etDate = editBox("YYYY-MM-DD", InputType.TYPE_CLASS_TEXT, edit?.date ?: studyDate)
        attachDatePicker(etDate)
        body.addView(etDate)

        val sec0 = edit?.seconds ?: 0
        body.addView(fieldLabel("공부 시간 — 분"))
        val etMin = editBox("분", InputType.TYPE_CLASS_NUMBER, (sec0 / 60).toString())
        body.addView(etMin)
        body.addView(fieldLabel("공부 시간 — 초 (0~59)"))
        val etSec = editBox("초", InputType.TYPE_CLASS_NUMBER, (sec0 % 60).toString())
        body.addView(etSec)

        val preview = Ui.text(this, "", 15f, R.color.green_700, true).apply { setPadding(0, dp(10), 0, 0) }
        body.addView(preview)
        fun calcSec(): Int {
            val m = etMin.text.toString().trim().toIntOrNull() ?: 0
            val s = etSec.text.toString().trim().toIntOrNull() ?: 0
            return Math.max(0, m) * 60 + Math.max(0, s)
        }
        fun refreshPreview() {
            val sec = calcSec()
            preview.text = "보상 칩 ${fmtNum(studyChips(sec))}칩 · ${fmtStudyTime(sec)} (30분당 500칩)"
        }
        val w = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { refreshPreview() }
        }
        etMin.addTextChangedListener(w)
        etSec.addTextChangedListener(w)
        refreshPreview()

        body.addView(fieldLabel("정산 상태"))
        val defaultSettled = edit?.settled ?: studyAutoSettled(edit?.date ?: studyDate, System.currentTimeMillis())
        val cbSettled = checkBox("정산완료 표시 (매일 밤 9시 정산완료 배지)", defaultSettled)
        body.addView(cbSettled)
        body.addView(Ui.text(this, "밤 9시가 지난 날짜(또는 오늘 9시 이후)는 '정산완료'가 기본으로 켜져요. 지난 날 기록도 필요하면 끌 수 있어요.", 12f, R.color.text_secondary).apply {
            setPadding(0, dp(2), 0, 0)
        })

        formDialog(if (edit == null) "영단어 공부 기록 추가" else "영단어 공부 기록 수정", body) { d ->
            val date = etDate.text.toString().trim()
            if (!validDateStr(date)) {
                toast("날짜는 YYYY-MM-DD 형식으로 넣어 주세요")
                return@formDialog
            }
            val m = etMin.text.toString().trim().toIntOrNull() ?: -1
            val s = etSec.text.toString().trim().toIntOrNull() ?: 0
            if (m < 0 || s < 0 || s > 59) {
                toast("공부 시간은 0 이상 숫자, 초는 0~59 로 넣어 주세요")
                return@formDialog
            }
            val seconds = m * 60 + s
            if (seconds <= 0) {
                toast("공부 시간을 1초 이상으로 넣어 주세요")
                return@formDialog
            }
            if (seconds > 86400) {
                toast("하루(24시간)를 넘을 수 없어요")
                return@formDialog
            }
            val settled = cbSettled.isChecked
            val chips = studyChips(seconds)
            val nowIso = OptimisticLogic.nowIso()
            val obj = JSONObject()
                .put("date", date)
                .put("kid", selKid)
                .put("seconds", seconds)
                .put("chips", chips)
                .put("settled", settled)
            val isNew = edit == null
            d.dismiss()
            optimisticWrite(
                errLabel = "저장 실패",
                okMessage = if (isNew) "공부 기록을 추가했어요" else "수정했어요",
                apply = {
                    val cur = vac
                    if (cur != null) {
                        vac = OptimisticLogic.upsertStudyLog(cur, StudyLogRec(date = date, kid = selKid, seconds = seconds, chips = chips, settled = settled, updatedAt = nowIso))
                    }
                },
                request = { ParentsApi.saveStudyLog(obj) }
            )
        }
    }

    /* ═════════════════════════ 6탭 · 가족 스케줄 ═════════════════════════ */

    private fun buildScheduleScreen() {
        val col = newScreen(SCR_SCHEDULE)
        addTopBar(col, "가족 스케줄")
        addStatusLine(col)
        addV(col, Ui.text(this, "FamilySchedule 시트와 실시간 공유 — 아이들 앱에도 같은 일정이 보여요.", 12.5f, R.color.text_secondary), 4)

        val nav = hRow()
        nav.addView(Ui.button(this, "◀", 15f, R.color.green_100, R.color.green_700, 0, 12, 14, 8) { moveSchedMonth(-1) })
        schedMonthTv = Ui.text(this, "", 19f, R.color.green_900, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        nav.addView(schedMonthTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val todayBtn = Ui.button(this, "오늘", 13.5f, R.color.white, R.color.green_700, R.color.green_200, 12, 11, 8) { gotoSchedToday() }
        val tlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        tlp.marginEnd = dp(6)
        nav.addView(todayBtn, tlp)
        nav.addView(Ui.button(this, "▶", 15f, R.color.green_100, R.color.green_700, 0, 12, 14, 8) { moveSchedMonth(1) })
        addV(col, nav, 8)

        // 월간 달력 카드
        val calCard = card(20, 10)
        schedGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addV(calCard, schedGrid, 2)
        addV(col, calCard, 6)

        // 사람 필터 칩: 전체 / 가족 / 이산 / 이서 / 이설 / 이수 / 이솔
        schedWhoStrip = PillStrip(this, K.SCHEDULE_FILTERS, K.SCHEDULE_FILTERS, schedWho) { v ->
            schedWho = v
            renderSchedule()
        }
        addV(col, schedWhoStrip.root, 6)

        val dayHead = hRow()
        schedDayTv = Ui.text(this, "", 17.5f, R.color.text_primary, true)
        dayHead.addView(schedDayTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        dayHead.addView(Ui.button(this, "＋ 일정 추가", 13.5f, R.color.green_600, R.color.white, 0, 12, 12, 8) {
            showScheduleDialog(null)
        })
        addV(col, dayHead, 10)

        schedListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addV(col, schedListBox, 6)

        addV(col, Ui.text(this, "다가오는 일정", 17.5f, R.color.text_primary, true), 14)
        schedUpcomingBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addV(col, schedUpcomingBox, 6)
    }

    private fun moveSchedMonth(delta: Int) {
        var y = schedYear
        var m = schedMonth + delta
        if (m < 1) {
            m = 12
            y -= 1
        } else if (m > 12) {
            m = 1
            y += 1
        }
        schedYear = y
        schedMonth = m
        renderSchedule()
    }

    private fun gotoSchedToday() {
        val now = LocalDate.now(K.KST)
        schedYear = now.year
        schedMonth = now.monthValue
        schedSelectedDate = now.toString()
        renderSchedule()
    }

    private fun renderSchedule() {
        schedMonthTv.text = String.format(Locale.KOREA, "%d년 %d월", schedYear, schedMonth)
        val v = vac
        val schedules = v?.schedules ?: emptyList()
        val today = Ui.todayStr()

        // 날짜별 색 점 (필터 적용)
        val dots = HashMap<String, ArrayList<Int>>()
        for (s in schedules) {
            if (!scheduleMatchesWho(s, schedWho)) continue
            for (d in scheduleDatesInMonth(s, schedYear, schedMonth)) {
                dots.getOrPut(d) { ArrayList() }.add(parseHexColor(s.color))
            }
        }

        // ── 월간 달력 그리드 ──
        schedGrid.removeAllViews()
        val wdRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val wds = listOf("일", "월", "화", "수", "목", "금", "토")
        for (i in wds.indices) {
            val tv = Ui.text(
                this, wds[i], 12.5f,
                if (i == 0) R.color.red_600 else if (i == 6) R.color.blue_600 else R.color.text_secondary, true
            ).apply { gravity = Gravity.CENTER }
            wdRow.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        schedGrid.addView(wdRow)
        val cells = buildMonthCells(schedYear, schedMonth)
        var idx = 0
        while (idx < cells.size) {
            val week = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until 7) {
                val d = cells[idx + c]
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, dp(4), 0, dp(2))
                }
                if (d == null) {
                    week.addView(cell, LinearLayout.LayoutParams(0, dp(50), 1f))
                    continue
                }
                val ds = d.toString()
                val sel = ds == schedSelectedDate
                val isToday = ds == today
                val num = Ui.text(
                    this, d.dayOfMonth.toString(), 15f,
                    if (sel) R.color.white else if (c == 0) R.color.red_600 else if (c == 6) R.color.blue_600 else R.color.text_primary,
                    sel || isToday
                ).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(9), dp(3), dp(9), dp(3))
                    background = when {
                        sel -> Ui.pillBg(this@MainActivity, R.color.green_600, 999, 0)
                        isToday -> Ui.pillBg(this@MainActivity, R.color.green_100, 999, R.color.green_600)
                        else -> null
                    }
                }
                cell.addView(num)
                val dotRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                val list = dots[ds] ?: emptyList()
                val shown = list.take(4)
                for (ci in shown.indices) {
                    val dv = Ui.dotView(this, shown[ci], 6)
                    val lp = LinearLayout.LayoutParams(dp(6), dp(6))
                    lp.marginStart = if (ci == 0) 0 else dp(2)
                    dotRow.addView(dv, lp)
                }
                cell.addView(dotRow)
                cell.isClickable = true
                cell.setOnClickListener {
                    schedSelectedDate = ds
                    renderSchedule()
                }
                week.addView(cell, LinearLayout.LayoutParams(0, dp(50), 1f))
            }
            schedGrid.addView(week)
            idx += 7
        }

        // ── 선택 날짜 일정 ──
        val dayList = schedulesOnDate(schedules, schedSelectedDate, schedWho)
        schedDayTv.text = "${Ui.dateLabel(schedSelectedDate)} 일정 ${dayList.size}건"
        schedListBox.removeAllViews()
        if (v == null) {
            schedListBox.addView(Ui.text(this, "불러오는 중…", 13.5f, R.color.text_secondary))
        } else if (dayList.isEmpty()) {
            schedListBox.addView(Ui.text(this, "이 날짜에는 일정이 없어요 — '＋ 일정 추가'로 새 일정을 넣어 보세요.", 13.5f, R.color.text_secondary).apply {
                setPadding(0, dp(8), 0, dp(8))
            })
        } else {
            for (s in dayList) schedListBox.addView(buildScheduleCard(s, withDate = false, selectOnClick = false))
        }

        // ── 다가오는 일정 (오늘 이후) ──
        schedUpcomingBox.removeAllViews()
        val upcoming = upcomingSchedules(schedules, today, schedWho, 12)
        val shownIds = dayList.map { it.id }.toSet()
        val rest = upcoming.filter { it.id !in shownIds }
        if (v == null) {
            schedUpcomingBox.addView(Ui.text(this, "불러오는 중…", 13.5f, R.color.text_secondary))
        } else if (rest.isEmpty()) {
            schedUpcomingBox.addView(Ui.text(this, "다가오는 일정이 없어요.", 13.5f, R.color.text_secondary).apply { setPadding(0, dp(6), 0, dp(6)) })
        } else {
            for (s in rest) schedUpcomingBox.addView(buildScheduleCard(s, withDate = true, selectOnClick = true))
        }
    }

    private fun buildScheduleCard(s: ScheduleRec, withDate: Boolean, selectOnClick: Boolean): LinearLayout {
        val c = card(18, 12)
        if (selectOnClick) {
            c.isClickable = true
            c.setOnClickListener {
                val d = try {
                    LocalDate.parse(s.date)
                } catch (_: Throwable) {
                    null
                }
                schedSelectedDate = s.date
                if (d != null) {
                    schedYear = d.year
                    schedMonth = d.monthValue
                }
                renderSchedule()
            }
        }
        val row1 = hRow(Gravity.TOP)
        val dot = Ui.dotView(this, parseHexColor(s.color), 12)
        row1.addView(dot, LinearLayout.LayoutParams(dp(12), dp(12)).apply {
            topMargin = dp(5)
            marginEnd = dp(8)
        })
        val timeBadge = Ui.badge(this, if (s.time.isNotEmpty()) R.color.green_100 else R.color.gray_100, if (s.time.isNotEmpty()) R.color.green_700 else R.color.text_secondary, 12.5f)
        timeBadge.text = scheduleTimeLabel(s)
        row1.addView(timeBadge)
        val titleTv = Ui.text(this, s.title, 16.5f, R.color.text_primary, true).apply {
            setPadding(dp(8), 0, dp(6), 0)
            maxLines = 2
        }
        row1.addView(titleTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val whoBadge = Ui.badge(this, R.color.amber_100, R.color.warn_text)
        whoBadge.text = s.who
        row1.addView(whoBadge)
        c.addView(row1)

        val dateTxt = when {
            withDate && validDateStr(s.endDate) && s.endDate != s.date -> "${Ui.dateLabel(s.date)} ~ ${Ui.dateLabel(s.endDate)}"
            withDate -> Ui.dateLabel(s.date)
            validDateStr(s.endDate) && s.endDate != s.date -> "${s.date} ~ ${s.endDate}"
            else -> ""
        }
        val metaParts = ArrayList<String>()
        if (dateTxt.isNotEmpty()) metaParts.add(dateTxt)
        if (s.memo.isNotBlank()) metaParts.add(s.memo)
        if (metaParts.isNotEmpty()) {
            c.addView(Ui.text(this, metaParts.joinToString(" · "), 13.5f, R.color.text_secondary).apply {
                setPadding(0, dp(6), 0, 0)
            })
        }
        if (s.createdBy.isNotEmpty()) {
            c.addView(Ui.text(this, "입력: ${s.createdBy} · ${fmtIsoDateTime(s.updatedAt)}", 12f, R.color.text_muted).apply {
                setPadding(0, dp(3), 0, 0)
            })
        }

        val btnRow = hRow()
        btnRow.addView(smallActionBtn("수정") { showScheduleDialog(s) })
        val del = dangerActionBtn("삭제") { askDeleteSchedule(s) }
        val dlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dlp.marginStart = dp(6)
        btnRow.addView(del, dlp)
        addV(c, btnRow, 8)

        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(6)
        c.layoutParams = lp
        return c
    }

    private fun askDeleteSchedule(s: ScheduleRec) {
        confirmDialog(
            "일정 삭제",
            "${s.title}\n${s.date}${if (s.time.isNotEmpty()) " ${s.time}" else ""} · ${s.who}\n이 일정을 삭제할까요?\n되돌릴 수 없어요. (가족 모두에게서 사라져요)",
            "삭제"
        ) {
            optimisticWrite(
                errLabel = "삭제 실패",
                okMessage = "삭제했어요",
                apply = { vac?.let { vac = OptimisticLogic.deleteSchedule(it, s.id) } },
                request = { ParentsApi.deleteSchedule(s.id) }
            )
        }
    }

    private fun showScheduleDialog(edit: ScheduleRec?) {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        var selWho = edit?.who ?: "가족전체"
        var selColor = edit?.color ?: K.SCHEDULE_COLORS[0]
        if (K.SCHEDULE_COLORS.indexOf(selColor) < 0) selColor = K.SCHEDULE_COLORS[0]

        body.addView(fieldLabel("제목"))
        val etTitle = editBox("예: 치과 예약 · 가족 저녁", InputType.TYPE_CLASS_TEXT, edit?.title ?: "")
        body.addView(etTitle)

        body.addView(fieldLabel("날짜"))
        val etDate = editBox("YYYY-MM-DD", InputType.TYPE_CLASS_TEXT, edit?.date ?: schedSelectedDate)
        attachDatePicker(etDate)
        body.addView(etDate)

        body.addView(fieldLabel("종료일 (선택 — 여러 날 일정, 길게 누르면 지워져요)"))
        val etEnd = editBox("YYYY-MM-DD (비워 두면 하루 일정)", InputType.TYPE_CLASS_TEXT, edit?.endDate ?: "")
        attachDatePicker(etEnd)
        etEnd.setOnLongClickListener {
            etEnd.setText("")
            true
        }
        body.addView(etEnd)

        // v1.5: 시작 시간 — 수기 입력 대신 탭하면 TimePickerDialog(선택 시 HH:mm 자동 입력) + 옆에 「하루 종일」(비우기) 버튼
        body.addView(fieldLabel("시작 시간 (선택 · 눌러서 고르기)"))
        val etTime = editBox("시간 선택 (비면 종일)", InputType.TYPE_CLASS_TEXT, normalizeTimeInput(edit?.time ?: ""))
        etTime.isFocusable = false
        etTime.isFocusableInTouchMode = false
        etTime.isClickable = true
        val allDayBtn = smallActionBtn("하루 종일") {}
        fun paintAllDay() {
            val allDay = etTime.text.toString().trim().isEmpty()
            allDayBtn.background = Ui.pillBg(this@MainActivity, if (allDay) R.color.green_600 else R.color.green_100, 9, 0)
            allDayBtn.setTextColor(color(if (allDay) R.color.white else R.color.green_700))
        }
        fun pickTime() {
            try {
                val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                imm?.hideSoftInputFromWindow(etTime.windowToken, 0)
            } catch (_: Throwable) {
            }
            val cur = normalizeTimeInput(etTime.text.toString())
            val now = java.time.LocalTime.now()
            val hh: Int
            val mm: Int
            if (cur.length == 5) {
                hh = cur.substring(0, 2).toIntOrNull() ?: now.hour
                mm = cur.substring(3, 5).toIntOrNull() ?: 0
            } else {
                hh = now.hour
                mm = (now.minute / 5) * 5
            }
            try {
                TimePickerDialog(this@MainActivity, { _, h, m ->
                    etTime.setText(String.format(Locale.KOREA, "%02d:%02d", h, m))
                    paintAllDay()
                }, hh, mm, DateFormat.is24HourFormat(this@MainActivity)).show()
            } catch (_: Throwable) {
            }
        }
        etTime.setOnClickListener { pickTime() }
        allDayBtn.setOnClickListener {
            etTime.setText("")
            paintAllDay()
        }
        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        timeRow.addView(etTime, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(allDayBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        paintAllDay()
        body.addView(timeRow)

        body.addView(fieldLabel("대상"))
        val whoStrip = PillStrip(this, K.SCHEDULE_WHOS, K.SCHEDULE_WHOS, selWho, small = true) { v -> selWho = v }
        body.addView(whoStrip.root)

        body.addView(fieldLabel("색깔 (달력 점 색)"))
        val colorRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        body.addView(colorRow)
        fun renderColors() {
            colorRow.removeAllViews()
            for (hex in K.SCHEDULE_COLORS) {
                val on = hex == selColor
                val v = View(this).apply {
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(parseHexColor(hex))
                        if (on) setStroke(dp(3), color(R.color.text_primary))
                    }
                    setOnClickListener {
                        selColor = hex
                        renderColors()
                    }
                }
                val lp = LinearLayout.LayoutParams(dp(30), dp(30))
                lp.marginEnd = dp(8)
                lp.topMargin = dp(4)
                lp.bottomMargin = dp(4)
                colorRow.addView(v, lp)
            }
        }
        renderColors()

        body.addView(fieldLabel("메모 (선택)"))
        val etMemo = editBox("예: 유치원 3시 픽업", InputType.TYPE_CLASS_TEXT, edit?.memo ?: "")
        body.addView(etMemo)

        body.addView(Ui.text(this, "저장하면 FamilySchedule 시트에 바로 반영되고, 가족 모두의 앱에 실시간으로 보여요.", 12.5f, R.color.text_secondary).apply {
            setPadding(0, dp(8), 0, 0)
        })

        formDialog(if (edit == null) "일정 추가" else "일정 수정", body) { d ->
            val title = etTitle.text.toString().replace("\\s+".toRegex(), " ").trim()
            val date = etDate.text.toString().trim()
            val end = etEnd.text.toString().trim()
            var time = etTime.text.toString().trim()
            if (title.isEmpty()) {
                toast("일정 제목을 넣어 주세요")
                return@formDialog
            }
            if (!validDateStr(date)) {
                toast("날짜는 YYYY-MM-DD 형식으로 넣어 주세요")
                return@formDialog
            }
            if (end.isNotEmpty() && !validDateStr(end)) {
                toast("종료일은 YYYY-MM-DD 형식으로 넣어 주세요 (비워 두면 하루 일정)")
                return@formDialog
            }
            if (time.isNotEmpty()) {
                val m = Regex("^(\\d{1,2})[:.\\s]?(\\d{2})$").find(time)
                if (m == null) {
                    toast("시간은 HH:mm 형식(예: 08:00)으로 넣어 주세요")
                    return@formDialog
                }
                val h = m.groupValues[1].toIntOrNull() ?: -1
                val mi = m.groupValues[2].toIntOrNull() ?: -1
                if (h < 0 || h > 23 || mi < 0 || mi > 59) {
                    toast("시간은 00:00 ~ 23:59 사이로 넣어 주세요")
                    return@formDialog
                }
                time = String.format(Locale.KOREA, "%02d:%02d", h, mi)
            }
            val memo = etMemo.text.toString().trim()
            // v1.4: 새 일정은 클라이언트 임시 id(sch_…) — Code.gs v8 이 그대로 채택 (재시도 중복 0)
            val nowIso = OptimisticLogic.nowIso()
            val id = edit?.id?.takeIf { it.isNotBlank() } ?: OptimisticLogic.newClientId("sch_")
            val obj = JSONObject()
                .put("id", id)
                .put("date", date)
                .put("time", time)
                .put("endDate", end)
                .put("title", title)
                .put("who", selWho)
                .put("memo", memo)
                .put("color", selColor)
                .put("createdBy", "부모님앱")
            val isNew = edit == null
            // 달력·선택 날짜를 저장한 일정에 맞춰 보여 준다
            val d2 = try {
                LocalDate.parse(date)
            } catch (_: Throwable) {
                null
            }
            if (d2 != null) {
                schedSelectedDate = date
                schedYear = d2.year
                schedMonth = d2.monthValue
            }
            d.dismiss()
            optimisticWrite(
                errLabel = "저장 실패",
                okMessage = if (isNew) "일정을 추가했어요" else "수정했어요",
                apply = {
                    val cur = vac
                    if (cur != null) {
                        vac = OptimisticLogic.upsertSchedule(
                            cur,
                            ScheduleRec(
                                id = id, date = date, time = time, endDate = end, title = title, who = selWho,
                                memo = memo, color = selColor, createdBy = "부모님앱", updatedAt = nowIso
                            )
                        )
                    }
                },
                request = { ParentsApi.saveSchedule(obj) }
            )
        }
    }

    /* ═════════════════════════ 7탭 · 📍 위치 · 동선 (v1.3) ═════════════════════════ */

    /**
     * 📍 위치 · 동선 화면 — 카카오맵 WebView(실패 시 OpenStreetMap 자동 폴백) + 실시간 현재 위치 핀 + 날짜별 10m 동선.
     *  - 상단 아이 칩: 전체 / 이산 / 이서 / 이설 / 이수 / 이솔 (기기 배지 핸드폰/태블릿)
     *  - 20초 자동 갱신(refreshAll) + 상단 ↻ 새로고침 버튼
     *  - 날짜 바(◀ YYYY-MM-DD ▶ · 날짜 누르면 달력) → 그 날짜 LocationLog 폴리라인 + 출발/도착/시간대별 마커
     *  - 하단 시간순 동선 기록 리스트: 항목을 누르면 지도의 그 지점으로 이동
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun buildLocationScreen() {
        val col = newScreen(SCR_LOCATION)
        addTopBar(col, "📍 위치 · 동선")
        addStatusLine(col, 4)

        val labels = listOf(K.ALL) + K.KIDS
        locKidStrip = PillStrip(this, labels, labels, locKid) { v ->
            locKid = v
            locData = ParentCacheStore.loadLocation(this, locDate, locKid)
            locError = ""
            renderLocation()
            reloadLocation()
        }
        addV(col, locKidStrip.root, 8)

        locSummary = Ui.text(this, "위치 정보를 불러오는 중…", 12.5f, R.color.text_secondary).apply {
            setLineSpacing(dp(2).toFloat(), 1.1f)
        }
        addV(col, locSummary, 6)

        // 📍 실시간 현재 위치
        addV(col, Ui.text(this, "📍 실시간 현재 위치", 15.5f, R.color.green_900, true), 14)
        locCurrentBox = vCol()
        addV(col, locCurrentBox, 6)

        // ◀ 날짜 ▶ 검색 (날짜를 누르면 달력) — v1.6: 전체화면 동선 지도와 같은 날짜를 쓴다
        locBar = DateBarView(this, locDate, Ui.todayStr()) { d ->
            changeLocDate(d)
        }
        addV(col, locBar.root, 12)

        locMapCaption = Ui.text(this, "동선을 불러오는 중…", 12.5f, R.color.text_secondary).apply {
            setLineSpacing(dp(2).toFloat(), 1.1f)
        }
        addV(col, locMapCaption, 2)

        locMap = WebView(this).apply {
            setBackgroundColor(color(R.color.map_bg))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(360))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            settings.setSupportZoom(false)
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // v1.6 지도 부드러움: 하드웨어 가속 레이어
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            // v1.6 터치 간섭 제거 — 지도를 만지는 동안은 상위 ScrollView 가 스크롤을 가로채지 않게 한다
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> v.parent.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.parent.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
                override fun onPageFinished(view: WebView?, url: String?) {
                    // 페이지 로드 전에 보낸 데이터는 사라질 수 있어 로드 완료 후 한 번 다시 그린다
                    lastLocMapPayload = ""
                    lastLocFitKey = ""
                    if (currentScreen == SCR_LOCATION) renderLocation()
                }
            }
        }
        val mapCard = FrameLayout(this).apply {
            background = Ui.cardBg(this@MainActivity, 16, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        mapCard.addView(locMap)
        addV(col, mapCard, 6)
        loadMapHtml()

        // v1.6: 시간순 동선 기록 헤더 + 🗺️ 동선 지도 크게 보기 버튼 (전체화면 동선 지도)
        val logHead = hRow()
        logHead.addView(
            Ui.text(this, "🕒 시간순 동선 기록", 15.5f, R.color.green_900, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        logHead.addView(
            Ui.button(this, "🗺️ 동선 지도 크게 보기", 12.5f, R.color.green_600, R.color.white, 0, 12, 11, 8) { openRouteMap() }
        )
        addV(col, logHead, 16)
        locLogBox = vCol()
        addV(col, locLogBox, 6)

        // v1.6 전체화면 동선 지도 오버레이 (ScrollView 밖 — root 에 바로 붙인다)
        buildRouteOverlay()
    }

    /** v1.6 날짜 변경 — 메인 날짜 바와 전체화면 동선 지도가 같은 locDate 를 쓴다 */
    private fun changeLocDate(d: String) {
        if (d.length < 10) return
        val today = Ui.todayStr()
        val dd = if (d > today) today else d
        if (dd == locDate) return
        locDate = dd
        locData = ParentCacheStore.loadLocation(this, locDate, locKid)
        locError = ""
        try {
            locBar.setDate(locDate, false)
        } catch (_: Throwable) {
        }
        paintRouteDateBar()
        renderLocation()
        reloadLocation()
    }

    /** assets/parent_map.html → loadDataWithBaseURL(카카오맵 등록 도메인 https://thdwnsrl83.github.io/) */
    private fun loadMapHtml() {
        try {
            val html = assets.open("parent_map.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
                .replace("__KAKAO_JS_KEY__", LocationLogic.KAKAO_JS_KEY)
            locMap.loadDataWithBaseURL(LocationLogic.MAP_BASE_URL, html, "text/html", "utf-8", null)
        } catch (_: Throwable) {
            try {
                locMap.loadDataWithBaseURL(
                    LocationLogic.MAP_BASE_URL,
                    "<html><body style='background:#E8F0EA;font-family:sans-serif;padding:16px'>지도를 불러오지 못했어요</body></html>",
                    "text/html", "utf-8", null
                )
            } catch (_: Throwable) {
            }
        }
    }

    /** 선택한 날짜·아이로 위치만 다시 읽기 (가벼운 ?action=locations) */
    private fun reloadLocation() {
        if (locFetching) return
        val reqDate = locDate
        val reqKid = locKid
        locFetching = true
        io.execute {
            val res = runCatching { ParentsApi.fetchLocations(reqDate, reqKid) }
            handler.post {
                if (isFinishing || isDestroyed) return@post
                locFetching = false
                if (locDate != reqDate || locKid != reqKid) return@post
                res.onSuccess { d ->
                    locData = d
                    locError = ""
                    locFetchedAt = System.currentTimeMillis()
                    io.execute { ParentCacheStore.saveLocation(this@MainActivity, reqDate, reqKid, d) }
                }.onFailure { e ->
                    locError = e.message ?: e.javaClass.simpleName
                }
                if (currentScreen == SCR_LOCATION) renderLocation()
            }
        }
    }

    private fun renderLocation() {
        if (!::locSummary.isInitialized) return
        val d = locData
        val now = System.currentTimeMillis()
        val cur = if (d == null) emptyList() else LocationLogic.filterCurrent(d.current, locKid)
        val log = if (d == null) emptyList() else LocationLogic.filterLog(d.log, locKid)
        val tracks = LocationLogic.buildTracks(log)

        locSummary.text = when {
            d == null && locError.isNotEmpty() -> "불러오기 실패: $locError"
            d == null -> "위치 정보를 불러오는 중…"
            else -> LocationLogic.summaryLine(cur, log.size, now) + if (locError.isNotEmpty()) " · 갱신 실패 ($locError)" else ""
        }

        // 실시간 현재 위치 카드
        locCurrentBox.removeAllViews()
        if (d != null && cur.isEmpty()) {
            locCurrentBox.addView(Ui.text(this, LocationLogic.CURRENT_EMPTY_GUIDE, 13f, R.color.text_muted).apply {
                setPadding(dp(2), dp(6), dp(2), dp(6))
            })
        }
        for (c in cur) locCurrentBox.addView(buildLocCurrentCard(c, now))

        // 지도 캡션 + WebView 로 데이터 전달
        locMapCaption.text = when {
            d == null -> "동선을 불러오는 중…"
            log.isEmpty() -> LocationLogic.LOG_EMPTY_GUIDE
            else -> "${Ui.dateLabel(locDate)} · ${log.size}개 지점 · ${tracks.size}개 동선"
        }
        pushMapData(cur, tracks)

        // 시간순 동선 기록 리스트
        locLogBox.removeAllViews()
        if (d != null && log.isEmpty()) {
            locLogBox.addView(Ui.text(this, LocationLogic.LOG_EMPTY_GUIDE, 13f, R.color.text_muted).apply {
                setPadding(dp(2), dp(6), dp(2), dp(6))
            })
        }
        for (r in log) locLogBox.addView(buildLocLogRow(r))

        // v1.6: 전체화면 동선 지도가 열려 있으면 같은 데이터로 부드럽게 갱신 (시야 유지)
        if (routeOpen) renderRouteMap(fit = false)
    }

    private fun buildLocCurrentCard(c: LocationCurrentRec, now: Long): LinearLayout {
        val cv = card(16, 12).apply { isClickable = true }
        val row = hRow()
        row.addView(avatarView(c.kid, 38))
        val mid = vCol()

        val nameRow = hRow()
        nameRow.addView(Ui.text(this, c.kid, 15.5f, R.color.text_primary, true))
        addRowBadge(nameRow, LocationLogic.deviceLabel(c.device), R.color.gray_100, R.color.text_secondary)
        val lvl = LocationLogic.freshLevel(c.updatedAt, now)
        addRowBadge(
            nameRow, LocationLogic.freshLabel(lvl),
            when (lvl) { 2 -> R.color.green_100; 1 -> R.color.amber_100; else -> R.color.gray_100 },
            if (lvl == 0) R.color.text_muted else R.color.green_700
        )
        addRowBadge(
            nameRow, LocationLogic.movingLabel(c.moving),
            if (c.moving) R.color.blue_100 else R.color.gray_100,
            if (c.moving) R.color.blue_700 else R.color.text_secondary
        )
        // 첫 배지 앞에도 약간의 여백
        mid.addView(nameRow)

        val clock = LocationLogic.clockLabel(c.updatedAt)
        val ago = LocationLogic.receivedAgo(c.updatedAt, now)
        val timeTxt = (if (clock.isNotEmpty()) "$clock 수신" else "수신 시각 —") + (if (ago.isNotEmpty()) " · $ago" else "")
        mid.addView(Ui.text(this, "$timeTxt · ${LocationLogic.batteryLabel(c.battery)}", 12.5f, R.color.text_secondary).apply {
            setPadding(0, dp(4), 0, 0)
        })
        mid.addView(Ui.text(this, "${LocationLogic.coordText(c.lat, c.lng)} · 정확도 ${Math.round(c.acc)}m", 11.5f, R.color.text_muted).apply {
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10) })
        cv.addView(row)
        cv.setOnClickListener { focusMap(c.lat, c.lng) }
        return cv
    }

    private fun buildLocLogRow(r: LocationLogRec): LinearLayout {
        val cv = card(14, 10).apply { isClickable = true }
        val row = hRow()
        row.addView(Ui.text(this, LocationLogic.timeLabel(r.time), 15f, R.color.green_900, true).apply {
            minWidth = dp(48)
        })
        val mid = vCol()
        val titleRow = hRow()
        titleRow.addView(Ui.text(this, "${r.kid} · ${LocationLogic.deviceLabel(r.device)}", 13.5f, R.color.text_primary, true))
        addRowBadge(
            titleRow, LocationLogic.kindLabel(r.kind),
            if (r.kind == "stay") R.color.gray_100 else R.color.green_100,
            if (r.kind == "stay") R.color.text_secondary else R.color.green_700
        )
        mid.addView(titleRow)
        val detail = LocationLogic.coordText(r.lat, r.lng) + " · " + LocationLogic.batteryLabel(r.battery) + " · 정확도 " + Math.round(r.acc) + "m"
        mid.addView(Ui.text(this, detail, 11.5f, R.color.text_muted).apply { setPadding(0, dp(2), 0, 0) })
        row.addView(mid, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        cv.addView(row)
        cv.setOnClickListener { focusMap(r.lat, r.lng) }
        return cv
    }

    /** 하단 리스트/현재 위치 카드를 누르면 지도의 그 지점으로 이동 */
    private fun focusMap(lat: Double, lng: Double) {
        try {
            locMap.evaluateJavascript("window.__focus($lat, $lng)", null)
        } catch (_: Throwable) {
        }
    }

    /**
     * v1.6 — 현재 핀(슬림 미니 핀) + 날짜별 동선(트랙·마커)을 JSON 으로 만들어 WebView 지도에 전달.
     *  - 미니 핀: 전체 탭이면 "이산 9분전", 아이 선택 시 "9분전" + 🔋배터리
     *  - 데이터가 이전과 같으면 evaluateJavascript 자체를 생략 (20초 자동 갱신 부담 감소)
     *  - fit = 날짜·아이 변경일 때만 true — 그 밖에는 JS 가 사용자 시야를 유지한다
     */
    private fun pushMapData(current: List<LocationCurrentRec>, tracks: List<LocationLogic.LocTrack>) {
        if (!::locMap.isInitialized) return
        try {
            val now = System.currentTimeMillis()
            val showName = locKid == K.ALL
            val payload = JSONObject()
            val curArr = JSONArray()
            for (c in current) {
                curArr.put(
                    JSONObject()
                        .put("kid", c.kid)
                        .put("device", LocationLogic.deviceLabel(c.device))
                        .put("lat", c.lat)
                        .put("lng", c.lng)
                        .put("title", LocationLogic.miniPinTitle(c, now, showName))
                        .put("bat", LocationLogic.miniBattery(c.battery))
                        .put("color", LocationLogic.kidColor(c.kid))
                        .put("moving", c.moving)
                )
            }
            payload.put("current", curArr)

            val trArr = JSONArray()
            for (t in tracks) {
                val to = JSONObject()
                    .put("kid", t.kid)
                    .put("device", LocationLogic.deviceLabel(t.device))
                    .put("color", t.color)
                val pts = JSONArray()
                for (p in t.points) {
                    pts.put(JSONArray().put(p.lat).put(p.lng).put(p.time))
                }
                to.put("points", pts)
                val ms = JSONArray()
                for (m in t.markers) {
                    ms.put(JSONObject().put("lat", m.lat).put("lng", m.lng).put("label", m.label).put("type", m.type))
                }
                to.put("markers", ms)
                trArr.put(to)
            }
            payload.put("tracks", trArr)
            payload.put("date", locDate)
            val payloadStr = payload.toString()
            val fitKey = locDate + "|" + locKid
            val needFit = fitKey != lastLocFitKey
            if (!needFit && payloadStr == lastLocMapPayload) return
            lastLocMapPayload = payloadStr
            lastLocFitKey = fitKey
            val js = "window.__setData(" + JSONObject.quote(payloadStr) + "," + (if (needFit) "true" else "false") + ")"
            locMap.evaluateJavascript(js, null)
        } catch (_: Throwable) {
        }
    }

    /* ═════════════════════════ v1.6 전체화면 동선 지도 (◎ 머묾 · 작은 이동점 · 말풍선) ═════════════════════════ */

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildRouteOverlay() {
        routeOverlay = FrameLayout(this).apply {
            setBackgroundColor(color(R.color.map_bg))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            visibility = View.GONE
            isClickable = true
        }
        // 전체화면 동선 지도 WebView — ScrollView 밖(root 바로 아래)이라 스크롤 간섭이 없다
        routeMap = WebView(this).apply {
            setBackgroundColor(color(R.color.map_bg))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            settings.setSupportZoom(false)
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (routeOpen) renderRouteMap(fit = true)
                }
            }
        }
        routeOverlay.addView(routeMap)

        // 왼쪽 위 떠 있는 원형 ← 뒤로 버튼
        val back = Ui.text(this, "←", 22f, R.color.text_primary, true).apply {
            gravity = Gravity.CENTER
            background = Ui.pillBg(this@MainActivity, R.color.white, 999, R.color.card_stroke)
            elevation = dp(6).toFloat()
            setOnClickListener { closeRouteMap() }
        }
        val blp = FrameLayout.LayoutParams(dp(46), dp(46)).apply {
            gravity = Gravity.TOP or Gravity.START
            setMargins(dp(14), dp(16), 0, 0)
        }
        routeOverlay.addView(back, blp)

        // 하단 떠 있는 날짜 선택 시트 — ◀  M월 d일 (요일) ▼  ▶ (가운데를 누르면 달력)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.cardBg(this@MainActivity, 22, R.color.white, R.color.card_stroke)
            elevation = dp(10).toFloat()
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        routePrevBtn = Ui.text(this, "◀", 16f, R.color.green_700, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = Ui.pillBg(this@MainActivity, R.color.green_100, 999, 0)
            setOnClickListener { changeLocDate(Ui.addDays(locDate, -1)) }
        }
        routeDateTv = Ui.text(this, "", 19f, R.color.text_primary, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { showRouteDatePicker() }
        }
        routeNextBtn = Ui.text(this, "▶", 16f, R.color.green_700, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = Ui.pillBg(this@MainActivity, R.color.green_100, 999, 0)
            setOnClickListener { changeLocDate(Ui.addDays(locDate, 1)) }
        }
        sheet.addView(routePrevBtn)
        sheet.addView(routeDateTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sheet.addView(routeNextBtn)
        val slp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM
            setMargins(dp(14), 0, dp(14), dp(20))
        }
        routeOverlay.addView(sheet, slp)
        paintRouteDateBar()

        root.addView(routeOverlay)
    }

    private fun paintRouteDateBar() {
        if (!::routeDateTv.isInitialized) return
        routeDateTv.text = LocationLogic.routeDateLabel(locDate) + " ▼"
        val canNext = locDate < Ui.todayStr()
        routeNextBtn.isEnabled = canNext
        routeNextBtn.alpha = if (canNext) 1f else 0.3f
    }

    private fun showRouteDatePicker() {
        val d = try {
            LocalDate.parse(locDate)
        } catch (_: Throwable) {
            LocalDate.now(K.KST)
        }
        try {
            DatePickerDialog(this, { _, y, m, dd ->
                changeLocDate(String.format(Locale.KOREA, "%04d-%02d-%02d", y, m + 1, dd))
            }, d.year, d.monthValue - 1, d.dayOfMonth).show()
        } catch (_: Throwable) {
        }
    }

    /** 🗺️ 동선 지도 크게 보기 — 전체화면 동선 지도 열기 */
    private fun openRouteMap() {
        if (!::routeOverlay.isInitialized) return
        routeOpen = true
        paintRouteDateBar()
        routeOverlay.visibility = View.VISIBLE
        routeOverlay.bringToFront()
        try {
            locMap.onPause()
        } catch (_: Throwable) {
        }
        try {
            routeMap.onResume()
        } catch (_: Throwable) {
        }
        if (!routeMapLoaded) {
            routeMapLoaded = true
            loadRouteMapHtml()
        } else {
            renderRouteMap(fit = true)
        }
    }

    private fun closeRouteMap() {
        if (!routeOpen) return
        routeOpen = false
        if (::routeOverlay.isInitialized) routeOverlay.visibility = View.GONE
        try {
            routeMap.onPause()
        } catch (_: Throwable) {
        }
        try {
            locMap.onResume()
        } catch (_: Throwable) {
        }
    }

    /** assets/parent_route_map.html → loadDataWithBaseURL(카카오맵 등록 도메인) */
    private fun loadRouteMapHtml() {
        try {
            val html = assets.open("parent_route_map.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
                .replace("__KAKAO_JS_KEY__", LocationLogic.KAKAO_JS_KEY)
            routeMap.loadDataWithBaseURL(LocationLogic.MAP_BASE_URL, html, "text/html", "utf-8", null)
        } catch (_: Throwable) {
            try {
                routeMap.loadDataWithBaseURL(
                    LocationLogic.MAP_BASE_URL,
                    "<html><body style='background:#E8F0EA;font-family:sans-serif;padding:16px'>지도를 불러오지 못했어요</body></html>",
                    "text/html", "utf-8", null
                )
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * v1.6 전체화면 동선 지도 데이터 — 폴리라인(아이별 파랑 계열) + 머문 지점 ◎ + 이동 작은 점 + 말풍선 문구.
     *  - 같은 데이터면 redraw 생략, fit = 날짜·아이 변경 또는 페이지 로드 직후에만 true
     */
    private fun renderRouteMap(fit: Boolean) {
        if (!::routeMap.isInitialized || !routeOpen) return
        try {
            val d = locData
            val log = if (d == null) emptyList() else LocationLogic.filterLog(d.log, locKid)
            val tracks = LocationLogic.buildTracks(log)
            val nodes = LocationLogic.buildRouteNodes(log)
            val payload = JSONObject()
                .put("date", locDate)
                .put("kid", locKid)
            val trArr = JSONArray()
            for (t in tracks) {
                val pts = JSONArray()
                for (p in t.points) pts.put(JSONArray().put(p.lat).put(p.lng))
                trArr.put(
                    JSONObject()
                        .put("kid", t.kid)
                        .put("device", LocationLogic.deviceLabel(t.device))
                        .put("color", LocationLogic.routeKidColor(t.kid))
                        .put("points", pts)
                )
            }
            payload.put("tracks", trArr)
            val nArr = JSONArray()
            for (n in nodes) {
                nArr.put(
                    JSONObject()
                        .put("type", n.type)
                        .put("lat", n.lat)
                        .put("lng", n.lng)
                        .put("text", n.bubble)
                        .put("color", n.color)
                        .put("kid", n.kid)
                        .put("device", LocationLogic.deviceLabel(n.device))
                        .put("count", n.count)
                )
            }
            payload.put("nodes", nArr)
            val payloadStr = payload.toString()
            val fitKey = locDate + "|" + locKid
            val needFit = fit || fitKey != lastRouteFitKey
            if (!needFit && payloadStr == lastRoutePayload) return
            lastRoutePayload = payloadStr
            lastRouteFitKey = fitKey
            val js = "window.__setData(" + JSONObject.quote(payloadStr) + "," + (if (needFit) "true" else "false") + ")"
            routeMap.evaluateJavascript(js, null)
        } catch (_: Throwable) {
        }
    }
}
