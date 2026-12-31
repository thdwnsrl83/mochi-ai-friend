package com.songi.timetracker

import android.Manifest
import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.songi.timetracker.databinding.ActivityMainBinding
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「핸드폰 사용시간」 v2.0 — 애들용 통합 앱 (홈 아이콘 5개판).
 *
 *  홈 화면: 내 원형 캐리커처 + 이름 + 기기 배지 (탭 → 부모님 PIN → 부모님 설정)
 *           아이콘 카드 5개: ⏱️ 핸드폰 시간 · 🪙 정산내역 · 🛒 키오스크 · 📒 용돈기입장 · 📚 영단어 공부
 *  - 하단 탭 바 없음. 각 화면 상단 왼쪽 [← 홈] · 뒤로가기 키로 홈 복귀.
 *  - 모든 화면은 Prefs.kid 본인 데이터만 다룬다 (형제·자매 기록 조회·입력·수정 불가).
 *  - 결제 · 공부 · 용돈기입장은 PIN 없음. 이름/기기 변경, 화면 꺼짐 시간 변경, 부모님용 수동 재전송만
 *    부모님 PIN(0000) 이 필요하다.
 */
class MainActivity : AppCompatActivity() {

    companion object {
        private const val SCR_HOME = 0
        private const val SCR_USAGE = 1
        private const val SCR_SETTLE = 2
        private const val SCR_KIOSK = 3
        private const val SCR_ALLOWANCE = 4
        private const val SCR_STUDY = 5
        private const val SCR_SCHEDULE = 6

        private const val PARENT_PIN = "0000"
        private const val STUDY_IDLE_LIMIT_SEC = 120
        /** v2.3: 홈/사용시간 탭 진입 등 자동 list 조회 최소 간격 (탭을 오가도 요청이 몰리지 않게) */
        private const val LIST_FETCH_AUTO_GAP_MS = 10_000L
        private const val KIDS_CSV = "이산,이서,이설,이수,이솔"

        /** 키오스크(chip-ledger) GitHub Pages + ?api= Apps Script 배포 URL (2026-12-31 배포본) */
        const val KIOSK_URL =
            "https://thdwnsrl83.github.io/mochi-ai-friend/chip-ledger/?api=https%3A%2F%2Fscript.google.com%2Fmacros%2Fs%2FAKfycbxWe_IBdDIw94ZghFTvZvk6YpR87PZhNLDjjA6CsXTWKUZgQnX9bwbTQewSvwl1LaXq%2Fexec"

        /** 이 주소 안에서만 WebView 로 이동하고, 바깥 링크는 기본 브라우저로 보낸다 */
        private const val KIOSK_URL_PREFIX = "https://thdwnsrl83.github.io/mochi-ai-friend/chip-ledger/"

        /** v2.7: 원격 단어(?action=words) 자동 재조회 최소 간격 */
        private const val WORDS_FETCH_GAP_MS = 15_000L
    }

    private data class UsageRow(
        val pkg: String,
        val label: String,
        val ms: Long,
        val newToday: Boolean,
        val deleted: Boolean
    )

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())

    private var mainShown = false
    private var currentScreen = SCR_HOME

    /* ── 화면 뷰 ── */
    private lateinit var screenHome: ScrollView
    private lateinit var screenUsage: ScrollView
    private lateinit var screenSettle: ScrollView
    private lateinit var screenKiosk: LinearLayout
    private lateinit var screenAllow: ScrollView
    private lateinit var screenStudy: ScrollView
    private lateinit var screenSchedule: ScrollView

    /* ── 홈 ── */
    private lateinit var homeAvatar: ImageView
    private lateinit var homeName: TextView
    private lateinit var homeDevice: TextView
    private lateinit var homeUsageBadge: TextView
    private lateinit var homeSubUsage: TextView
    private lateinit var homeSubSettle: TextView
    private lateinit var homeSubAllow: TextView
    private lateinit var homeSubStudy: TextView
    private lateinit var homeSubSched: TextView
    private lateinit var homeBadgeSettle: TextView

    /* ── ⏱️ 핸드폰 시간 ── */
    private lateinit var usageBar: DateBarView
    private var usageDate = Ui.todayStr()
    private lateinit var usageTvTime: TextView
    private lateinit var usageTvOver: TextView
    private lateinit var usageTvChips: TextView
    private lateinit var usageTvRule: TextView
    private lateinit var usageTvInfo: TextView
    /** v2.3: 요약 카드 바로 아래 합산 내역 한 줄 — "📱 핸드폰 X + 📟 태블릿 Y" (합산일 때만) */
    private lateinit var usageTvSplit: TextView
    /** v2.3: 앱별 목록은 이 기기 기록만 — 합산 안내 한 줄 */
    private lateinit var usageTvScope: TextView
    private lateinit var usageAppsBox: LinearLayout
    private lateinit var usageTvEmpty: TextView
    private lateinit var usageTvExcluded: TextView
    private var usageBusy = false
    private var homeCollectBusy = false

    /* ── 🪙 정산내역 ── */
    private lateinit var settleBar: DateBarView
    private var settleDate = Ui.addDays(Ui.todayStr(), -1)
    private var settleDateTouched = false
    private lateinit var settleTvStatus: TextView
    private lateinit var settleDetailCard: LinearLayout
    private lateinit var settleDaysBox: LinearLayout
    private lateinit var settleRefreshBtn: TextView
    private var settleUsage: List<DeviceUse> = emptyList()
    private var settleRecords: List<SettleRec> = emptyList()
    private var settleDays: List<SettleDay> = emptyList()
    private var settleHasData = false
    private var settleError = ""
    private var settleFetching = false
    private var settleLastFetchAt = 0L
    /** v2.3: 저녁 9시 최종 전송(sentAt) 뒤 list 를 한 번 다시 읽었는지 — 그 sentAt 값 */
    private var postSendRefreshedFor = 0L

    /* ── 🛒 키오스크 ── */
    private lateinit var kioskContainer: FrameLayout
    private var kioskWeb: WebView? = null
    private var kioskCurrentUrl: String = ""
    private var kioskPageReady: Boolean = false
    private var pendingWebPermission: PermissionRequest? = null

    /* ── 📒 용돈기입장 ── */
    private lateinit var allowBar: DateBarView
    private var allowDate = Ui.todayStr()
    private var allowShowAll = true
    private var allowFilter = 0 // 0 전체 · 1 수입 · 2 지출
    private lateinit var allowTvIn: TextView
    private lateinit var allowTvOut: TextView
    private lateinit var allowTvBal: TextView
    private lateinit var allowToggleAll: TextView
    private lateinit var allowFilterGroup: PillGroup
    private lateinit var allowListBox: LinearLayout
    private lateinit var allowTvEmpty: TextView
    /* v2.1: 내역/분류 통계 토글 · 월별/기간 직접 선택 */
    private var allowView = "list"          // "list" = 내역 · "stats" = 분류 통계
    private var allowStatMode = "month"     // "month" = 월별 · "range" = 기간 직접 선택
    private var allowStatYear = 2026
    private var allowStatMonth = 12
    private var allowRangeStart = ""
    private var allowRangeEnd = ""
    private lateinit var allowTabList: TextView
    private lateinit var allowTabStats: TextView
    private lateinit var allowListPane: LinearLayout
    private lateinit var allowStatsBox: LinearLayout

    /* ── 📚 영단어 공부 (v2.1: 자동 카운트 · 검색 · 정렬 · 좌우 슬라이드 상세 카드) ── */
    private lateinit var studyBar: DateBarView
    private var studyDate = Ui.todayStr()
    private lateinit var studyTvLabel: TextView
    private lateinit var studyTvTime: TextView
    private lateinit var studyTvReward: TextView
    private lateinit var studyTvStatus: TextView
    private lateinit var studySearch: EditText
    private lateinit var studySortAlpha: TextView
    private lateinit var studySortDate: TextView
    private lateinit var studyTvCounter: TextView
    private lateinit var studyBtnPrev: TextView
    private lateinit var studyBtnNext: TextView
    private lateinit var studyDeck: StudyDeckView
    private lateinit var studyCardBox: LinearLayout
    private var words: List<Word> = emptyList()
    private var assetWords: List<Word> = emptyList()
    private var remoteWords: List<RemoteWord> = emptyList()
    private var quizExtraMap: Map<String, QuizExtraAsset> = emptyMap()
    private var wordsFetchedAt = 0L
    private var wordsFetching = false

    /** v2.7: quiz_extra.json 한 단어분 — 영영풀이 · 대화 · 추가 예문 2세트 */
    private data class QuizExtraAsset(
        val defEn: String = "",
        val dialog: String = "",
        val extraEx: List<QuizExample> = emptyList()
    )

    private var wordIndex = 0
    private var studySort = "date"          // "date" = 날짜순(최신 단어가 맨 위) · "alpha" = A~Z
    private var studyQuery = ""
    private var studyRunning = false
    private var studyPaused = false         // 자동/이탈로 멈춘 상태 — 화면을 만지면 다시 시작
    private var studyIdle = 0
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    /* ── 📚 영단어 공부 v2.4: 단어장 | 퀴즈 세그먼트 탭 + 퀴즈 ── */
    private var studyTab = "deck"           // "deck" = 단어장 · "quiz" = 퀴즈
    private lateinit var studyTabDeck: TextView
    private lateinit var studyTabQuiz: TextView
    private lateinit var studyDeckPane: LinearLayout
    private lateinit var studyQuizPane: LinearLayout
    private lateinit var quizBox: LinearLayout
    private var quizWords: List<QuizWord> = emptyList()
    private var quizCount = 10              // 5 / 10 / 전체(28)
    private var quizQuestions: List<QuizQuestion> = emptyList()
    private var quizIndex = 0
    private var quizAnswered = false
    private var quizCorrect = 0
    private var quizWrong: List<QuizQuestion> = emptyList()
    private var quizFinished = false
    private var quizRetryMode = false
    private var quizSelectedOption = -1
    private var quizInputText = ""
    private var quizInputView: EditText? = null
    /** v2.4: 퀴즈 화면을 마지막으로 그린 난이도·아이 (바뀌면 새 퀴즈로 다시 시작) */
    private var quizBuiltFor = ""

    /* ── 📒 v2.4: 용돈기입장 시트(Allowance) 동기화 ── */
    private var remoteAllowances: List<RemoteAllowance> = emptyList()
    private var remoteStudyLogs: List<RemoteStudyLog> = emptyList()
    private var allowanceFlushing = false

    /* ── 📚 v2.4: 영단어 공부 시간 시트(StudyLog) 전송 ── */
    private var studySendAttemptAt = 0L
    private var studySyncing = false

    /* ── 📅 v2.4: 가족 스케줄 (FamilySchedule 실시간 공유) ── */
    private var schedules: List<ScheduleItem> = emptyList()
    private var schedulesLoaded = false
    private var scheduleLastFetchAt = 0L
    private var schedYear = 2026
    private var schedMonth = 12
    private var schedSelectedDate = Ui.todayStr()
    private var schedFilter = ScheduleLogic.FILTER_ALL
    private lateinit var schedMonthTv: TextView
    private lateinit var schedGridBox: LinearLayout
    private val schedFilterPills = HashMap<String, TextView>()
    private lateinit var schedStatus: TextView
    private lateinit var schedDayLabel: TextView
    private lateinit var schedDayBox: LinearLayout
    private lateinit var schedUpcomingBox: LinearLayout
    private lateinit var schedRefreshBtn: TextView
    /** v2.7: 아직 서버에 못 보낸 스케줄 변경 대기열 (재시도용 · ScheduleStore 에도 저장) */
    @Volatile private var scheduleOps: List<ScheduleSync.PendingOp> = emptyList()
    private val scheduleOpsLock = Any()
    private var scheduleFlushing = false
    private var scheduleRetryNoticeAt = 0L
    /** v2.7: 캐시에서 먼저 보여 준 마지막 list 시각 (실제 조회 전 상태 문구용) */
    private var settleCacheAt = 0L

    private val avatarCache = HashMap<String, Bitmap>()

    /* ─────────────────────────── 생명주기 ─────────────────────────── */

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (currentScreen != SCR_HOME) goHome()
        }
    }

    /** WebView 카메라 요청(RESOURCE_VIDEO_CAPTURE) 때 Android CAMERA 런타임 권한을 받아 grant/deny */
    private val cameraPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val req = pendingWebPermission
        pendingWebPermission = null
        if (req != null) {
            if (granted) {
                try {
                    req.grant(req.resources)
                } catch (_: Throwable) {
                }
            } else {
                try {
                    req.deny()
                } catch (_: Throwable) {
                }
                Toast.makeText(this, "카메라 권한을 허용해야 바코드를 스캔할 수 있어요", Toast.LENGTH_LONG).show()
            }
        }
        // v2.2: 권한창에서 돌아오면 키오스크 WebView 를 다시 재생
        if (mainShown && currentScreen == SCR_KIOSK) {
            try {
                kioskWeb?.onResume()
                kioskWeb?.resumeTimers()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * v2.6: 게이트 ③(선택) 백그라운드 권한 요청 결과 — 기본 권한을 허용하면 이어서 '항상 허용' 안내로 넘어간다.
     *  메인 화면·아이들 앱 어디에도 별도 메뉴나 문구를 만들지 않고 이 게이트에서만 사용한다.
     */
    private val locPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        refreshGate()
        if (LocationPerm.hasFineOrCoarse(this) && !LocationPerm.hasBackground(this)) askBackgroundAfterFine()
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (mainShown) {
                if (currentScreen == SCR_HOME) refreshHomeData()
                if (currentScreen == SCR_USAGE && usageDate == Ui.todayStr()) refreshUsage()
                maybeRefreshAfterDailySend()
                // v2.4: 시트에 아직 못 올린 용돈 변경이 남아 있으면 조용히 다시 시도
                if (currentScreen == SCR_HOME || currentScreen == SCR_ALLOWANCE) {
                    val k = prefs.kid
                    if (!k.isNullOrEmpty() && AllowanceStore.pendingOps(this@MainActivity, k).isNotEmpty()) {
                        flushAllowanceOps(k)
                    }
                }
                // v2.7: 아직 못 보낸 스케줄 변경(대기열)도 30초마다 조용히 재시도
                if (scheduleOps.isNotEmpty()) flushScheduleOps()
                // v2.7: 영단어 화면이면 원격 단어(?action=words)도 조용히 최신화
                if (currentScreen == SCR_STUDY) refreshWords(manual = false)
            }
            handler.postDelayed(this, 30_000L)
        }
    }

    /**
     * v2.3: 21시 최종 전송(prefs.sentAt)이 끝난 뒤 한 번 list 를 다시 읽어
     * 오늘 기록(폰+태블릿 합산)을 정산내역·홈 빨간 점 배지에 반영한다. (전송 시각마다 1회)
     */
    private fun maybeRefreshAfterDailySend() {
        if (!mainShown) return
        if (!bothPermissionsGranted()) return
        if (prefs.kid.isNullOrEmpty()) return
        val today = Ui.todayStr()
        val sentAt = prefs.sentAt(today)
        if (sentAt <= 0L || !SettleLogic.isAfter21(System.currentTimeMillis())) return
        if (postSendRefreshedFor >= sentAt) return
        if (settleFetching) return
        postSendRefreshedFor = sentAt
        refreshSettle(force = true)
    }

    private val sentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (currentScreen == SCR_HOME) refreshHomeData()
            if (currentScreen == SCR_USAGE) refreshUsage()
        }
    }

    private val studyTick = object : Runnable {
        override fun run() {
            if (!studyRunning) return
            val today = Ui.todayStr()
            if (studyDate != today) {
                pauseStudy(false)
                return
            }
            if (currentScreen != SCR_STUDY) {
                pauseStudy(false)
                return
            }
            val kid = prefs.kid ?: run { pauseStudy(false); return }
            val secs = StudyStore.addSecond(this@MainActivity, kid, today)
            studyIdle++
            renderStudyTimer(secs)
            // v2.4: 60초마다 공부 시간을 시트 StudyLog 탭으로 (실패하면 15초 뒤 재시도 · 타이머는 계속)
            if (StudySyncLogic.shouldSendPeriodic(prefs.studySentSec(today), secs)) {
                val nowMs = System.currentTimeMillis()
                if (!studySyncing && nowMs - studySendAttemptAt >= 15_000L) {
                    studySyncing = true
                    studySendAttemptAt = nowMs
                    Thread {
                        try {
                            StudySync.sendNow(prefs, today, secs)
                        } catch (_: Throwable) {
                        }
                        runOnUiThread { studySyncing = false }
                    }.start()
                }
            }
            if (studyIdle >= STUDY_IDLE_LIMIT_SEC) {
                // 2분 동안 터치·스와이프·검색·정렬 조작이 없으면 자동 일시정지
                pauseStudy(true)
                return
            }
            handler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        prefs = Prefs(this)

        onBackPressedDispatcher.addCallback(this, backCallback)

        // 필수 권한 게이트 버튼 (v1.1 그대로 — CAMERA 는 여기 게이트에 넣지 않는다)
        b.gate.btnGateUsage.setOnClickListener { openUsageAccessSettings() }
        b.gate.btnGateWrite.setOnClickListener { openWriteSettings() }
        // v2.6: 게이트 ③(선택) — 백그라운드 권한(기본 권한 → '항상 허용'). 거부해도 앱은 그대로 시작된다.
        b.gate.btnGateLoc.setOnClickListener { onGateLocClick() }

        // 7개 화면(홈 + 메뉴 6개)을 모두 만들어 mainRoot 에 넣어 두고 visibility 로 전환
        // v2.4: 마지막 메뉴로 📅 가족 스케줄 추가 (홈 2열×3줄 대칭)
        screenHome = buildHomeScreen()
        screenUsage = buildUsageScreen()
        screenSettle = buildSettleScreen()
        screenKiosk = buildKioskScreen()
        screenAllow = buildAllowanceScreen()
        screenStudy = buildStudyScreen()
        screenSchedule = buildScheduleScreen()
        for (v in listOf<View>(screenHome, screenUsage, screenSettle, screenKiosk, screenAllow, screenStudy, screenSchedule)) {
            b.mainRoot.addView(v)
            v.visibility = View.GONE
        }

        // v2.4: 가족 스케줄 — 마지막으로 받은 목록을 캐시에서 먼저 보여 주고, 달력은 이번 달로 시작
        schedules = ScheduleStore.load(this)
        schedulesLoaded = schedules.isNotEmpty()
        scheduleLastFetchAt = ScheduleStore.fetchedAt(this)
        // v2.7: 아직 서버에 못 보낸 스케줄 변경 대기열 복원
        scheduleOps = ScheduleStore.loadOps(this)
        val td0 = Ui.parseDate(Ui.todayStr())
        if (td0 != null) {
            schedYear = td0.year
            schedMonth = td0.monthValue
        }
        schedSelectedDate = Ui.todayStr()

        // v2.7: 정산내역 캐시(records · deviceUsage) — 첫 list 응답 전에 0초 표시
        VacationCache.load(this)?.let { c ->
            settleUsage = c.deviceUsage
            settleRecords = c.records
            settleHasData = c.records.isNotEmpty() || c.deviceUsage.isNotEmpty()
            settleCacheAt = c.savedAt
            if (!prefs.kid.isNullOrEmpty()) {
                rebuildSettleDays()
                applySettleDefaultDate()
            }
        }

        loadWords()
        initTts()

        if (bothPermissionsGranted()) enterMain() else leaveMain()
    }

    override fun onResume() {
        super.onResume()
        if (!receiverRegistered) {
            try {
                ContextCompat.registerReceiver(
                    this, sentReceiver, IntentFilter(SongiApp.ACTION_SENT), ContextCompat.RECEIVER_NOT_EXPORTED
                )
                receiverRegistered = true
            } catch (_: Throwable) {
            }
        }
        val ready = refreshGate()
        if (ready) enterMain() else leaveMain()
        // v2.2: 카메라 권한창·다른 앱 전환 뒤 돌아왔을 때 WebView 가 멈춘 채 남지 않도록 다시 재생한다
        //      (v2.1 까지는 onPause 에서만 wv.onPause() 를 불러, 돌아온 뒤 WebView 애니메이션·화면 갱신이 멈춰 있었다)
        if (mainShown && currentScreen == SCR_KIOSK) {
            try {
                kioskWeb?.onResume()
                kioskWeb?.resumeTimers()
            } catch (_: Throwable) {
            }
        }
    }

    private var receiverRegistered = false

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
        if (receiverRegistered) {
            try {
                unregisterReceiver(sentReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        // 공부 타이머는 화면을 벗어나면 즉시 일시정지 (오늘 공부 시간은 StudyStore 가 1초마다 저장)
        if (studyRunning) pauseStudy(false)
        try {
            kioskWeb?.onPause()
        } catch (_: Throwable) {
        }
    }

    override fun onStop() {
        super.onStop()
        // 앱이 백그라운드로 가면 즉시 일시정지 + 오늘 공부 시간 저장
        if (studyRunning) pauseStudy(false)
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        handler.removeCallbacks(studyTick)
        try {
            pendingWebPermission?.deny()
        } catch (_: Throwable) {
        }
        pendingWebPermission = null
        val wv = kioskWeb
        kioskWeb = null
        if (wv != null) {
            try {
                (wv.parent as? ViewGroup)?.removeView(wv)
            } catch (_: Throwable) {
            }
            try {
                wv.stopLoading()
            } catch (_: Throwable) {
            }
            try {
                wv.destroy()
            } catch (_: Throwable) {
            }
        }
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Throwable) {
        }
        tts = null
        super.onDestroy()
    }

    /** 공부 타이머: 2분 동안 조작이 없으면 자동 일시정지 — 화면을 다시 만지면 자동으로 이어진다 */
    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (currentScreen == SCR_STUDY && mainShown && ev != null) {
            val a = ev.actionMasked
            if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) touchStudy()
        }
        return super.dispatchTouchEvent(ev)
    }

    /** 영단어 공부 화면에서 손이 닿았을 때: 유휴 타이머 초기화 + 멈춰 있으면 자동 재개 */
    private fun touchStudy() {
        studyIdle = 0
        if (studyDate != Ui.todayStr() || prefs.kid == null) return
        if (!studyRunning) startStudy()
    }

    /* ─────────────────────────── 필수 권한 게이트 ─────────────────────────── */

    private fun bothPermissionsGranted(): Boolean =
        UsageCollector.hasPermission(this) && ScreenTimeout.canWrite(this)

    private fun refreshGate(): Boolean {
        val usage = UsageCollector.hasPermission(this)
        val write = ScreenTimeout.canWrite(this)

        if (usage) {
            b.gate.btnGateUsage.text = "① 사용 정보 접근  ✅ 허용됨"
            paintGranted(b.gate.btnGateUsage)
        } else {
            b.gate.btnGateUsage.text = "① 사용 정보 접근 허용하기"
            paintNeeded(b.gate.btnGateUsage)
        }
        if (write) {
            b.gate.btnGateWrite.text = "② 시스템 설정 수정  ✅ 허용됨"
            paintGranted(b.gate.btnGateWrite)
        } else {
            b.gate.btnGateWrite.text = "② 시스템 설정 수정 허용하기"
            paintNeeded(b.gate.btnGateWrite)
        }

        b.gate.tvGateHint.text = when {
            usage && write -> "권한 2개 모두 허용됐어요 · 시작하는 중…"
            usage -> "①은 허용됐어요 · ② 시스템 설정 수정도 허용해 주세요"
            write -> "②는 허용됐어요 · ① 사용 정보 접근도 허용해 주세요"
            else -> "두 권한을 모두 허용하면 자동으로 시작돼요"
        }
        refreshGateLoc(usage && write)
        return usage && write
    }

    /** v2.6: 게이트 ③(선택) 상태 표시 — 필수 권한 2개와 무관하게 앱 시작을 막지 않는다 */
    private fun refreshGateLoc(launched: Boolean) {
        val fine = LocationPerm.hasFineOrCoarse(this)
        val bg = LocationPerm.hasBackground(this)
        when {
            bg -> {
                b.gate.btnGateLoc.text = "③ 백그라운드 동작  ✅ 허용됨"
                paintGranted(b.gate.btnGateLoc)
            }
            fine -> {
                b.gate.btnGateLoc.text = "③ '항상 허용'으로 바꾸기"
                paintNeeded(b.gate.btnGateLoc)
            }
            else -> {
                b.gate.btnGateLoc.text = "③ 백그라운드 동작 허용하기"
                paintNeeded(b.gate.btnGateLoc)
            }
        }
        b.gate.tvGateLocState.text = when {
            bg -> "앱을 닫아도 자동 정리가 계속돼요"
            fine -> "설정에서 '항상 허용'을 선택해 주세요"
            else -> if (launched) "선택 권한이에요 · 나중에 여기서 허용할 수 있어요"
            else "선택 권한이에요 · 허용하지 않아도 사용시간 기능은 모두 동작해요"
        }
    }

    /** v2.6: 게이트 ③ 버튼 — 기본 권한 요청 → (API 29) 백그라운드 권한 요청 → (API 30+) 설정 화면 안내 */
    private fun onGateLocClick() {
        if (LocationPerm.hasBackground(this)) {
            Toast.makeText(this, "이미 허용됐어요", Toast.LENGTH_SHORT).show()
            return
        }
        if (!LocationPerm.hasFineOrCoarse(this)) {
            try {
                locPermLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                )
            } catch (_: Throwable) {
            }
            return
        }
        askBackgroundAfterFine()
    }

    /** 기본 권한을 허용한 뒤 '항상 허용'으로 이어지게 한다 (API 29 는 런타임 요청 · 30+ 는 설정 안내) */
    private fun askBackgroundAfterFine() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            showBackgroundGuideDialog()
        } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            try {
                locPermLauncher.launch(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
            } catch (_: Throwable) {
            }
        } else {
            refreshGate()
        }
    }

    /** Android 11+ 는 '항상 허용'을 앱 설정 화면에서만 고를 수 있어 안내 후 설정으로 보낸다 */
    private fun showBackgroundGuideDialog() {
        try {
            AlertDialog.Builder(this)
                .setTitle("백그라운드 동작 허용")
                .setMessage("설정 화면에서 '권한' → '항상 허용'을 선택해 주세요.\n허용하지 않아도 앱은 그대로 동작해요.")
                .setPositiveButton("설정 열기") { _, _ ->
                    try {
                        startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                        )
                    } catch (_: Throwable) {
                    }
                }
                .setNegativeButton("닫기", null)
                .show()
        } catch (_: Throwable) {
        }
    }

    private fun enterMain() {
        val wasShown = mainShown
        b.gate.root.visibility = View.GONE
        b.mainRoot.visibility = View.VISIBLE
        mainShown = true

        ScreenTimeout.enforceIfNeeded(this, prefs.auto30, prefs.screenOffMs)
        // v2.2: 최초 설치/권한 허용 직후 한 번은 지금 값과 상관없이 화면 꺼짐 시간을 30초(30000ms)로 맞춘다
        if (!prefs.screenOffInit && ScreenTimeout.canWrite(this)) {
            prefs.auto30 = true
            prefs.screenOffMs = ScreenTimeout.TARGET_MS
            if (ScreenTimeout.set(this, ScreenTimeout.TARGET_MS)) prefs.screenOffInit = true
        }
        UsageMonitorService.start(this)
        SendSchedule.scheduleNext(this)

        if (!prefs.hasProfile) {
            showProfileDialog(first = true)
        }

        if (!wasShown) {
            usageDate = Ui.todayStr()
            usageBar.setDate(usageDate, false)
            showScreen(SCR_HOME)
        } else if (currentScreen == SCR_HOME) {
            refreshHomeData()
        }

        refreshHomeData()
        refreshSettle(force = false) // 읽기 전용 list 조회 (홈 미정산 배지 · 정산내역 · v2.3 다른 기기 시간)
        flushScheduleOps()           // v2.7: 아직 못 보낸 스케줄 변경이 있으면 조용히 재시도
        refreshWords(manual = false) // v2.7: 원격 단어(Words 시트) 최신화 — 기본 28단어는 이미 표시 중

        // v2.4: 앱을 열면 오늘 공부 시간도 시트 StudyLog 로 (마지막 전송보다 늘었을 때만 · 오프라인에 쌓인 시간 복구)
        Thread {
            try {
                StudySync.sendIfChanged(this, prefs)
            } catch (_: Throwable) {
            }
        }.start()

        // v2.3: 앱을 열면 오늘 누적 사용시간을 조용히 시트로 upsert (다른 기기가 최신 시간을 읽게 · 30초에 한 번)
        if (UsageSync.canSend(this, prefs)) {
            Thread {
                try {
                    UsageSync.shareTodayLive(this, prefs, System.currentTimeMillis(), UsageSync.LIVE_SHARE_OPEN_GAP_MS)
                } catch (_: Throwable) {
                }
            }.start()
        }

        handler.removeCallbacks(ticker)
        handler.postDelayed(ticker, 30_000L)
    }

    private fun leaveMain() {
        b.mainRoot.visibility = View.GONE
        b.gate.root.visibility = View.VISIBLE
        mainShown = false
        handler.removeCallbacks(ticker)
        if (studyRunning) pauseStudy(false)
        try {
            kioskWeb?.onPause()
        } catch (_: Throwable) {
        }
    }

    private fun paintGranted(btn: MaterialButton) {
        btn.backgroundTintList = ColorStateList.valueOf(color(R.color.green_100))
        btn.setTextColor(color(R.color.green_700))
        btn.strokeWidth = 0
    }

    private fun paintNeeded(btn: MaterialButton) {
        btn.backgroundTintList = ColorStateList.valueOf(color(R.color.green_600))
        btn.setTextColor(color(R.color.white))
    }

    private fun openUsageAccessSettings() {
        try {
            val i = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName"))
            } else {
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            }
            startActivity(i)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    private fun openWriteSettings() {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS))
            } catch (_: Exception) {
            }
        }
    }

    /* ─────────────────────────── 화면 전환 ─────────────────────────── */

    private fun showScreen(s: Int) {
        val prev = currentScreen
        currentScreen = s
        if (s != SCR_STUDY) {
            if (studyRunning) pauseStudy(false)
            hideStudyKeyboard()
            // v2.4: 영단어 공부 화면을 나가면 오늘 공부 시간을 시트 StudyLog 로 (늘었을 때만)
            if (prev == SCR_STUDY) sendStudyIfChanged()
        }
        screenHome.visibility = if (s == SCR_HOME) View.VISIBLE else View.GONE
        screenUsage.visibility = if (s == SCR_USAGE) View.VISIBLE else View.GONE
        screenSettle.visibility = if (s == SCR_SETTLE) View.VISIBLE else View.GONE
        screenKiosk.visibility = if (s == SCR_KIOSK) View.VISIBLE else View.GONE
        screenAllow.visibility = if (s == SCR_ALLOWANCE) View.VISIBLE else View.GONE
        screenStudy.visibility = if (s == SCR_STUDY) View.VISIBLE else View.GONE
        screenSchedule.visibility = if (s == SCR_SCHEDULE) View.VISIBLE else View.GONE
        backCallback.isEnabled = s != SCR_HOME

        val wv = kioskWeb
        if (wv != null && s == SCR_KIOSK) {
            // v2.2: 키오스크로 들어올 때마다 WebView 를 '보임' 상태로 되돌린다
            //      (숨김/멈춤 상태로 남아 빈 화면·화면 안 뜸이 생기지 않게 pauseTimers 는 쓰지 않는다)
            try {
                wv.onResume()
            } catch (_: Throwable) {
            }
            try {
                wv.resumeTimers()
            } catch (_: Throwable) {
            }
            try {
                wv.visibility = View.VISIBLE
                wv.alpha = 1f
                wv.invalidate()
            } catch (_: Throwable) {
            }
        }
        when (s) {
            SCR_HOME -> {
                refreshHomeData()
                refreshSettle(force = false) // v2.3: 다른 기기(핸드폰↔태블릿) 최신 사용시간 합산용 list 조회
            }
            SCR_USAGE -> {
                refreshUsage()
                refreshSettle(force = false) // v2.3: 다른 기기 최신 사용시간 합산용 list 조회
            }
            SCR_SETTLE -> {
                renderSettle()
                refreshSettle(force = false)
            }
            SCR_ALLOWANCE -> {
                resetAllowanceToFirstPage()
                renderAllowance()
                // v2.7: 화면 진입 시 로컬 용돈기입장을 0초 표시 · list 는 간격 두고 조용히 최신화(강제 재조회 없음)
                refreshSettle(force = false)
            }
            SCR_STUDY -> {
                renderStudy()
                maybeAutoStartStudy()     // 탭 진입 즉시 자동 카운트 시작
                refreshWords(manual = false) // v2.7: 원격 단어 최신화
            }
            SCR_SCHEDULE -> {
                // v2.4: 화면 진입 시 FamilySchedule 실시간 조회 (달력은 이번 달·오늘 선택으로)
                val td = Ui.parseDate(Ui.todayStr())
                if (td != null) {
                    schedYear = td.year
                    schedMonth = td.monthValue
                }
                schedSelectedDate = Ui.todayStr()
                renderSchedule()
                // v2.7: 캐시를 0초 표시 · 간격 두고 조용히 최신화 + 못 보낸 변경 재시도
                refreshSettle(force = false)
                flushScheduleOps()
            }
            else -> {}
        }
    }

    /** 영단어 공부 화면이 보이고 오늘 날짜면 타이머 자동 시작 */
    private fun maybeAutoStartStudy() {
        if (currentScreen != SCR_STUDY || !mainShown) return
        if (studyDate != Ui.todayStr() || prefs.kid == null) return
        if (!studyRunning) startStudy()
    }

    private fun goHome() {
        if (currentScreen == SCR_STUDY && studyRunning) pauseStudy(false)
        if (currentScreen != SCR_HOME) showScreen(SCR_HOME)
    }

    /* ─────────────────────────── 공통 뷰 도우미 ─────────────────────────── */

    private fun topBar(title: String, right: View? = null): LinearLayout {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val home = Ui.text(this, "← 홈", 15f, R.color.green_700, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = Ui.pillBg(this@MainActivity, R.color.green_100, 12, 0)
            setOnClickListener { goHome() }
        }
        bar.addView(home)
        val t = Ui.text(this, title, 20f, R.color.green_900, true).apply {
            setPadding(dp(12), 0, 0, 0)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        bar.addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (right != null) bar.addView(right)
        return bar
    }

    private fun addTopMargin(col: LinearLayout, v: View, topDp: Int) {
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(topDp)
        col.addView(v, lp)
    }

    private fun summaryCell(label: String): Pair<LinearLayout, TextView> {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(2), dp(4), dp(2), dp(4))
        }
        cell.addView(Ui.text(this, label, 12f, R.color.text_secondary, false))
        val value = Ui.text(this, "-", 19f, R.color.green_900, true).apply {
            setPadding(0, dp(3), 0, 0)
            gravity = Gravity.CENTER
        }
        cell.addView(value)
        return Pair(cell, value)
    }

    private fun labelRow(label: String, value: String, valueColorRes: Int): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, dp(5))
        }
        row.addView(Ui.text(this, label, 14f, R.color.text_secondary, false),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Ui.text(this, value, 16f, valueColorRes, true))
        return row
    }

    /* ─────────────────────────── 홈 화면 ─────────────────────────── */

    private fun buildHomeScreen(): ScrollView {
        val scroll = ScrollView(this).apply { setBackgroundColor(color(R.color.bg)) }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(28))
        }
        scroll.addView(col)

        // 상단: 원형 캐리커처 + 이름 + 사용시간 배지 + 기기 배지
        // v2.2: 화면에 '⚙ 부모님' 표시를 없앴다 — 실수로 눌리지 않게 일반 탭은 무반응,
        //       프로필 카드를 길게 누를 때만 부모님 PIN(0000) → 이름·기기 설정
        val profile = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.cardBg(this@MainActivity, 22, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setOnLongClickListener {
                askParentPin { showProfileDialog(first = false) }
                true
            }
        }
        homeAvatar = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(66), dp(66))
            background = Ui.pillBg(this@MainActivity, R.color.gray_100, 999, 0)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        profile.addView(homeAvatar)

        val nameCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        // v2.2: 이름 오른쪽에 오늘 핸드폰 사용시간 배지 (📱 5시간 14분)
        val nameRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        homeName = Ui.text(this, "이름", 23f, R.color.green_900, true).apply { maxLines = 1 }
        nameRow.addView(homeName)
        // v2.3: 17sp bold · 여백 넉넉한 알약 배지 — 360dp 좁은 화면에서도 이름과 한 줄에 들어가게
        homeUsageBadge = Ui.text(this, "📱 0분", 17f, R.color.green_700, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(13), dp(6), dp(13), dp(6))
            background = Ui.pillBg(this@MainActivity, R.color.green_100, 999, 0)
            maxLines = 1
        }
        nameRow.addView(homeUsageBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(9)
        })
        nameCol.addView(nameRow)
        val devRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, 0)
        }
        homeDevice = Ui.text(this, "핸드폰", 12.5f, R.color.green_700, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(3), dp(10), dp(3))
            background = Ui.pillBg(this@MainActivity, R.color.green_100, 999, 0)
            maxLines = 1
        }
        devRow.addView(homeDevice)
        nameCol.addView(devRow)
        profile.addView(nameCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(profile)

        // v2.2: [핸드폰&태블릿] 그룹 카드 — 사용시간(📱) + 초과사용시간 정산(🪙) 을 한 테두리 안에 묶고 그룹 제목을 단다
        val group = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 22, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(12), dp(11), dp(12), dp(12))
        }
        // v2.3: 그룹 제목 "핸드폰 & 태블릿" — 가운데 정렬 · 15.5sp bold · 진녹색으로 한눈에 잘 보이게
        val groupTitle = Ui.text(this, "핸드폰 & 태블릿", 15.5f, R.color.green_700, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(10))
        }
        group.addView(groupTitle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        val c1 = iconCard("📱", "사용시간", titleSp = 16f, bgRes = R.color.green_50, strokeRes = R.color.green_200, padH = 12, padV = 11)
        homeSubUsage = c1.second
        c1.first.setOnClickListener {
            usageDate = Ui.todayStr()
            usageBar.setDate(usageDate, false)
            showScreen(SCR_USAGE)
        }
        val c2 = iconCard("🪙", "초과사용시간 정산", titleSp = 16f, bgRes = R.color.green_50, strokeRes = R.color.green_200, padH = 12, padV = 11)
        homeSubSettle = c2.second
        homeBadgeSettle = Ui.text(this, "0", 11f, R.color.white, true).apply {
            gravity = Gravity.CENTER
            minWidth = dp(24)
            minHeight = dp(24)
            setPadding(dp(7), 0, dp(7), 0)
            background = Ui.pillBg(this@MainActivity, R.color.badge_red, 999, 0)
            visibility = View.GONE
        }
        c2.first.addView(
            homeBadgeSettle,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(8)
                rightMargin = dp(8)
            }
        )
        c2.first.setOnClickListener { showScreen(SCR_SETTLE) }
        row1.addView(c1.first, gridLp(endDp = 5, heightDp = 136))
        row1.addView(c2.first, gridLp(startDp = 5, heightDp = 136))
        group.addView(row1)
        val groupTop = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        groupTop.topMargin = dp(14)
        col.addView(group, groupTop)

        // 그 아래 2열(키오스크 · 용돈기입장) + 2열(영단어 공부 · 📅 가족 스케줄) — v2.4 6칸 대칭(2열×3줄)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val gridTop = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        gridTop.topMargin = dp(12)

        val c3 = iconCard("🛒", "키오스크")
        homeSubKiosk = c3.second
        c3.first.setOnClickListener { openKioskFromHome() }
        val c4 = iconCard("📒", "용돈기입장")
        homeSubAllow = c4.second
        c4.first.setOnClickListener { showScreen(SCR_ALLOWANCE) }
        val c5 = iconCard("📚", "영단어 공부")
        homeSubStudy = c5.second
        c5.first.setOnClickListener {
            studyDate = Ui.todayStr()
            studyBar.setDate(studyDate, false)
            showScreen(SCR_STUDY)
        }
        // v2.4: 마지막 칸 📅 가족 스케줄 — 부제: 오늘 일정 N건 또는 다음 일정 한 줄
        val c6 = iconCard("📅", "가족 스케줄")
        homeSubSched = c6.second
        c6.first.setOnClickListener { showScreen(SCR_SCHEDULE) }

        row2.addView(c3.first, gridLp(endDp = 6))
        row2.addView(c4.first, gridLp(startDp = 6))
        val row3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row3.addView(c5.first, gridLp(endDp = 6))
        row3.addView(c6.first, gridLp(startDp = 6))

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        grid.addView(row2)
        val row3Lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        row3Lp.topMargin = dp(12)
        grid.addView(row3, row3Lp)
        col.addView(grid, gridTop)

        // 맨 아래 안내
        val foot = Ui.text(this, "사용시간은 매일 저녁 9시에 자동으로 부모님께 전송돼요.\n이름·기기·화면 꺼짐 시간 변경은 위 이름을 길게 눌러 부모님 PIN 으로 해요.", 12f, R.color.text_muted, false)
        foot.setLineSpacing(dp(2).toFloat(), 1.15f)
        addTopMargin(col, foot, 18)
        return scroll
    }

    /** c3 카드 부제 (키오스크: TV · 간식) — buildHomeScreen 안에서만 쓰지만 필드로 보관 */
    private lateinit var homeSubKiosk: TextView

    private fun gridLp(startDp: Int = 0, endDp: Int = 0, heightDp: Int = 132): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(0, dp(heightDp), 1f).apply {
            marginStart = dp(startDp)
            marginEnd = dp(endDp)
        }
    }

    /** 라운드 아이콘 카드: (카드 FrameLayout, 부제 TextView) */
    private fun iconCard(
        emoji: String,
        title: String,
        titleSp: Float = 17f,
        bgRes: Int = R.color.card_bg,
        strokeRes: Int = R.color.card_stroke,
        padH: Int = 16,
        padV: Int = 14
    ): Pair<FrameLayout, TextView> {
        val frame = FrameLayout(this).apply {
            background = Ui.cardBg(this@MainActivity, 20, bgRes, strokeRes)
            isClickable = true
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(padH), dp(padV), dp(padH), dp(padV))
        }
        inner.addView(Ui.text(this, emoji, if (padH < 16) 27f else 30f, R.color.text_primary, false))
        inner.addView(Ui.text(this, title, titleSp, R.color.text_primary, true).apply {
            setPadding(0, dp(4), 0, 0)
            maxLines = 2
        })
        val sub = Ui.text(this, "", 13f, R.color.text_secondary, false).apply {
            setPadding(0, dp(2), 0, 0)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        inner.addView(sub)
        frame.addView(inner, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return Pair(frame, sub)
    }

    /** v2.3: 그 날짜의 '다른 기기'(핸드폰↔태블릿) 최신 수신 분 — list 로 받아 캐시해 둔 값 */
    private fun otherMinutesFor(date: String): Int {
        val kid = prefs.kid ?: return 0
        return DeviceUsageCache.otherMinutes(this, kid, date, prefs.deviceType)
    }

    /** v2.3: 홈 사용시간 배지·부제·기기 배지에 로컬 실시간 분 + 다른 기기 최신 분 합산 결과 반영 */
    private fun applyHomeUsage(localMin: Int, date: String) {
        val t = SettleLogic.usageTotal(prefs.deviceType, localMin, otherMinutesFor(date))
        homeSubUsage.text = "오늘 ${Ui.fmtMin(t.totalMin)}"
        homeUsageBadge.text = "📱 ${Ui.fmtMin(t.totalMin)}"
        homeDevice.text = t.badgeText
    }

    private fun refreshHomeData() {
        val kid = prefs.kid
        homeName.text = kid ?: "이름 없음"
        applyAvatar(kid)

        // ⏱️ 오늘 사용시간 (캐시로 먼저 표시 → 백그라운드 집계로 갱신)
        // v2.3: 로컬 실시간 분 + 다른 기기 최신 수신 분 합산 — 기기 배지도 "핸드폰&태블릿"/"핸드폰"/"태블릿"
        val today = Ui.todayStr()
        val cachedMins = Math.round(UsageCache.totalMs(this, today) / 60000.0).toInt()
        applyHomeUsage(cachedMins, today)
        if (UsageCollector.hasPermission(this) && !homeCollectBusy) {
            homeCollectBusy = true
            Thread {
                val res = try {
                    UsageCollector.collect(this)
                } catch (_: Throwable) {
                    null
                }
                runOnUiThread {
                    homeCollectBusy = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (res != null) {
                        val m = Math.round(res.totalMs / 60000.0).toInt()
                        applyHomeUsage(m, Ui.todayStr())
                    }
                    if (currentScreen == SCR_USAGE && usageDate == Ui.todayStr()) refreshUsageInternal(res)
                }
            }.start()
        }

        // 🪙 정산내역 미정산 배지 (🔴 빨간 점 + 숫자)
        val unpaidCount = settleDays.count { it.unpaid }
        if (unpaidCount > 0) {
            homeBadgeSettle.text = if (unpaidCount > 99) "99+" else unpaidCount.toString()
            homeBadgeSettle.visibility = View.VISIBLE
            homeSubSettle.text = "미정산 ${unpaidCount}건"
            homeSubSettle.setTextColor(color(R.color.badge_red))
        } else {
            homeBadgeSettle.visibility = View.GONE
            homeSubSettle.text = "미정산 없음"
            homeSubSettle.setTextColor(color(R.color.text_secondary))
        }

        // 🛒 키오스크
        homeSubKiosk.text = "TV · 간식"

        // 📒 용돈기입장 잔액
        val bal = if (kid != null) AllowanceStore.balance(this, kid) else 0
        homeSubAllow.text = "잔액 ${Ui.fmtNum(bal)}원"

        // 📚 영단어 공부
        val secs = if (kid != null) StudyStore.seconds(this, kid, today) else 0L
        homeSubStudy.text = "오늘 ${StudyStore.fmtShort(secs)} · +${Ui.fmtNum(StudyStore.reward(secs))}칩"

        // 📅 가족 스케줄 (v2.4) — 오늘 일정 N건 또는 다음 일정 한 줄 (마지막으로 받은 목록 기준)
        homeSubSched.text = ScheduleLogic.homeSubtitle(schedules, today)
    }

    private fun applyAvatar(kid: String?) {
        val bmp = circleBitmap(kid)
        if (bmp != null) homeAvatar.setImageBitmap(bmp) else homeAvatar.setImageDrawable(null)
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
        val k = kid ?: return null
        val res = avatarRes(k)
        if (res == 0) return null
        avatarCache[k]?.let { return it }
        return try {
            val src = BitmapFactory.decodeResource(resources, res)
            val size = minOf(src.width, src.height)
            val scaled = Bitmap.createScaledBitmap(src, size, size, true)
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
            avatarCache[k] = out
            out
        } catch (_: Throwable) {
            null
        }
    }

    /* ─────────────────────────── 부모님 PIN · 설정 ─────────────────────────── */

    private fun askParentPin(onOk: () -> Unit) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(InputFilter.LengthFilter(4))
            hint = "부모님 PIN 4자리"
            gravity = Gravity.CENTER
            textSize = 22f
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = Ui.cardBg(this@MainActivity, 12)
        }
        val wrap = FrameLayout(this).apply {
            setPadding(dp(22), dp(8), dp(22), dp(4))
            addView(input, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("부모님 확인")
            .setMessage("부모님 PIN(4자리)을 입력해 주세요")
            .setView(wrap)
            .setNegativeButton("취소", null)
            .setPositiveButton("확인", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (input.text.toString().trim() == PARENT_PIN) {
                    dialog.dismiss()
                    onOk()
                } else {
                    input.setText("")
                    Toast.makeText(this, "PIN이 맞지 않아요", Toast.LENGTH_SHORT).show()
                }
            }
        }
        dialog.show()
    }

    private fun lastSendText(): String {
        val kid = prefs.kid ?: return "아직 이 기기 주인이 정해지지 않았어요"
        val parts = ArrayList<String>()
        parts.add("이 기기: $kid · ${SettleLogic.deviceLabel(prefs.deviceType)}")
        parts.add("매일 오후 9시에 자동으로 전송돼요")
        val today = Ui.todayStr()
        val sentAt = prefs.sentAt(today)
        parts.add(
            when {
                sentAt > 0L -> "오늘 전송 완료 ✓ ${Ui.fmtTimeHm(sentAt)}" + (if (prefs.lastSendOk) " (${prefs.lastSendMinutes}분)" else "")
                prefs.lastSendAt > 0L -> "마지막 시도 ${Ui.fmtDateTime(prefs.lastSendAt)} " +
                    (if (prefs.lastSendOk) "✓ 성공 (${prefs.lastSendMinutes}분)" else "✗ ${prefs.lastSendMsg}")
                else -> "아직 전송 기록이 없어요"
            }
        )
        return parts.joinToString("\n")
    }

    /**
     * 처음 1회: 이름 + 기기 선택 (취소 불가)
     * 이후: 부모님 PIN 통과 후 — 이름/기기 변경 · 화면 꺼짐 시간(15초/30초/1분) · 부모님용 수동 재전송
     */
    private fun showProfileDialog(first: Boolean) {
        val kids = listOf("이산", "이서", "이설", "이수", "이솔")
        // v2.3: 화면 표기는 "핸드폰" — 저장·시트 전송 키(서버 호환)는 "폰"/"태블릿" 그대로
        val deviceLabels = listOf("핸드폰", "태블릿")
        val devices = listOf("폰", "태블릿")
        val timeoutLabels = listOf("15초", "30초", "1분")
        val timeoutVals = listOf("15000", "30000", "60000")

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(4))
        }
        col.addView(Ui.text(this, "이름", 14f, R.color.text_secondary, true))
        val nameGroup = PillGroup(this, kids, kids, if (prefs.kid in kids) prefs.kid else null)
        col.addView(nameGroup.root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        col.addView(Ui.text(this, "기기", 14f, R.color.text_secondary, true).apply { setPadding(0, dp(12), 0, 0) })
        val devGroup = PillGroup(this, deviceLabels, devices, if (prefs.deviceType in devices) prefs.deviceType else "폰")
        col.addView(devGroup.root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        var timeoutGroup: PillGroup? = null
        var levelGroup: PillGroup? = null
        if (!first) {
            col.addView(Ui.text(this, "화면 꺼짐 시간", 14f, R.color.text_secondary, true).apply { setPadding(0, dp(14), 0, 0) })
            val cur = prefs.screenOffMs.toString()
            timeoutGroup = PillGroup(this, timeoutLabels, timeoutVals, if (cur in timeoutVals) cur else "30000")
            col.addView(timeoutGroup.root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            col.addView(Ui.text(this, "길어지면 자동으로 다시 맞춰요 (부모님 PIN 으로만 변경)", 11f, R.color.text_muted).apply { setPadding(0, dp(6), 0, 0) })

            // v2.4: 퀴즈 난이도 — 기본은 아이 이름 기준 자동(이산 중3 · 이서 중1 · 이설·이수·이솔 초6)
            col.addView(Ui.text(this, "영단어 퀴즈 난이도", 14f, R.color.text_secondary, true).apply { setPadding(0, dp(14), 0, 0) })
            val curLv = prefs.quizLevel
            levelGroup = PillGroup(
                this,
                QuizLogic.LEVEL_PILL_LABELS,
                QuizLogic.LEVEL_PILL_VALUES,
                if (curLv in QuizLogic.LEVEL_PILL_VALUES) curLv else QuizLogic.LEVEL_AUTO
            )
            col.addView(levelGroup.root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            col.addView(Ui.text(this, QuizLogic.levelAutoHint(), 11f, R.color.text_muted).apply { setPadding(0, dp(6), 0, 0) })

            val st = Ui.text(this, lastSendText(), 12f, R.color.text_secondary, false).apply {
                setPadding(0, dp(14), 0, 0)
                setLineSpacing(0f, 1.15f)
            }
            col.addView(st)
            val sendBtn = MaterialButton(this).apply {
                text = "지금 시트로 전송 (오늘 사용시간)"
                textSize = 14f
                cornerRadius = dp(12)
                backgroundTintList = ColorStateList.valueOf(color(R.color.green_600))
                setOnClickListener { parentSendNow({ txt -> st.text = txt }, this) }
            }
            col.addView(sendBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        }

        if (first) {
            col.addView(Ui.text(this, "처음 한 번만 고르면 돼요. 나중에 바꾸려면 부모님 PIN 이 필요해요.", 12f, R.color.text_muted).apply { setPadding(0, dp(12), 0, 0) })
        }

        val builder = AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { addView(col) })
            .setCancelable(!first)
            .setPositiveButton(if (first) "시작하기" else "저장", null)
        if (!first) builder.setNegativeButton("닫기", null)
        val dialog = builder.create()
        dialog.setCanceledOnTouchOutside(!first)
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = nameGroup.selected
                if (name == null) {
                    Toast.makeText(this, "이름을 먼저 눌러 주세요", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val dev = devGroup.selected ?: "폰"
                val oldKid = prefs.kid
                prefs.kid = name
                prefs.deviceType = dev
                if (timeoutGroup != null) {
                    val ms = timeoutGroup.selected?.toIntOrNull() ?: 30_000
                    prefs.screenOffMs = ms
                    if (ScreenTimeout.canWrite(this@MainActivity)) ScreenTimeout.set(this@MainActivity, ms)
                }
                if (levelGroup != null) {
                    prefs.quizLevel = levelGroup.selected ?: QuizLogic.LEVEL_AUTO
                }
                dialog.dismiss()
                onProfileApplied(oldKid, name, first)
                Toast.makeText(this@MainActivity, "$name · ${SettleLogic.deviceLabel(dev)} 기기로 저장했어요", Toast.LENGTH_SHORT).show()
            }
        }
        dialog.show()
    }

    private fun onProfileApplied(oldKid: String?, newKid: String?, first: Boolean) {
        val changed = oldKid != newKid
        if (changed) {
            // 다른 아이로 바뀌면 그 아이 데이터만 새로 불러온다
            settleUsage = emptyList()
            settleRecords = emptyList()
            settleDays = emptyList()
            settleHasData = false
            settleError = ""
            settleFetching = false
            settleLastFetchAt = 0L
            settleDateTouched = false
            postSendRefreshedFor = 0L
            settleDate = Ui.addDays(Ui.todayStr(), -1)
            settleBar.setDate(settleDate, false)
            kioskCurrentUrl = ""
            if (studyRunning) pauseStudy(false)
            wordIndex = 0
            studyDate = Ui.todayStr()
            studyBar.setDate(studyDate, false)
            allowDate = Ui.todayStr()
            allowBar.setDate(allowDate, false)
            allowShowAll = true
            usageDate = Ui.todayStr()
            usageBar.setDate(usageDate, false)
        }
        applyAvatar(prefs.kid)
        refreshHomeData()
        // v2.4: 아이·퀴즈 난이도가 바뀌었으면 퀴즈를 새로 만든다 (이름 기준 학년 자동 적용)
        resetQuizForProfile()
        if (currentScreen == SCR_USAGE) refreshUsage()
        if (currentScreen == SCR_SETTLE) renderSettle()
        if (currentScreen == SCR_ALLOWANCE) renderAllowance()
        if (currentScreen == SCR_STUDY) {
            renderStudy()
            maybeAutoStartStudy()
        }
        refreshSettle(force = true)
        if (!first && changed) {
            // 키오스크가 열려 있으면 새 아이 URL 로 다시 불러오게 비워 둔다
            kioskCurrentUrl = ""
        }
    }

    /** 부모님 PIN 통과 후에만 있는 '지금 시트로 전송' — 오늘 기록을 지금 바로 보낸다 */
    private fun parentSendNow(statusSetter: (String) -> Unit, btn: MaterialButton) {
        val kid = prefs.kid
        if (kid == null) {
            statusSetter("먼저 이름을 골라 주세요")
            return
        }
        if (!UsageCollector.hasPermission(this)) {
            statusSetter("① 사용 정보 접근 권한이 필요해요")
            return
        }
        btn.isEnabled = false
        val oldText = btn.text.toString()
        btn.text = "보내는 중…"
        statusSetter("전송 중…")
        Thread {
            val now = System.currentTimeMillis()
            val ok = try {
                UsageSync.refreshConfigIfStale(prefs, now)
                UsageSync.collectAndSendIfDue(this, prefs, now, forceToday = true)
            } catch (_: Throwable) {
                false
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                btn.isEnabled = true
                btn.text = oldText
                statusSetter(lastSendText())
                Toast.makeText(
                    this,
                    if (ok) "시트로 보냈어요 ✓" else "전송 실패 — ${prefs.lastSendMsg}",
                    if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
                ).show()
                refreshHomeData()
                if (currentScreen == SCR_USAGE) refreshUsage()
            }
        }.start()
    }

    /* ─────────────────────────── 1. ⏱️ 핸드폰 시간 ─────────────────────────── */

    private fun buildUsageScreen(): ScrollView {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(color(R.color.bg))
            visibility = View.GONE
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(28))
        }
        scroll.addView(col)

        col.addView(topBar("⏱️ 핸드폰 시간"))

        usageBar = DateBarView(this, usageDate, Ui.todayStr()) { d ->
            usageDate = d
            refreshUsage()
        }
        addTopMargin(col, usageBar.root, 10)

        // 상단 요약 카드 3칸: 사용시간 · 초과시간 · 지불할 칩
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 20, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(12), dp(14), dp(12), dp(12))
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val c1 = summaryCell("사용시간")
        usageTvTime = c1.second
        val c2 = summaryCell("초과시간")
        usageTvOver = c2.second
        val c3 = summaryCell("지불할 칩")
        usageTvChips = c3.second
        row.addView(c1.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(c2.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(c3.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row)
        usageTvRule = Ui.text(this, "", 12f, R.color.text_muted, false).apply {
            setPadding(0, dp(8), 0, 0)
            gravity = Gravity.CENTER
        }
        card.addView(usageTvRule)
        addTopMargin(col, card, 10)

        // v2.3: 요약 카드 바로 아래 합산 내역 한 줄 — "📱 핸드폰 X시간 Y분 + 📟 태블릿 Z분" (다른 기기 기록이 있을 때만)
        usageTvSplit = Ui.text(this, "", 12.5f, R.color.green_700, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(7), dp(4), 0)
            visibility = View.GONE
        }
        col.addView(usageTvSplit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        usageTvInfo = Ui.text(this, "", 12f, R.color.text_secondary, false).apply {
            setPadding(dp(4), dp(8), dp(4), 0)
        }
        col.addView(usageTvInfo)

        // 앱별 목록 카드
        val appsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 20, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        appsCard.addView(Ui.text(this, "앱별 사용시간", 16f, R.color.text_primary, true))
        // v2.3: 앱별 목록은 이 기기 기록만 — 합산(다른 기기 포함) 안내 한 줄
        usageTvScope = Ui.text(this, "", 12f, R.color.text_muted, false).apply {
            setPadding(0, dp(4), 0, 0)
            visibility = View.GONE
        }
        appsCard.addView(usageTvScope)
        usageTvEmpty = Ui.text(this, "아직 기록이 없어요", 14f, R.color.text_secondary, false).apply {
            setPadding(0, dp(10), 0, dp(4))
            visibility = View.GONE
        }
        appsCard.addView(usageTvEmpty)
        usageAppsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        appsCard.addView(usageAppsBox)
        addTopMargin(col, appsCard, 10)

        usageTvExcluded = Ui.text(this, "전화·문자 (계산 제외) — 전화 0분 · 문자 0분", 13f, R.color.text_secondary, false)
        addTopMargin(col, usageTvExcluded, 14)
        return scroll
    }

    private fun refreshUsage() {
        val date = usageDate
        if (!UsageCollector.hasPermission(this)) {
            usageTvTime.text = "-"
            usageTvOver.text = "-"
            usageTvChips.text = "-"
            usageTvRule.text = "${Ui.fmtMin(prefs.freeMin)} 무료 · 초과 30분당 ${prefs.chipPer30}칩"
            usageTvInfo.text = "① 사용 정보 접근을 허용하면 사용시간이 보여요"
            usageAppsBox.removeAllViews()
            usageTvEmpty.visibility = View.VISIBLE
            usageTvEmpty.text = "① 사용 정보 접근을 허용해 주세요"
            usageTvSplit.visibility = View.GONE
            usageTvScope.visibility = View.GONE
            usageTvExcluded.text = "전화·문자 (계산 제외) — 전화 0분 · 문자 0분"
            return
        }
        val today = Ui.todayStr()
        if (date == today) {
            if (usageBusy) return
            usageBusy = true
            Thread {
                val res = try {
                    UsageCollector.collect(this)
                } catch (_: Throwable) {
                    null
                }
                runOnUiThread {
                    usageBusy = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (usageDate == today) refreshUsageInternal(res)
                }
            }.start()
        } else {
            renderUsage(date)
        }
    }

    /** 오늘 집계 결과가 있으면 그것으로, 아니면 캐시에서 그 날짜를 그린다 */
    private fun refreshUsageInternal(res: UsageResult?) {
        if (res != null && usageDate == Ui.todayStr()) {
            renderUsageFromResult(res)
        } else {
            renderUsage(usageDate)
        }
    }

    private fun renderUsageFromResult(res: UsageResult) {
        val mins = Math.round(res.totalMs / 60000.0).toInt()
        val today = Ui.todayStr()
        renderUsageSummary(mins, otherMinutesFor(today))
        val rows = ArrayList<UsageRow>()
        for (a in res.apps) {
            rows.add(UsageRow(a.pkg, a.label, a.ms, a.installedToday && !a.deleted, a.deleted))
        }
        rows.sortByDescending { it.ms }
        renderUsageApps(rows)
        usageTvInfo.text = autoSendInfoText(today)
        val phoneMin = Math.round(res.phoneMs / 60000.0).toInt()
        val smsMin = Math.round(res.smsMs / 60000.0).toInt()
        usageTvExcluded.text = "전화·문자 (계산 제외) — 전화 ${Ui.fmtMin(phoneMin)} · 문자 ${Ui.fmtMin(smsMin)}"
    }

    private fun renderUsage(date: String) {
        val snap = UsageCache.load(this, date)
        val totalMs = snap.values.sumOf { it.maxDurationMs }
        val mins = Math.round(totalMs / 60000.0).toInt()
        // v2.3: 같은 날짜·같은 아이의 '다른 기기' 최신 수신 분(서버 list → 로컬 캐시)을 더해 합산
        renderUsageSummary(mins, otherMinutesFor(date))
        usageTvInfo.text = autoSendInfoText(date)

        val pm = packageManager
        val bounds = UsageCollector.dayBoundsMs(date)
        val rows = ArrayList<UsageRow>()
        for ((pkg, s) in snap) {
            if (s.maxDurationMs <= 0) continue
            val instLabel = UsageCollector.installedLabel(pm, pkg)
            val installed = instLabel != null
            val label = if (installed) instLabel!! else (s.label?.takeIf { it.isNotBlank() } ?: pkg)
            val fit = UsageCollector.firstInstallTime(pm, pkg)
            val newToday = installed && (s.installedToday || (fit != null && fit >= bounds[0] && fit < bounds[1]))
            rows.add(UsageRow(pkg, label, s.maxDurationMs, newToday, !installed))
        }
        rows.sortByDescending { it.ms }
        renderUsageApps(rows)
        val phoneMin = Math.round(UsageCache.phoneMs(this, date) / 60000.0).toInt()
        val smsMin = Math.round(UsageCache.smsMs(this, date) / 60000.0).toInt()
        usageTvExcluded.text = "전화·문자 (계산 제외) — 전화 ${Ui.fmtMin(phoneMin)} · 문자 ${Ui.fmtMin(smsMin)}"
    }

    /**
     * v2.3: 사용시간 탭 상단 요약 — 로컬 실시간 분 + 다른 기기 최신 수신 분 합산 기준.
     *  - 사용시간·초과시간·지불할 칩은 합산 총 시간으로 계산
     *  - 다른 기기 기록이 있으면 요약 카드 바로 아래 "📱 핸드폰 X + 📟 태블릿 Y" 한 줄 + 앱별 목록 안내 1줄
     */
    private fun renderUsageSummary(localMin: Int, otherMin: Int) {
        val t = SettleLogic.usageTotal(prefs.deviceType, localMin, otherMin)
        usageTvTime.text = Ui.fmtMin(t.totalMin)
        val c = SettleLogic.calc(t.totalMin, prefs.freeMin, prefs.chipPer30, prefs.payoutRound100)
        usageTvOver.text = Ui.fmtMin(c.overMin)
        usageTvOver.setTextColor(color(if (c.overMin > 0) R.color.warn_text else R.color.text_primary))
        usageTvChips.text = "${Ui.fmtNum(c.payoutChips)}칩"
        usageTvChips.setTextColor(color(if (c.payoutChips > 0) R.color.warn_text else R.color.green_700))
        usageTvRule.text = "${Ui.fmtMin(prefs.freeMin)} 무료 · 초과 30분당 ${prefs.chipPer30}칩" +
            (if (prefs.payoutRound100) " · 100칩 단위" else "")
        if (t.combined) {
            usageTvSplit.text = t.splitLine
            usageTvSplit.visibility = View.VISIBLE
            usageTvScope.text = "앱별 목록은 이 기기(${SettleLogic.deviceLabel(t.myDevice)}) 기록만 보여요 · 합산 시간에는 ${SettleLogic.deviceLabel(t.otherDevice)} ${Ui.fmtMin(t.otherMin)}이 포함돼요"
            usageTvScope.visibility = View.VISIBLE
        } else {
            usageTvSplit.visibility = View.GONE
            usageTvScope.visibility = View.GONE
        }
    }

    private fun autoSendInfoText(date: String): String {
        val today = Ui.todayStr()
        if (date != today) return "이 날의 사용시간 기록이에요"
        val sentAt = prefs.sentAt(today)
        return when {
            sentAt > 0L -> "오늘 사용시간은 ${Ui.fmtTimeHm(sentAt)}에 부모님께 자동 전송됐어요 ✓"
            else -> "매일 저녁 9시에 자동으로 부모님께 전송돼요"
        }
    }

    private fun renderUsageApps(rows: List<UsageRow>) {
        usageAppsBox.removeAllViews()
        if (rows.isEmpty()) {
            usageTvEmpty.visibility = View.VISIBLE
            usageTvEmpty.text = "이 날은 기록이 없어요"
            return
        }
        usageTvEmpty.visibility = View.GONE
        for (r in rows) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            val name = Ui.text(this, r.label, 15f, if (r.deleted) R.color.text_secondary else R.color.text_primary, false).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            if (r.newToday) {
                val badge = Ui.badge(this, R.color.green_100, R.color.green_700).apply {
                    text = "새로 설치"
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                }
                row.addView(badge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
            }
            if (r.deleted) {
                val badge = Ui.badge(this, R.color.gray_100, R.color.text_secondary).apply {
                    text = "삭제됨"
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                }
                row.addView(badge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
            }

            val time = Ui.text(this, Ui.fmtAppMs(r.ms), 15f, if (r.deleted) R.color.text_secondary else R.color.green_700, true)
            row.addView(time)
            usageAppsBox.addView(row)
        }
    }

    /* ─────────────────────────── 2. 🪙 정산내역 ─────────────────────────── */

    private fun buildSettleScreen(): ScrollView {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(color(R.color.bg))
            visibility = View.GONE
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(28))
        }
        scroll.addView(col)

        settleRefreshBtn = pillButton(this, "↻ 새로고침", R.color.green_100, R.color.green_700) {
            refreshSettle(force = true, manual = true)
        }
        col.addView(topBar("🪙 정산내역", settleRefreshBtn))

        settleTvStatus = Ui.text(this, "", 12f, R.color.text_muted, false).apply {
            setPadding(dp(4), dp(6), dp(4), 0)
        }
        col.addView(settleTvStatus)

        settleBar = DateBarView(this, settleDate, Ui.todayStr()) { d ->
            settleDate = d
            settleDateTouched = true
            renderSettle()
        }
        addTopMargin(col, settleBar.root, 8)

        settleDetailCard = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addTopMargin(col, settleDetailCard, 10)

        addTopMargin(col, Ui.text(this, "기록 있는 날", 16f, R.color.text_primary, true), 16)
        settleDaysBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addTopMargin(col, settleDaysBox, 6)
        return scroll
    }

    /**
     * GET ?action=list (읽기 전용) 로 deviceUsage · records 를 다시 받아 온다.
     *  - 아빠 확정 불필요: deviceUsage 에서 본인 핸드폰+태블릿 합산으로 초과시간·낼 칩을 자동 계산
     *  - v2.3: 받은 deviceUsage 중 본인 것의 다른 기기 최신 분을 DeviceUsageCache 에 캐시 (합산 표시용)
     *          오늘 기록은 21시 이후에만 정산 대상 (SettleLogic.daysFor → isSettleTarget)
     */
    private fun refreshSettle(force: Boolean, manual: Boolean = false) {
        if (!bothPermissionsGranted()) {
            if (manual) Toast.makeText(this, "필수 권한 2개를 먼저 허용해 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        val kid = prefs.kid
        if (kid.isNullOrEmpty()) {
            settleUsage = emptyList()
            settleRecords = emptyList()
            settleDays = emptyList()
            settleHasData = false
            if (currentScreen == SCR_SETTLE) renderSettle()
            if (manual) Toast.makeText(this, "먼저 이 기기 주인을 정해 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        if (settleFetching) return
        val now = System.currentTimeMillis()
        if (!force && now - settleLastFetchAt < LIST_FETCH_AUTO_GAP_MS) return

        settleFetching = true
        settleLastFetchAt = now
        if (currentScreen == SCR_SETTLE) renderSettle()
        if (currentScreen == SCR_SCHEDULE) renderSchedule()

        Thread {
            val res = SheetClient.fetchList(prefs.apiUrl)
            runOnUiThread {
                settleFetching = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (res.ok) {
                    // 무료 시간·칩 단가·지급 모드도 시트 설정과 맞춰 둔다
                    res.config?.let { c -> prefs.saveRemoteConfig(c.freeMin, c.chipPer30, c.payoutMode) }
                    if (prefs.kid != kid) {
                        refreshSettle(force = true)
                        return@runOnUiThread
                    }
                    settleUsage = res.deviceUsage
                    settleRecords = res.records
                    remoteAllowances = res.allowances
                    remoteStudyLogs = res.studyLogs
                    settleHasData = true
                    settleError = ""
                    settleCacheAt = 0L
                    // v2.7: 가족 스케줄 — 아직 못 보낸 로컬 변경(대기열)을 겹쳐서 반영 (삭제 대기 id 는 되살리지 않음)
                    schedules = ScheduleSync.mergeFetched(res.schedules, opsSnapshot())
                    schedulesLoaded = true
                    scheduleLastFetchAt = System.currentTimeMillis()
                    ScheduleStore.save(this, schedules)
                    // v2.4: 용돈기입장 — 시트 Allowance 탭의 내 이름 것만 로컬에 병합, 로컬에만 있는 것은 업로드 대기
                    mergeAllowancesFromSheet(res.allowances)
                    // v2.3: 다른 기기(핸드폰↔태블릿) 최신 사용시간을 본인 것만 로컬 캐시에 저장 (오프라인에도 합산 유지)
                    DeviceUsageCache.putAll(this, res.deviceUsage, kid, Ui.todayStr())
                    // v2.7: 정산내역 캐시 저장 — 다음에 앱을 열 때 0초 표시
                    VacationCache.save(this, res.records, res.deviceUsage)
                    rebuildSettleDays()
                    applySettleDefaultDate()
                    if (currentScreen == SCR_SETTLE) renderSettle()
                    if (currentScreen == SCR_ALLOWANCE) renderAllowance()
                    if (currentScreen == SCR_SCHEDULE) renderSchedule()
                    // 사용시간 탭을 보고 있으면 합산 요약을 바로 다시 그린다
                    if (currentScreen == SCR_USAGE) refreshUsageInternal(null)
                    refreshHomeData()
                    // v2.7: list 를 받은 김에 남은 스케줄 대기열을 이어서 보낸다
                    flushScheduleOps()
                    if (manual) Toast.makeText(this, "새로고침했어요", Toast.LENGTH_SHORT).show()
                } else {
                    settleError = res.error.ifBlank { "연결 실패" }
                    if (currentScreen == SCR_SETTLE) renderSettle()
                    if (currentScreen == SCR_SCHEDULE) renderSchedule()
                    if (manual) Toast.makeText(this, "새로고침 실패 — 연결을 확인해 주세요", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun rebuildSettleDays() {
        val kid = prefs.kid ?: return
        val local = LocalSettleStore.settledDates(this, kid)
        // v2.3: 오늘(today) 기록은 21시(오후 9시) 이후에만 정산 대상 — 낮 실시간 공유로 정산내역·빨간 점이 오염되지 않게
        settleDays = SettleLogic.daysFor(
            settleUsage, kid, settleRecords, local,
            prefs.freeMin, prefs.chipPer30, prefs.payoutRound100,
            Ui.todayStr(), SettleLogic.isAfter21(System.currentTimeMillis())
        )
    }

    /** 기본 선택일: 최신 미정산일이 있으면 그 날, 없으면 어제 */
    private fun applySettleDefaultDate() {
        if (settleDateTouched) return
        val latestUnpaid = settleDays.filter { it.unpaid }.maxByOrNull { it.date }
        val d = latestUnpaid?.date ?: Ui.addDays(Ui.todayStr(), -1)
        settleDate = if (d > Ui.todayStr()) Ui.todayStr() else d
        settleBar.setDate(settleDate, false)
    }

    private fun badgeForDay(day: SettleDay): TextView {
        val badge = if (day.settled) {
            Ui.badge(this, R.color.green_100, R.color.green_700).apply { text = "정산완료" }
        } else if (day.unpaid) {
            Ui.badge(this, R.color.amber_100, R.color.warn_text).apply { text = "정산 대기" }
        } else {
            Ui.badge(this, R.color.gray_100, R.color.text_secondary).apply { text = "낼 칩 없음" }
        }
        return badge
    }

    private fun renderSettle() {
        settleRefreshBtn.alpha = if (settleFetching) 0.4f else 1f
        settleRefreshBtn.isEnabled = !settleFetching
        settleTvStatus.text = when {
            settleFetching && !settleHasData -> "불러오는 중…"
            settleCacheAt > 0 && settleLastFetchAt <= 0 -> "저장된 기록 표시 중 · 새로 불러오는 중…"
            settleError.isNotEmpty() && !settleHasData -> "조회 실패 — $settleError"
            settleError.isNotEmpty() -> "조회 실패 — $settleError (마지막 조회 ${Ui.fmtTimeHm(settleLastFetchAt)})"
            settleLastFetchAt > 0 -> "마지막 조회 ${Ui.fmtTimeHm(settleLastFetchAt)}" + (if (settleFetching) " · 새로고침 중…" else "")
            else -> ""
        }
        settleTvStatus.setTextColor(color(if (settleError.isNotEmpty()) R.color.warn_text else R.color.text_muted))

        // ── 선택한 날짜 자세히 카드 ──
        settleDetailCard.removeAllViews()
        val kid = prefs.kid
        if (kid.isNullOrEmpty()) {
            settleDetailCard.addView(Ui.text(this, "이 기기 주인을 먼저 정해 주세요", 15f, R.color.text_secondary, false))
            settleDaysBox.removeAllViews()
            return
        }
        val day = settleDays.firstOrNull { it.date == settleDate }
        val dcard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 20, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(Ui.text(this, Ui.shortDate(settleDate), 19f, R.color.text_primary, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (day != null) head.addView(badgeForDay(day))
        dcard.addView(head)

        if (day == null) {
            // v2.3: 오늘(today)은 21시 전에는 정산내역에 올리지 않는다 — 헷갈리지 않게 안내
            val pendingToday = settleHasData && settleDate == Ui.todayStr() && !SettleLogic.isAfter21(System.currentTimeMillis())
            val emptyMsg = when {
                pendingToday -> "오늘 기록은 저녁 9시(21시) 정산 이후에 올라와요"
                settleHasData -> "이 날은 기기 사용시간 기록이 없어요"
                else -> "정산 내역을 불러오는 중이에요"
            }
            dcard.addView(Ui.text(this, emptyMsg, 14f, R.color.text_secondary, false).apply { setPadding(0, dp(10), 0, dp(2)) })
            if (settleHasData && !pendingToday) {
                dcard.addView(Ui.text(this, "기록은 매일 저녁 9시에 자동으로 올라와요", 12f, R.color.text_muted, false).apply { setPadding(0, dp(2), 0, 0) })
            }
        } else {
            val breakdown = buildString {
                append("사용시간 ")
                if (day.phoneMin > 0) append("· ${SettleLogic.deviceLabel("폰")} ${Ui.fmtMin(day.phoneMin)} ")
                if (day.tabletMin > 0) append("· 태블릿 ${Ui.fmtMin(day.tabletMin)}")
                if (day.phoneMin <= 0 && day.tabletMin <= 0) append("· 기기 기록")
            }.trim()
            dcard.addView(Ui.text(this, breakdown, 12f, R.color.text_muted, false).apply { setPadding(0, dp(6), 0, dp(2)) })
            dcard.addView(labelRow("사용시간", Ui.fmtMin(day.minutes), R.color.text_primary))
            dcard.addView(labelRow("초과시간", if (day.overMin > 0) Ui.fmtMin(day.overMin) else "없음", if (day.overMin > 0) R.color.warn_text else R.color.text_secondary))
            dcard.addView(labelRow(
                "내야 할 칩",
                if (day.payoutChips > 0) "${Ui.fmtNum(day.payoutChips)}칩" else "0칩",
                if (day.unpaid) R.color.warn_text else if (day.settled) R.color.green_700 else R.color.text_secondary
            ))
            dcard.addView(Ui.text(
                this,
                "사용 ${Ui.fmtMin(prefs.freeMin)}까지 무료 · 초과 30분당 ${prefs.chipPer30}칩" + (if (prefs.payoutRound100) " (100칩 단위)" else ""),
                11.5f, R.color.text_muted, false
            ).apply { setPadding(0, dp(2), 0, 0) })

            if (day.unpaid) {
                val payBtn = MaterialButton(this).apply {
                    text = "확인 · 정산하기"
                    textSize = 17f
                    cornerRadius = dp(14)
                    backgroundTintList = ColorStateList.valueOf(color(R.color.green_600))
                    setTextColor(color(R.color.white))
                    setOnClickListener { openKioskSettle(day.date, day.payoutChips) }
                }
                dcard.addView(payBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)).apply { topMargin = dp(12) })
                dcard.addView(Ui.text(this, "누르면 키오스크 결제 화면으로 바로 넘어가요 (${Ui.fmtNum(day.payoutChips)}칩)", 11.5f, R.color.text_secondary, false).apply {
                    setPadding(0, dp(6), 0, 0)
                    gravity = Gravity.CENTER_HORIZONTAL
                })
            } else if (day.settled) {
                dcard.addView(Ui.text(this, "정산완료 ✓ 이 날의 칩은 모두 냈어요", 13f, R.color.green_700, true).apply { setPadding(0, dp(10), 0, 0) })
            } else {
                dcard.addView(Ui.text(this, "이 날은 낼 칩이 없어요", 13f, R.color.text_secondary, false).apply { setPadding(0, dp(10), 0, 0) })
            }
        }
        settleDetailCard.addView(dcard)

        // ── 기록 있는 날 목록 ──
        settleDaysBox.removeAllViews()
        if (settleDays.isEmpty()) {
            if (settleHasData) {
                settleDaysBox.addView(Ui.text(this, "아직 기기 사용시간 기록이 없어요", 14f, R.color.text_secondary, false).apply { setPadding(dp(4), dp(6), dp(4), 0) })
            }
            return
        }
        for (d in settleDays) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.cardBg(
                    this@MainActivity, 16,
                    if (d.date == settleDate) R.color.green_50 else R.color.card_bg,
                    if (d.date == settleDate) R.color.green_200 else R.color.card_stroke
                )
                setPadding(dp(14), dp(12), dp(14), dp(12))
                isClickable = true
                setOnClickListener {
                    settleBar.setDate(d.date, false)
                    settleDate = d.date
                    settleDateTouched = true
                    renderSettle()
                }
            }
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            left.addView(Ui.text(this, Ui.shortDate(d.date), 15f, R.color.text_primary, true))
            val sub = buildString {
                append("사용 ${Ui.fmtMin(d.minutes)}")
                if (d.overMin > 0) append(" · 초과 ${Ui.fmtMin(d.overMin)}")
            }
            left.addView(Ui.text(this, sub, 12f, R.color.text_secondary, false))
            row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Ui.text(
                this,
                if (d.payoutChips > 0) "${Ui.fmtNum(d.payoutChips)}칩" else "0칩",
                15f,
                if (d.unpaid) R.color.warn_text else R.color.text_muted,
                true
            ).apply { setPadding(0, 0, dp(8), 0) })
            row.addView(badgeForDay(d))
            addTopMargin(settleDaysBox, row, 8)
        }
    }

    /* ─────────────────────────── 3. 🛒 키오스크 WebView ─────────────────────────── */

    private fun buildKioskScreen(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.bg))
            visibility = View.GONE
        }
        val barWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(14), dp(12), dp(8))
        }
        val refresh = pillButton(this, "↻ 새로고침", R.color.green_100, R.color.green_700) {
            // v2.2: 새로고침도 WebView 재생 상태를 확인한 뒤 다시 불러온다
            try {
                kioskWeb?.onResume()
                kioskWeb?.resumeTimers()
            } catch (_: Throwable) {
            }
            kioskWeb?.reload()
        }
        barWrap.addView(topBar("🛒 키오스크", refresh))
        root.addView(barWrap)
        kioskContainer = FrameLayout(this)
        root.addView(kioskContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        return root
    }

    private fun kioskKidUrl(kid: String): String = KIOSK_URL + "&kidApp=1&kid=" + Uri.encode(kid)

    private fun openKioskFromHome() {
        val kid = prefs.kid
        if (kid == null) {
            showProfileDialog(first = true)
            return
        }
        showScreen(SCR_KIOSK)
        ensureKioskLoaded()
        val target = kioskKidUrl(kid)
        if (kioskCurrentUrl != target || !kioskPageReady) {
            // 정산 직행 URL 등 다른 주소였거나 아직 페이지가 준비되지 않았으면(렌더러 종료·로드 실패 포함) 새로 연다
            loadKioskUrl(target)
        } else {
            // v2.2: 같은 키오스크 페이지가 이미 떠 있으면(기록 도중·완료 화면·장부 탭 등) JavaScript 로 1단계(살 것) 첫 화면으로 되돌린다
            kioskResetToStart()
        }
    }

    /** chip-ledger ?kidApp=1 화면을 키오스크 입력 1단계(살 것) 첫 화면으로 초기화 */
    private fun kioskResetToStart() {
        val wv = kioskWeb ?: return
        try {
            wv.onResume()
            wv.resumeTimers()
            wv.visibility = View.VISIBLE
            wv.alpha = 1f
            wv.invalidate()
        } catch (_: Throwable) {
        }
        try {
            wv.evaluateJavascript(
                "(function(){try{var f=window.__chipLedgerResetToStart||window.__kidAppResetStart;if(f){f();}else{location.reload();}}catch(e){}})()",
                null
            )
        } catch (_: Throwable) {
        }
    }

    /** 정산내역 [확인 · 정산하기] → 키오스크 결제 화면(어떤 칩을 냈나요?)으로 직행 */
    private fun openKioskSettle(date: String, chips: Int) {
        val kid = prefs.kid
        if (kid == null) {
            showProfileDialog(first = true)
            return
        }
        showScreen(SCR_KIOSK)
        ensureKioskLoaded()
        val target = kioskKidUrl(kid) + "&settleDate=" + Uri.encode(date) + "&settleChips=" + chips
        loadKioskUrl(target)
    }

    private fun loadKioskUrl(url: String) {
        val wv = kioskWeb ?: return
        kioskCurrentUrl = url
        kioskPageReady = false
        try {
            // v2.2: loadUrl 전에 WebView 를 항상 재생 상태로 (숨감/멈춤 상태에서 새 페이지가 회게 보이는 문제 방지)
            wv.onResume()
            wv.resumeTimers()
            wv.visibility = View.VISIBLE
            wv.alpha = 1f
        } catch (_: Throwable) {
        }
        try {
            wv.loadUrl(url)
        } catch (_: Throwable) {
        }
    }

    /** chip-ledger 가 결제 완료 시 호출: window.AndroidBridge.onSettled(date, chips) */
    inner class KioskBridge {
        @JavascriptInterface
        fun onSettled(date: String?, chips: String?) {
            val d = (date ?: "").trim()
            val c = (chips ?: "").trim().toIntOrNull() ?: 0
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val kid = prefs.kid ?: return@runOnUiThread
                if (Ui.parseDate(d) == null) return@runOnUiThread
                LocalSettleStore.set(this@MainActivity, kid, d, c)
                Toast.makeText(this@MainActivity, "${Ui.shortDate(d)} 정산 완료 ✓ (${Ui.fmtNum(c)}칩)", Toast.LENGTH_LONG).show()
                rebuildSettleDays()
                applySettleDefaultDate()
                if (currentScreen == SCR_SETTLE) renderSettle()
                refreshHomeData()
            }
        }
    }

    /** 키오스크 화면을 처음 열 때만 WebView 를 만들고, 페이지는 loadKioskUrl 로 불러온다 (lazy load) */
    private fun ensureKioskLoaded() {
        if (kioskWeb != null) return
        val wv = WebView(this)
        kioskWeb = wv
        kioskPageReady = false
        wv.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        wv.setBackgroundColor(color(R.color.white))
        wv.alpha = 1f
        wv.visibility = View.VISIBLE

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true          // localStorage (장부·메뉴판·사진 캐시)
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = false
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(false)
            allowFileAccess = false
            cacheMode = WebSettings.LOAD_DEFAULT
        }

        wv.addJavascriptInterface(KioskBridge(), "AndroidBridge")

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                if (url.startsWith(KIOSK_URL_PREFIX)) return false
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    openExternal(url)
                    return true
                }
                return true
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                kioskPageReady = true
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                try {
                    if (request?.isForMainFrame == true) kioskPageReady = false
                } catch (_: Throwable) {
                }
            }

            /** v2.2: 렌더러가 죽으면 빈 화면이 남지 않게 WebView 를 새로 만들어 지금 화면을 다시 불러온다 */
            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                val dead = view ?: kioskWeb
                if (dead != null && dead === kioskWeb) {
                    kioskWeb = null
                    kioskPageReady = false
                    kioskCurrentUrl = ""
                    try {
                        kioskContainer.removeView(dead)
                    } catch (_: Throwable) {
                    }
                    try {
                        dead.destroy()
                    } catch (_: Throwable) {
                    }
                    handler.post {
                        if (isFinishing || isDestroyed) return@post
                        if (currentScreen == SCR_KIOSK) {
                            ensureKioskLoaded()
                            val k = prefs.kid
                            if (k != null) loadKioskUrl(kioskKidUrl(k))
                        }
                    }
                }
                return true
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            /** 바코드 스캔·CCTV 인증샷(getUserMedia) → RESOURCE_VIDEO_CAPTURE 권한 요청 처리 */
            override fun onPermissionRequest(request: PermissionRequest) {
                val res = request.resources
                val wantsVideo = res != null && res.any { it == PermissionRequest.RESOURCE_VIDEO_CAPTURE }
                if (!wantsVideo) {
                    try {
                        request.deny()
                    } catch (_: Throwable) {
                    }
                    return
                }
                val camOk = ContextCompat.checkSelfPermission(
                    this@MainActivity, Manifest.permission.CAMERA
                ) == PackageManager.PERMISSION_GRANTED
                if (camOk) {
                    try {
                        request.grant(res)
                    } catch (_: Throwable) {
                    }
                } else {
                    try {
                        pendingWebPermission?.deny()
                    } catch (_: Throwable) {
                    }
                    pendingWebPermission = request
                    try {
                        cameraPermLauncher.launch(Manifest.permission.CAMERA)
                    } catch (_: Throwable) {
                        pendingWebPermission = null
                        try {
                            request.deny()
                        } catch (_: Throwable) {
                        }
                    }
                }
            }

            /** target="_blank" 링크: 키오스크 바깥 링크는 기본 브라우저로 연다 */
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val url = view?.hitTestResult?.extra ?: return false
                if (url.startsWith("http://") || url.startsWith("https://")) openExternal(url)
                return false
            }
        }

        wv.setDownloadListener { url, _, _, _, _ ->
            when {
                url.startsWith("http://") || url.startsWith("https://") -> openExternal(url)
                url.startsWith("blob:") || url.startsWith("data:") ->
                    Toast.makeText(this, "파일 저장은 크롬 브라우저에서 할 수 있어요", Toast.LENGTH_LONG).show()
            }
        }

        kioskContainer.addView(wv)
    }

    private fun openExternal(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {
        }
    }

    /* ─────────────────────────── 4. 📒 용돈기입장 ─────────────────────────── */

    private fun buildAllowanceScreen(): ScrollView {
        // v2.1 통계 기본 기간 = 이번 달 (월별 ◀ YYYY년 M월 ▶ · 기간 직접 선택은 이번 달 1일~말일로 시작)
        val td = Ui.parseDate(Ui.todayStr())
        if (td != null) {
            allowStatYear = td.year
            allowStatMonth = td.monthValue
            val first = String.format(Locale.KOREA, "%04d-%02d-01", td.year, td.monthValue)
            val lastDay = td.lengthOfMonth()
            val last = String.format(Locale.KOREA, "%04d-%02d-%02d", td.year, td.monthValue, lastDay)
            allowRangeStart = first
            allowRangeEnd = last
        }

        val scroll = ScrollView(this).apply {
            setBackgroundColor(color(R.color.bg))
            visibility = View.GONE
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(28))
        }
        scroll.addView(col)

        val addBtn = pillButton(this, "+ 입력", R.color.green_600, R.color.white) { showAllowanceAddDialog() }
        addBtn.textSize = 14f
        col.addView(topBar("📒 용돈기입장", addBtn))

        // 수입 / 지출 / 잔액 요약 카드 (전체 누적)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 20, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(12), dp(12), dp(12), dp(14))
        }
        card.addView(Ui.text(this, "전체 누적", 12f, R.color.text_secondary, true).apply { setPadding(dp(4), 0, 0, dp(6)) })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val c1 = summaryCell("수입")
        allowTvIn = c1.second
        allowTvIn.setTextColor(color(R.color.green_700))
        val c2 = summaryCell("지출")
        allowTvOut = c2.second
        allowTvOut.setTextColor(color(R.color.red_600))
        val c3 = summaryCell("잔액")
        allowTvBal = c3.second
        row.addView(c1.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(c2.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(c3.first, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row)
        addTopMargin(col, card, 10)

        // v2.1 내역 / 분류 통계 토글
        val viewRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        allowTabList = togglePill("📋 내역", true) { selectAllowView("list") }
        allowTabStats = togglePill("📊 분류 통계", false) { selectAllowView("stats") }
        viewRow.addView(allowTabList, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(5) })
        viewRow.addView(allowTabStats, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(5) })
        addTopMargin(col, viewRow, 12)

        /* ── 내역 화면 ── */
        allowListPane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // 전체 / 수입 / 지출 필터
        allowFilterGroup = PillGroup(this, listOf("전체", "수입", "지출"), listOf("0", "1", "2"), "0") { v ->
            allowFilter = v.toInt()
            renderAllowance()
        }
        allowListPane.addView(allowFilterGroup.root)

        // 날짜별 검색 (◀ YYYY-MM-DD ▶) + 전체 보기 토글
        val dateRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        allowBar = DateBarView(this, allowDate, Ui.todayStr()) { d ->
            allowDate = d
            if (allowShowAll) {
                allowShowAll = false
                paintAllowToggle()
            }
            renderAllowance()
        }
        dateRow.addView(allowBar.root, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        allowToggleAll = Ui.text(this, "전체 보기", 13f, R.color.green_700, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setOnClickListener {
                allowShowAll = !allowShowAll
                paintAllowToggle()
                renderAllowance()
            }
        }
        dateRow.addView(allowToggleAll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8)
        })
        val dateRowLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dateRowLp.topMargin = dp(10)
        allowListPane.addView(dateRow, dateRowLp)
        paintAllowToggle()

        allowListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val listLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        listLp.topMargin = dp(10)
        allowListPane.addView(allowListBox, listLp)

        allowTvEmpty = Ui.text(this, "아직 기록이 없어요 · + 입력을 눌러 적어 보세요", 14f, R.color.text_secondary, false).apply {
            setPadding(dp(4), dp(14), dp(4), 0)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        allowListPane.addView(allowTvEmpty)
        addTopMargin(col, allowListPane, 10)

        /* ── 분류 통계 화면 (월별/기간별 지출·수입 분류 통계) ── */
        allowStatsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        addTopMargin(col, allowStatsBox, 10)
        return scroll
    }

    private fun togglePill(label: String, on: Boolean, onClick: () -> Unit): TextView {
        return Ui.text(this, label, 14f, if (on) R.color.white else R.color.green_700, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(10), dp(8), dp(10))
            background = Ui.pillBg(this@MainActivity, if (on) R.color.green_600 else R.color.white, 12, if (on) 0 else R.color.green_200)
            setOnClickListener { onClick() }
        }
    }

    private fun selectAllowView(view: String) {
        allowView = if (view == "stats") "stats" else "list"
        renderAllowance()
    }

    private fun paintAllowTabs() {
        val stats = allowView == "stats"
        val defs = listOf(allowTabList to !stats, allowTabStats to stats)
        for ((tv, on) in defs) {
            tv.background = Ui.pillBg(this@MainActivity, if (on) R.color.green_600 else R.color.white, 12, if (on) 0 else R.color.green_200)
            tv.setTextColor(color(if (on) R.color.white else R.color.green_700))
        }
        allowListPane.visibility = if (stats) View.GONE else View.VISIBLE
        allowStatsBox.visibility = if (stats) View.VISIBLE else View.GONE
    }

    private fun paintAllowToggle() {
        val on = allowShowAll
        allowToggleAll.background = Ui.pillBg(
            this,
            if (on) R.color.green_600 else R.color.white,
            12,
            if (on) 0 else R.color.green_200
        )
        allowToggleAll.setTextColor(color(if (on) R.color.white else R.color.green_700))
        allowBar.root.alpha = if (on) 0.55f else 1f
    }

    /** v2.2: 용돈기입장에 다시 들어오면 항상 첫 화면 — 📋 내역 탭 · 전체 필터 · 전체 보기 · 오늘 날짜 · 통계는 이번 달 */
    private fun resetAllowanceToFirstPage() {
        allowView = "list"
        allowShowAll = true
        allowFilter = 0
        try {
            allowFilterGroup.setSelected("0")
        } catch (_: Throwable) {
        }
        allowDate = Ui.todayStr()
        try {
            allowBar.setDate(allowDate, false)
            paintAllowToggle()
        } catch (_: Throwable) {
        }
        allowStatMode = "month"
        val td = Ui.parseDate(Ui.todayStr())
        if (td != null) {
            allowStatYear = td.year
            allowStatMonth = td.monthValue
            allowRangeStart = String.format(Locale.KOREA, "%04d-%02d-01", td.year, td.monthValue)
            allowRangeEnd = String.format(Locale.KOREA, "%04d-%02d-%02d", td.year, td.monthValue, td.lengthOfMonth())
        }
    }

    private fun renderAllowance() {
        val kid = prefs.kid ?: return
        val all = AllowanceStore.list(this, kid)
        // v2.2: 전체 내역 기준 거래 직후 누적 잔액 (필터·날짜 검색과 무관하게 그 거래 시점의 진짜 잔액)
        val runningById = AllowanceStore.runningBalances(all)
        val s = AllowanceStore.summary(all)
        allowTvIn.text = "${Ui.fmtNum(s.totalIn)}원"
        allowTvOut.text = "${Ui.fmtNum(s.totalOut)}원"
        allowTvBal.text = "${Ui.fmtNum(s.balance)}원"
        paintAllowTabs()
        if (allowView == "stats") {
            renderAllowanceStats(all)
            return
        }

        val list = all.filter {
            val typeOk = when (allowFilter) {
                1 -> it.isIncome
                2 -> !it.isIncome
                else -> true
            }
            val dateOk = allowShowAll || it.date == allowDate
            typeOk && dateOk
        }.sortedWith(compareByDescending<AllowanceEntry> { it.date }.thenByDescending { it.createdAt })

        allowListBox.removeAllViews()
        if (list.isEmpty()) {
            allowTvEmpty.visibility = View.VISIBLE
            allowTvEmpty.text = when {
                all.isEmpty() -> "아직 기록이 없어요 · + 입력을 눌러 적어 보세요"
                allowShowAll -> "이 조건에 맞는 기록이 없어요"
                else -> "${Ui.dateLabel(allowDate)} 에는 기록이 없어요 · '전체 보기'로 모두 볼 수 있어요"
            }
            return
        }
        allowTvEmpty.visibility = View.GONE
        for (e in list) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = Ui.cardBg(this@MainActivity, 16, R.color.card_bg, R.color.card_stroke)
                setPadding(dp(14), dp(12), dp(12), dp(12))
            }
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            // v2.1: [분류 배지] + 내용(없으면 수입/지출)
            val titleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val cat = AllowanceStore.normalizeCategory(e.category, e.isIncome)
            val badge = Ui.badge(
                this,
                if (e.isIncome) R.color.green_100 else R.color.amber_100,
                if (e.isIncome) R.color.green_700 else R.color.warn_text
            ).apply {
                text = cat
                textSize = 11.5f
                setPadding(dp(8), dp(3), dp(8), dp(3))
            }
            titleRow.addView(badge)
            val title = when {
                e.memo.isNotBlank() -> e.memo
                e.isIncome -> "수입"
                else -> "지출"
            }
            titleRow.addView(Ui.text(this, title, 15.5f, R.color.text_primary, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(6), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            left.addView(titleRow)
            left.addView(Ui.text(this, "사용 날짜 ${e.date}", 12f, R.color.text_secondary, false).apply { setPadding(0, dp(4), 0, 0) })
            // 핵심: 각 내역 카드의 사용 날짜 밑에 회색 작은 글씨로 "최초 입력: YYYY-MM-DD HH:mm"
            left.addView(Ui.text(this, "최초 입력: ${Ui.fmtDateTime(e.createdAt)}", 11f, R.color.text_muted, false).apply {
                setPadding(0, dp(1), 0, 0)
            })
            row.addView(left, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val right = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
            }
            right.addView(Ui.text(
                this,
                (if (e.isIncome) "+" else "-") + Ui.fmtNum(e.amount) + "원",
                16f,
                if (e.isIncome) R.color.green_700 else R.color.red_600,
                true
            ))
            // v2.2: 금액 바로 아래 작은 회색 글씨로 거래 직후 누적 잔액 (예: 잔액 11,490원)
            val afterBal = runningById[e.id]
            if (afterBal != null) {
                right.addView(Ui.text(this, "잔액 ${Ui.fmtNum(afterBal)}원", 11.5f, R.color.text_muted, false).apply {
                    setPadding(0, dp(1), 0, 0)
                    gravity = Gravity.END
                    maxLines = 1
                })
            }
            // v2.2: 수정 · 삭제 버튼 나란히 (수정 → 기존 값 미리 채운 '용돈 기록 수정' 모달)
            val acts = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            val editBtn = Ui.text(this, "수정", 12f, R.color.green_700, true).apply {
                setPadding(dp(10), dp(8), dp(8), dp(2))
                gravity = Gravity.END
                setOnClickListener { showAllowanceAddDialog(e) }
            }
            val del = Ui.text(this, "삭제", 12f, R.color.red_600, true).apply {
                setPadding(dp(8), dp(8), 0, dp(2))
                gravity = Gravity.END
                setOnClickListener { askDeleteAllowance(e) }
            }
            acts.addView(editBtn)
            acts.addView(del)
            right.addView(acts)
            row.addView(right)
            addTopMargin(allowListBox, row, 8)
        }
    }

    /* ── v2.1 분류 통계 (월별 / 기간 직접 선택) ── */

    private fun allowPeriodRange(): Pair<String, String> {
        if (allowStatMode == "range") {
            val s = allowRangeStart.ifBlank { Ui.todayStr() }
            val e = allowRangeEnd.ifBlank { Ui.todayStr() }
            return if (s <= e) s to e else e to s
        }
        val ym = String.format(Locale.KOREA, "%04d-%02d", allowStatYear, allowStatMonth)
        return "$ym-01" to "$ym-31"
    }

    private fun pickAllowDate(current: String, onPick: (String) -> Unit) {
        val cur = Ui.parseDate(current) ?: Ui.parseDate(Ui.todayStr()) ?: return
        try {
            android.app.DatePickerDialog(this, { _, y, m, d ->
                onPick(String.format(Locale.KOREA, "%04d-%02d-%02d", y, m + 1, d))
            }, cur.year, cur.monthValue - 1, cur.dayOfMonth).show()
        } catch (_: Throwable) {
        }
    }

    private fun allowDateBox(date: String, onClick: () -> Unit): TextView {
        return Ui.text(this, "📅 $date", 14f, R.color.text_primary, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(11), dp(8), dp(11))
            background = Ui.cardBg(this@MainActivity, 12, R.color.white, R.color.green_200)
            setOnClickListener { onClick() }
        }
    }

    private fun categoryColorRes(cat: String): Int = when (cat) {
        "간식" -> R.color.cat_4
        "식사" -> R.color.cat_5
        "학용품" -> R.color.cat_3
        "쇼핑" -> R.color.cat_2
        "취미" -> R.color.cat_0
        "용돈" -> R.color.cat_0
        "선물" -> R.color.cat_5
        "심부름" -> R.color.cat_2
        else -> R.color.cat_1
    }

    private fun fmtPct(p: Double): String {
        val r = Math.round(p * 10.0) / 10.0
        return if (Math.abs(r - Math.round(r)) < 0.05) "${Math.round(r)}%"
        else String.format(Locale.KOREA, "%.1f%%", r)
    }

    /** 가로 진행 막대 (회색 트랙 + 색상 채움) — pct 0~100 */
    private fun categoryBar(pct: Float, colorRes: Int): LinearLayout {
        val p = pct.coerceIn(0f, 100f)
        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Ui.pillBg(this@MainActivity, R.color.cat_track, 999, 0)
        }
        if (p > 0f) {
            val w = p.coerceAtLeast(1.2f)
            val fill = View(this).apply { background = Ui.pillBg(this@MainActivity, colorRes, 999, 0) }
            track.addView(fill, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, w))
            if (w < 100f) {
                track.addView(View(this), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 100f - w))
            }
        }
        return track
    }

    private fun categoryStatRow(cat: String, amount: Int, pct: Double): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(Ui.text(this, cat, 15.5f, R.color.text_primary, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(Ui.text(this, "${Ui.fmtNum(amount)}원", 15f, R.color.text_primary, true).apply {
            setPadding(0, 0, dp(8), 0)
        })
        head.addView(Ui.text(this, fmtPct(pct), 13.5f, R.color.text_secondary, true))
        box.addView(head)
        val bar = categoryBar(pct.toFloat(), categoryColorRes(cat))
        val barLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10))
        barLp.topMargin = dp(6)
        box.addView(bar, barLp)
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(14)
        box.layoutParams = lp
        return box
    }

    private fun renderAllowanceStats(all: List<AllowanceEntry>) {
        allowStatsBox.removeAllViews()
        val today = Ui.todayStr()
        val td = Ui.parseDate(today)

        val (start, end) = allowPeriodRange()
        val sum = AllowanceStore.periodSummary(all, start, end)
        val tIn = sum.totalIn
        val tOut = sum.totalOut
        val outCats = AllowanceStore.categoryTotals(all, start, end, isIncome = false)
        val inCats = AllowanceStore.categoryTotals(all, start, end, isIncome = true)

        // ── 기간 선택: 월별 (◀ YYYY년 M월 ▶) / 기간 직접 선택 (시작일 ~ 종료일) ──
        val periodCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 20, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val mBtn = togglePill("월별", allowStatMode == "month") { allowStatMode = "month"; renderAllowance() }
        val rBtn = togglePill("기간 직접 선택", allowStatMode == "range") { allowStatMode = "range"; renderAllowance() }
        modeRow.addView(mBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(5) })
        modeRow.addView(rBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(5) })
        periodCard.addView(modeRow)

        if (allowStatMode == "month") {
            val nav = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, 0)
            }
            val prev = pillButton(this, "◀", R.color.green_100, R.color.green_700) {
                var ym = allowStatYear * 12 + (allowStatMonth - 1) - 1
                allowStatYear = ym / 12
                allowStatMonth = ym % 12 + 1
                renderAllowance()
            }
            prev.gravity = Gravity.CENTER
            prev.setPadding(dp(16), dp(9), dp(16), dp(9))
            val curYM = if (td != null) td.year * 12 + (td.monthValue - 1) else Int.MAX_VALUE
            val selYM = allowStatYear * 12 + (allowStatMonth - 1)
            val canNext = selYM < curYM
            val next = pillButton(this, "▶", R.color.green_100, R.color.green_700) {
                var ym = allowStatYear * 12 + (allowStatMonth - 1) + 1
                allowStatYear = ym / 12
                allowStatMonth = ym % 12 + 1
                renderAllowance()
            }
            next.gravity = Gravity.CENTER
            next.setPadding(dp(16), dp(9), dp(16), dp(9))
            next.isEnabled = canNext
            next.isClickable = canNext
            next.alpha = if (canNext) 1f else 0.3f
            nav.addView(prev)
            nav.addView(Ui.text(this, "${allowStatYear}년 ${allowStatMonth}월", 17f, R.color.green_900, true).apply {
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            nav.addView(next)
            periodCard.addView(nav)
        } else {
            val rangeRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, 0)
            }
            val startBox = allowDateBox(allowRangeStart) {
                pickAllowDate(allowRangeStart) {
                    allowRangeStart = it
                    if (allowRangeEnd.isBlank() || allowRangeEnd < it) allowRangeEnd = it
                    renderAllowance()
                }
            }
            val endBox = allowDateBox(allowRangeEnd) {
                pickAllowDate(allowRangeEnd) {
                    allowRangeEnd = it
                    if (allowRangeStart.isBlank() || allowRangeStart > it) allowRangeStart = it
                    renderAllowance()
                }
            }
            rangeRow.addView(startBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            rangeRow.addView(Ui.text(this, "~", 16f, R.color.text_secondary, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(6), 0, dp(6), 0)
            })
            rangeRow.addView(endBox, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            periodCard.addView(rangeRow)
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(10)
            allowStatsBox.addView(periodCard, lp)
        }
        if (allowStatMode == "month") {
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.topMargin = dp(10)
            allowStatsBox.addView(periodCard, lp)
        }

        val isThisMonth = allowStatMode == "month" && td != null &&
            allowStatYear == td.year && allowStatMonth == td.monthValue
        val ratio = if (tIn > 0) tOut * 100.0 / tIn else -1.0
        val pctText = if (ratio >= 0) String.format(Locale.KOREA, "%.1f%%", ratio) else "—"
        val sumLabel = when {
            allowStatMode == "range" -> "선택 기간 수입 대비 지출"
            isThisMonth -> "이번 달 수입 대비 지출"
            else -> "${allowStatYear}년 ${allowStatMonth}월 수입 대비 지출"
        }
        val subText = if (tIn > 0) "${Ui.fmtNum(tOut)}원 / ${Ui.fmtNum(tIn)}원"
        else "수입 없음 · 지출 ${Ui.fmtNum(tOut)}원"

        // ── 지출 분류 카드 ──
        val outCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 20, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        outCard.addView(Ui.text(this, "지출 분류", 18f, R.color.green_900, true))

        val sumBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 16, R.color.green_50, R.color.green_100)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        sumBox.addView(Ui.text(this, sumLabel, 13f, R.color.green_700, true))
        sumBox.addView(Ui.text(this, pctText, 30f, R.color.green_900, true).apply { setPadding(0, dp(4), 0, 0) })
        sumBox.addView(Ui.text(this, subText, 13f, R.color.text_secondary, false).apply { setPadding(0, dp(2), 0, 0) })
        val topBar = categoryBar(if (ratio >= 0) ratio.toFloat() else 0f, R.color.green_600)
        val topBarLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10))
        topBarLp.topMargin = dp(10)
        sumBox.addView(topBar, topBarLp)
        val sumLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        sumLp.topMargin = dp(12)
        outCard.addView(sumBox, sumLp)

        outCard.addView(Ui.text(this, "총 수입 대비 분류별 지출 비율", 13f, R.color.text_secondary, false).apply {
            setPadding(0, dp(16), 0, 0)
        })
        if (outCats.isEmpty()) {
            outCard.addView(Ui.text(this, "이 기간에는 지출이 없어요", 14f, R.color.text_muted, false).apply {
                setPadding(0, dp(12), 0, 0)
            })
        } else {
            for ((cat, amt) in outCats) {
                val pct = if (tIn > 0) amt * 100.0 / tIn else 0.0
                outCard.addView(categoryStatRow(cat, amt, pct))
            }
        }
        val outLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        outLp.topMargin = dp(12)
        allowStatsBox.addView(outCard, outLp)

        // ── 수입 분류 카드 ──
        val inCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 20, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val inHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        inHead.addView(Ui.text(this, "수입 분류", 18f, R.color.green_900, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        inHead.addView(Ui.text(this, "${Ui.fmtNum(tIn)}원", 18f, R.color.green_700, true))
        inCard.addView(inHead)
        inCard.addView(Ui.text(this, "총 수입 대비 분류별 수입 비율", 13f, R.color.text_secondary, false).apply {
            setPadding(0, dp(12), 0, 0)
        })
        if (inCats.isEmpty()) {
            inCard.addView(Ui.text(this, "이 기간에는 수입이 없어요", 14f, R.color.text_muted, false).apply {
                setPadding(0, dp(12), 0, 0)
            })
        } else {
            for ((cat, amt) in inCats) {
                val pct = if (tIn > 0) amt * 100.0 / tIn else 0.0
                inCard.addView(categoryStatRow(cat, amt, pct))
            }
        }
        val inLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        inLp.topMargin = dp(12)
        allowStatsBox.addView(inCard, inLp)
    }

    /* ─────────────────────── v2.4: 용돈기입장 ↔ 시트 Allowance 탭 ─────────────────────── */

    /**
     * GET ?action=list 의 allowances 에서 **내 이름(Prefs.kid)만** 골라 로컬에 병합한다.
     *  - 시트에만 있는 내역 → 로컬로 가져와 보여 준다 (부모님 앱에서 넣은 것 등)
     *  - 시트에 없는 로컬 내역 → save 대기로 올려 시트에 upsert (기존 로컬 내역 최초 1회 안전 업로드)
     *  - 삭제 대기 중인 id 는 시트에 남아 있어도 되살리지 않는다
     * 병합이 끝나면 대기 중인 변경을 바로 시트로 보낸다(flush).
     */
    private fun mergeAllowancesFromSheet(remote: List<RemoteAllowance>) {
        val kid = prefs.kid ?: return
        val pending = AllowanceStore.pendingOps(this, kid)
        val pendingDeletes = AllowanceSync.pendingDeleteIds(pending)
        val local = AllowanceStore.list(this, kid)
        val remoteMine = AllowanceSync.mine(remote, kid)
        val merged = AllowanceSync.merge(local, remoteMine, pendingDeletes)
        if (merged != local) AllowanceStore.replace(this, kid, merged)
        for (e in AllowanceSync.pendingUploads(merged, remoteMine, pendingDeletes)) {
            AllowanceStore.addPendingOp(this, kid, PendingOp(AllowanceSync.OP_SAVE, e.id))
        }
        if (AllowanceStore.pendingOps(this, kid).isNotEmpty()) flushAllowanceOps(kid)
    }

    /** 대기 중인 용돈 변경(save/delete)을 순서대로 시트에 보낸다 — 실패하면 거기서 멈추고 다음 기회에 재시도 */
    private fun flushAllowanceOps(kid: String, round: Int = 0) {
        if (allowanceFlushing) return
        if (prefs.kid != kid) return
        if (AllowanceStore.pendingOps(this, kid).isEmpty()) return
        allowanceFlushing = true
        Thread {
            var failed = false
            try {
                var guard = 0
                while (guard < 60) {
                    guard++
                    val ops = AllowanceStore.pendingOps(this, kid)
                    val op = ops.firstOrNull() ?: break
                    val ok = try {
                        if (op.op == AllowanceSync.OP_DELETE) {
                            SheetClient.deleteAllowance(prefs.apiUrl, op.id).ok
                        } else {
                            val entry = AllowanceStore.list(this, kid).firstOrNull { it.id == op.id }
                            if (entry == null) true else SheetClient.saveAllowance(prefs.apiUrl, kid, entry).ok
                        }
                    } catch (_: Throwable) {
                        false
                    }
                    if (!ok) {
                        failed = true
                        break
                    }
                    AllowanceStore.removePendingOp(this, kid, op)
                }
            } finally {
                runOnUiThread {
                    allowanceFlushing = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    // 보내는 동안 새로 생긴 대기가 있으면 한 번 더 (실패 직후 · 연속 3번 넘게 남으면 다음 기회 — ticker · 화면 진입)
                    if (!failed && round < 2 && prefs.kid == kid && AllowanceStore.pendingOps(this, kid).isNotEmpty()) {
                        flushAllowanceOps(kid, round + 1)
                    }
                }
            }
        }.start()
    }

    /* ─────────────────────── v2.4: 영단어 공부 시간 → 시트 StudyLog 탭 ─────────────────────── */

    /** 오늘 공부 시간이 마지막 전송보다 늘었을 때만 시트 StudyLog 로 보낸다 (화면 이탈 · 일시정지 때) */
    private fun sendStudyIfChanged() {
        val kid = prefs.kid ?: return
        val today = Ui.todayStr()
        val secs = StudyStore.seconds(this, kid, today)
        if (!StudySyncLogic.shouldSend(prefs.studySentSec(today), secs)) return
        val now = System.currentTimeMillis()
        if (now - studySendAttemptAt < 3_000L) return
        studySendAttemptAt = now
        Thread {
            try {
                StudySync.sendIfChanged(this, prefs, today)
            } catch (_: Throwable) {
            }
        }.start()
    }

    private fun askDeleteAllowance(e: AllowanceEntry) {
        AlertDialog.Builder(this)
            .setTitle("기록 삭제")
            .setMessage("${e.memo.ifBlank { if (e.isIncome) "수입" else "지출" }} · ${Ui.fmtNum(e.amount)}원 (${e.date})\n이 기록을 지울까요?")
            .setNegativeButton("취소", null)
            .setPositiveButton("삭제") { _, _ ->
                val kid = prefs.kid ?: return@setPositiveButton
                AllowanceStore.delete(this, kid, e.id)
                // v2.4: 시트 Allowance 탭에서도 지운다 (지워질 때까지 같은 id 가 되살아나지 않게 delete 대기)
                AllowanceStore.addPendingOp(this, kid, PendingOp(AllowanceSync.OP_DELETE, e.id))
                flushAllowanceOps(kid)
                renderAllowance()
                refreshHomeData()
                Toast.makeText(this, "삭제했어요", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showAllowanceAddDialog(edit: AllowanceEntry? = null) {
        if (prefs.kid == null) {
            showProfileDialog(first = true)
            return
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(4))
        }

        fun input(hint: String, inputType: Int): EditText {
            return EditText(this).apply {
                this.hint = hint
                this.inputType = inputType
                textSize = 16f
                setTextColor(color(R.color.text_primary))
                setHintTextColor(color(R.color.text_muted))
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = Ui.cardBg(this@MainActivity, 12, R.color.white, R.color.card_stroke)
            }
        }

        // v2.1: + 수입 / - 지출 토글 (본인 전용 — 구성원 선택 없음)
        // v2.2: 수정이면 기존 수입/지출·분류를 미리 선택해 둔다
        val curEdit = edit
        var type = if (curEdit != null && curEdit.isIncome) "in" else "out"
        var cat = if (curEdit != null) AllowanceStore.normalizeCategory(curEdit.category, curEdit.isIncome)
                  else AllowanceStore.categoriesFor(false).first()   // 지출 기본 = 간식
        val typeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val typeIn = Ui.text(this, "+ 수입", 15f, R.color.text_secondary, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(14))
        }
        val typeOut = Ui.text(this, "− 지출", 15f, R.color.text_secondary, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(14))
        }
        typeRow.addView(typeIn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(5) })
        typeRow.addView(typeOut, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(5) })

        lateinit var paintType: () -> Unit
        paintType = {
            for ((tv, key) in listOf(typeIn to "in", typeOut to "out")) {
                val on = type == key
                tv.background = Ui.pillBg(
                    this@MainActivity,
                    if (on) R.color.green_100 else R.color.white,
                    14,
                    if (on) R.color.green_600 else R.color.card_stroke
                )
                tv.setTextColor(color(if (on) R.color.green_900 else R.color.text_secondary))
            }
        }

        val catBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var paintCats: () -> Unit
        paintCats = {
            catBox.removeAllViews()
            val cats = AllowanceStore.categoriesFor(type == "in")
            var idx = 0
            while (idx < cats.size) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (j in 0 until 3) {
                    val k = idx + j
                    if (k >= cats.size) {
                        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                        continue
                    }
                    val c = cats[k]
                    val on = c == cat
                    val tv = Ui.text(this, c, 14.5f, if (on) R.color.white else R.color.green_700, true).apply {
                        gravity = Gravity.CENTER
                        setPadding(dp(4), dp(11), dp(4), dp(11))
                        background = Ui.pillBg(this@MainActivity, if (on) R.color.green_600 else R.color.white, 12, if (on) 0 else R.color.green_200)
                        setOnClickListener { cat = c; paintCats() }
                    }
                    row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = if (j < 2) dp(6) else 0
                    })
                }
                val rlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                rlp.topMargin = dp(6)
                catBox.addView(row, rlp)
                idx += 3
            }
        }
        typeIn.setOnClickListener {
            if (type != "in") {
                type = "in"
                cat = AllowanceStore.categoriesFor(true).first()
                paintType()
                paintCats()
            }
        }
        typeOut.setOnClickListener {
            if (type != "out") {
                type = "out"
                cat = AllowanceStore.categoriesFor(false).first()
                paintType()
                paintCats()
            }
        }
        paintType()
        paintCats()

        col.addView(typeRow)

        val amount = input("금액 (원)", InputType.TYPE_CLASS_NUMBER)
        if (curEdit != null) amount.setText(curEdit.amount.toString())
        col.addView(Ui.text(this, "금액 (원)", 13f, R.color.text_secondary, true).apply { setPadding(0, dp(14), 0, 0) })
        col.addView(amount, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        val dateEt = input("YYYY-MM-DD (눌러서 달력에서 고르기)", InputType.TYPE_CLASS_TEXT)
        dateEt.setText(if (curEdit != null) curEdit.date else Ui.todayStr())
        dateEt.isFocusable = false
        dateEt.isClickable = true
        dateEt.setOnClickListener {
            val cur = Ui.parseDate(dateEt.text.toString().trim()) ?: Ui.parseDate(Ui.todayStr())
            if (cur != null) {
                try {
                    android.app.DatePickerDialog(this@MainActivity, { _, y, m, dd ->
                        dateEt.setText(String.format(Locale.KOREA, "%04d-%02d-%02d", y, m + 1, dd))
                    }, cur.year, cur.monthValue - 1, cur.dayOfMonth).show()
                } catch (_: Throwable) {
                }
            }
        }
        col.addView(Ui.text(this, "날짜", 13f, R.color.text_secondary, true).apply { setPadding(0, dp(14), 0, 0) })
        val dateRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        dateRow.addView(dateEt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val todayBtn = pillButton(this, "오늘", R.color.green_100, R.color.green_700) { dateEt.setText(Ui.todayStr()) }
        dateRow.addView(todayBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        col.addView(dateRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        col.addView(Ui.text(this, "분류", 13f, R.color.text_secondary, true).apply { setPadding(0, dp(14), 0, 0) })
        col.addView(catBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })

        val memo = input("무엇을 받거나 사용했나요?", InputType.TYPE_CLASS_TEXT)
        if (curEdit != null) memo.setText(curEdit.memo)
        col.addView(Ui.text(this, "내용 (선택)", 13f, R.color.text_secondary, true).apply { setPadding(0, dp(14), 0, 0) })
        col.addView(memo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (curEdit != null) "용돈 기록 수정" else "용돈 기록 추가")
            .setView(ScrollView(this).apply { addView(col) })
            .setNegativeButton("취소", null)
            .setPositiveButton("저장하기", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val amt = amount.text.toString().trim().toIntOrNull()
                if (amt == null || amt <= 0) {
                    Toast.makeText(this, "금액을 숫자로 적어 주세요", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val dstr = dateEt.text.toString().trim()
                val d = Ui.parseDate(dstr)
                if (d == null || String.format(Locale.KOREA, "%04d-%02d-%02d", d.year, d.monthValue, d.dayOfMonth) != dstr) {
                    Toast.makeText(this, "날짜를 YYYY-MM-DD 형식으로 적어 주세요", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val kid = prefs.kid ?: return@setOnClickListener
                val isIncome = type == "in"
                val targetId: String
                if (curEdit != null) {
                    // v2.2: 수정 — 최초 입력 시각(createdAt)·id 는 그대로 유지한다
                    AllowanceStore.update(
                        this, kid, curEdit.id, dstr,
                        isIncome = isIncome,
                        amount = amt,
                        memo = memo.text.toString(),
                        category = AllowanceStore.normalizeCategory(cat, isIncome)
                    )
                    targetId = curEdit.id
                } else {
                    val added = AllowanceStore.add(
                        this, kid, dstr,
                        isIncome = isIncome,
                        amount = amt,
                        memo = memo.text.toString(),
                        category = AllowanceStore.normalizeCategory(cat, isIncome)
                    )
                    targetId = added.id
                }
                dialog.dismiss()
                // v2.4: 시트 Allowance 탭에 실시간 반영 (saveAllowance upsert · 실패하면 대기에 남아 재시도)
                AllowanceStore.addPendingOp(this, kid, PendingOp(AllowanceSync.OP_SAVE, targetId))
                flushAllowanceOps(kid)
                renderAllowance()
                refreshHomeData()
                Toast.makeText(this, if (curEdit != null) "수정했어요" else "저장했어요", Toast.LENGTH_SHORT).show()
            }
        }
        dialog.show()
    }

    /* ─────────────────────────── 5. 📚 영단어 공부 ─────────────────────────── */

    private fun loadWords() {
        // v2.7: 기본 28단어(assets/words28.json) + quiz_extra.json(defEn·dialog·extraEx 2세트) + 마지막 원격 단어 캐시
        assetWords = try {
            val txt = assets.open("words28.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val arr = JSONArray(txt)
            val out = ArrayList<Word>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    Word(
                        word = o.optString("word", ""),
                        date = o.optString("date", ""),
                        pos = o.optString("pos", ""),
                        mean = o.optString("mean", ""),
                        pron = o.optString("pron", ""),
                        past = o.optString("past", "—"),
                        ing = o.optString("ing", "—"),
                        pl = o.optString("pl", "—"),
                        deriv = o.optString("deriv", "—"),
                        tip = o.optString("tip", ""),
                        exEn = o.optString("exEn", ""),
                        exKo = o.optString("exKo", "")
                    )
                )
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
        quizExtraMap = loadQuizExtra()
        remoteWords = WordsCache.load(this)
        wordsFetchedAt = WordsCache.fetchedAt(this)
        applyWords()
    }

    /** v2.7: assets/quiz_extra.json — 단어별 defEn · dialog · extraEx[{en, ko}] 2세트 */
    private fun loadQuizExtra(): Map<String, QuizExtraAsset> {
        val out = HashMap<String, QuizExtraAsset>()
        try {
            val txt = assets.open("quiz_extra.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val o = JSONObject(txt)
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = o.optJSONObject(k) ?: continue
                val ex = ArrayList<QuizExample>()
                val arr = v.optJSONArray("extraEx")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val eo = arr.optJSONObject(i) ?: continue
                        val en = eo.optString("en", "").trim()
                        if (en.isNotEmpty()) ex.add(QuizExample(en, eo.optString("ko", "").trim()))
                    }
                }
                out[k.lowercase(Locale.ROOT)] = QuizExtraAsset(
                    defEn = v.optString("defEn", "").trim(),
                    dialog = v.optString("dialog", "").trim(),
                    extraEx = ex
                )
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /** v2.7: 기본 28단어 + 원격 Words 병합 → words · quizWords 갱신 */
    private fun applyWords() {
        words = WordsSync.merge(assetWords, remoteWords)
        quizWords = buildQuizWords(words)
    }

    /**
     * v2.7: word(소문자) 기준으로 quiz_extra 의 영영풀이·대화·추가 예문(extraEx 2세트)을 붙인 퀴즈용 단어 목록.
     * 원격 단어의 defEn/dialog 가 있으면 그쪽을 우선한다.
     */
    private fun buildQuizWords(list: List<Word>): List<QuizWord> {
        return list.map { w ->
            val e = quizExtraMap[w.word.lowercase(Locale.ROOT)]
            QuizWord(
                word = w.word, pos = w.pos, mean = w.mean, pron = w.pron,
                past = w.past, ing = w.ing, pl = w.pl, deriv = w.deriv,
                tip = w.tip, exEn = w.exEn, exKo = w.exKo, date = w.date,
                defEn = w.defEn.ifBlank { e?.defEn ?: "" },
                dialog = w.dialog.ifBlank { e?.dialog ?: "" },
                extraEx = e?.extraEx ?: emptyList()
            )
        }
    }

    /**
     * v2.7: GET ?action=words 로 시트 Words 탭의 원격 단어를 읽어 병합한다 (앱 재설치 없이 새 단어 추가).
     *  - 기본 28단어 + 마지막 캐시를 먼저 보여 주고, 성공하면 원격 우선으로 단어장·퀴즈를 바꿔 끼운다.
     *  - 실패해도 화면은 기본 28단어로 그대로 동작한다.
     */
    private fun refreshWords(manual: Boolean) {
        if (wordsFetching) return
        if (prefs.apiUrl.isBlank()) return
        val now = System.currentTimeMillis()
        if (!manual && now - wordsFetchedAt < WORDS_FETCH_GAP_MS) return
        wordsFetching = true
        wordsFetchedAt = now
        Thread {
            val res = try {
                SheetClient.fetchWords(prefs.apiUrl)
            } catch (_: Throwable) {
                SheetClient.WordsResult(false, emptyList(), "network")
            }
            runOnUiThread {
                wordsFetching = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (res.ok) {
                    remoteWords = res.words
                    WordsCache.save(this, res.words, System.currentTimeMillis())
                    applyWords()
                    if (currentScreen == SCR_STUDY) {
                        if (studyTab == "quiz") renderQuiz() else renderStudyDeck()
                    }
                } else if (wordsFetchedAt == now) {
                    // 실패하면 다음 간격 뒤에 다시 시도할 수 있게 시각을 되돌림
                    wordsFetchedAt = 0L
                }
            }
        }.start()
    }

    private fun initTts() {
        try {
            tts = TextToSpeech(this) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    try {
                        tts?.language = Locale.US
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (_: Throwable) {
            tts = null
            ttsReady = false
        }
    }

    private fun speakWord(word: String) {
        val t = tts
        if (t == null || !ttsReady) {
            Toast.makeText(this, "발음 엔진을 준비 중이에요. 잠시 후 다시 눌러 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val res = t.setLanguage(Locale.US)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                Toast.makeText(this, "영어 음성 엔진(TTS)이 없어서 발음을 들려줄 수 없어요", Toast.LENGTH_LONG).show()
                return
            }
            t.speak(word, TextToSpeech.QUEUE_FLUSH, null, "word")
        } catch (_: Throwable) {
            Toast.makeText(this, "발음을 들려주지 못했어요", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildStudyScreen(): ScrollView {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(color(R.color.bg))
            visibility = View.GONE
            isFillViewport = true
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(28))
        }
        scroll.addView(col)

        col.addView(topBar("📚 영단어 공부"))

        // v2.4: 상단 세그먼트 탭 — 📖 단어장 | 🧩 퀴즈 (퀴즈를 푸는 동안에도 공부 시간 자동 카운트 유지)
        val studyTabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        studyTabDeck = togglePill("📖 단어장", true) { selectStudyTab("deck") }
        studyTabQuiz = togglePill("🧩 퀴즈", false) { selectStudyTab("quiz") }
        studyTabRow.addView(studyTabDeck, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(5) })
        studyTabRow.addView(studyTabQuiz, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(5) })
        addTopMargin(col, studyTabRow, 10)

        // 단어장(날짜별 단어 카드) 영역 — 퀴즈 탭에서는 숨긴다
        studyDeckPane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(studyDeckPane)

        studyBar = DateBarView(this, studyDate, Ui.todayStr()) { d ->
            studyDate = d
            onStudyDateChanged()
        }
        addTopMargin(studyDeckPane, studyBar.root, 8)

        // 공부 시간 카드 — 시작/일시정지 버튼 없음: 탭에 들어오면 자동으로 쌓이고, 2분 가만히 있으면 자동 멈춤
        val timerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 20, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val timerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val timerLeft = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        studyTvLabel = Ui.text(this, "오늘 공부 시간", 13f, R.color.text_secondary, false)
        timerLeft.addView(studyTvLabel)
        studyTvTime = Ui.text(this, "0초", 30f, R.color.green_900, true).apply { setPadding(0, dp(2), 0, 0) }
        timerLeft.addView(studyTvTime)
        timerRow.addView(timerLeft, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val rewardCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
        }
        rewardCol.addView(Ui.text(this, "공부 보상", 12f, R.color.text_secondary, false).apply { gravity = Gravity.END })
        studyTvReward = Ui.text(this, "+0칩", 22f, R.color.green_700, true).apply {
            setPadding(0, dp(2), 0, 0)
            gravity = Gravity.END
        }
        rewardCol.addView(studyTvReward)
        rewardCol.addView(Ui.text(this, "30분당 500칩", 11.5f, R.color.text_muted, false).apply {
            setPadding(0, dp(1), 0, 0)
            gravity = Gravity.END
        })
        timerRow.addView(rewardCol)
        timerCard.addView(timerRow)

        studyTvStatus = Ui.text(this, "", 12f, R.color.warn_text, true).apply {
            setPadding(0, dp(8), 0, 0)
            visibility = View.GONE
        }
        timerCard.addView(studyTvStatus)
        addTopMargin(col, timerCard, 10)

        // 🔍 검색 — 영어 단어 철자 또는 한글 뜻 실시간 검색
        studySearch = EditText(this).apply {
            hint = "🔍 영어 단어 · 한글 뜻 검색"
            textSize = 15f
            setSingleLine(true)
            setTextColor(color(R.color.text_primary))
            setHintTextColor(color(R.color.text_muted))
            background = Ui.pillBg(this@MainActivity, R.color.white, 14, R.color.green_200)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            inputType = InputType.TYPE_CLASS_TEXT
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString() ?: ""
                    if (q == studyQuery) return
                    studyQuery = q
                    wordIndex = 0
                    touchStudy()
                    studyDeck.resetPosition()
                    renderStudyDeck()
                }
            })
        }
        addTopMargin(studyDeckPane, studySearch, 10)

        // 정렬 토글 2개: A~Z 알파벳순 / 날짜순(최신 단어가 맨 위)
        val sortRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        studySortAlpha = sortPill("A~Z 알파벳순")
        studySortDate = sortPill("날짜순 (최신 먼저)")
        studySortAlpha.setOnClickListener { selectStudySort("alpha") }
        studySortDate.setOnClickListener { selectStudySort("date") }
        sortRow.addView(studySortAlpha, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(5) })
        sortRow.addView(studySortDate, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(5) })
        addTopMargin(studyDeckPane, sortRow, 8)

        // 현재 / 전체 + ◀ ▶ 보조 버튼 (카드 슬라이드 외에 탭으로도 이동)
        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        studyBtnPrev = pillButton(this, "◀ 이전", R.color.green_100, R.color.green_700) { stepWord(-1) }
        studyBtnPrev.gravity = Gravity.CENTER
        studyBtnPrev.setPadding(dp(12), dp(9), dp(12), dp(9))
        studyBtnNext = pillButton(this, "다음 ▶", R.color.green_600, R.color.white) { stepWord(1) }
        studyBtnNext.gravity = Gravity.CENTER
        studyBtnNext.setPadding(dp(12), dp(9), dp(12), dp(9))
        studyTvCounter = Ui.text(this, "0 / 0", 15f, R.color.green_900, true).apply { gravity = Gravity.CENTER }
        navRow.addView(studyBtnPrev)
        navRow.addView(studyTvCounter, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        navRow.addView(studyBtnNext)
        addTopMargin(studyDeckPane, navRow, 10)

        // 좌우 슬라이드 상세 단어 카드 (화면에 큼직한 카드 1장을 바로 표시)
        studyDeck = StudyDeckView(this).apply {
            onSwipe = { dir -> stepWord(dir) }
        }
        val cardHost = studyDeck.cardView as FrameLayout
        studyCardBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 22, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(16), dp(16), dp(16), dp(18))
        }
        cardHost.addView(studyCardBox, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))
        addTopMargin(studyDeckPane, studyDeck, 10)

        studyDeckPane.addView(Ui.text(this, "카드를 왼쪽·오른쪽으로 밀면 다음·이전 단어로 넘어가요", 11.5f, R.color.text_muted, false).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        })

        // v2.4: 🧩 퀴즈 영역 — 단어장 탭에서는 숨긴다
        studyQuizPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        quizBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        studyQuizPane.addView(quizBox)
        addTopMargin(col, studyQuizPane, 10)

        paintStudyTabs()
        return scroll
    }

    private fun sortPill(label: String): TextView {
        return Ui.text(this, label, 13.5f, R.color.green_700, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(10), dp(6), dp(10))
        }
    }

    private fun paintStudySort() {
        for ((tv, key) in listOf(studySortAlpha to "alpha", studySortDate to "date")) {
            val on = studySort == key
            tv.background = Ui.pillBg(this, if (on) R.color.green_600 else R.color.white, 12, if (on) 0 else R.color.green_200)
            tv.setTextColor(color(if (on) R.color.white else R.color.green_700))
        }
    }

    private fun selectStudySort(key: String) {
        if (key != studySort) {
            studySort = key
            wordIndex = 0
            studyDeck.resetPosition()
        }
        touchStudy()
        paintStudySort()
        renderStudyDeck()
    }

    private fun onStudyDateChanged() {
        if (studyDate != Ui.todayStr()) {
            if (studyRunning) pauseStudy(false)
        }
        renderStudy()
        maybeAutoStartStudy()
    }

    private fun renderStudy() {
        val kid = prefs.kid ?: return
        val today = Ui.todayStr()
        val isToday = studyDate == today
        val secs = StudyStore.seconds(this, kid, studyDate)
        studyTvLabel.text = if (isToday) "오늘 공부 시간" else "${Ui.shortDate(studyDate)} 공부 시간"
        studyTvTime.text = StudyStore.fmtTime(secs)
        studyTvReward.text = "+${Ui.fmtNum(StudyStore.reward(secs))}칩"
        paintStudySort()
        updateStudyStatus()
        if (studyTab == "quiz") renderQuiz() else renderStudyDeck()
    }

    private fun renderStudyTimer(secs: Long) {
        studyTvTime.text = StudyStore.fmtTime(secs)
        studyTvReward.text = "+${Ui.fmtNum(StudyStore.reward(secs))}칩"
    }

    /** 타이머 아래 작은 상태 문구 — 자동 일시정지 / 지난 날 / 이름 선택 전 */
    private fun updateStudyStatus() {
        val today = Ui.todayStr()
        when {
            studyDate != today -> {
                studyTvStatus.text = "지난 날 기록이에요 · 보기만 할 수 있어요"
                studyTvStatus.setTextColor(color(R.color.text_muted))
                studyTvStatus.visibility = View.VISIBLE
            }
            studyRunning -> studyTvStatus.visibility = View.GONE
            studyPaused -> {
                studyTvStatus.text = "일시정지됨 (화면을 만지면 이어집니다)"
                studyTvStatus.setTextColor(color(R.color.warn_text))
                studyTvStatus.visibility = View.VISIBLE
            }
            prefs.kid == null -> {
                studyTvStatus.text = "이름을 고르면 공부 시간이 자동으로 쌓여요"
                studyTvStatus.setTextColor(color(R.color.text_muted))
                studyTvStatus.visibility = View.VISIBLE
            }
            else -> studyTvStatus.visibility = View.GONE
        }
    }

    /** 정렬 + 검색이 적용된 현재 단어 목록 */
    private fun studyList(): List<Word> {
        val sorted = when (studySort) {
            "alpha" -> words.sortedWith(compareBy<Word>({ it.word.lowercase(Locale.US) }, { it.date }))
            else -> words.sortedWith(compareByDescending<Word> { it.date }.thenBy { it.word.lowercase(Locale.US) })
        }
        val q = studyQuery.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return sorted
        return sorted.filter { w ->
            w.word.lowercase(Locale.US).contains(q) || w.mean.lowercase(Locale.ROOT).contains(q)
        }
    }

    private fun renderStudyDeck() {
        val list = studyList()
        if (list.isEmpty()) {
            wordIndex = 0
            studyTvCounter.text = "0 / 0"
            setDeckNavEnabled(false)
            studyDeck.canSwipe = false
            renderStudyCard(null)
            return
        }
        if (wordIndex !in list.indices) wordIndex = 0
        studyTvCounter.text = "${wordIndex + 1} / ${list.size}"
        val multi = list.size > 1
        setDeckNavEnabled(multi)
        studyDeck.canSwipe = multi
        renderStudyCard(list[wordIndex])
    }

    private fun setDeckNavEnabled(on: Boolean) {
        for (b in listOf(studyBtnPrev, studyBtnNext)) {
            b.isEnabled = on
            b.isClickable = on
            b.alpha = if (on) 1f else 0.35f
        }
    }

    /** "2026.12.28 (월)" */
    private fun studyDateLabel(date: String): String {
        val d = Ui.parseDate(date) ?: return date
        return String.format(Locale.KOREA, "%04d.%02d.%02d (%s)", d.year, d.monthValue, d.dayOfMonth, Ui.weekdayKo(d))
    }

    private fun renderStudyCard(w: Word?) {
        studyCardBox.removeAllViews()
        if (words.isEmpty()) {
            studyCardBox.addView(studyEmptyCard("단어를 불러오지 못했어요"))
            return
        }
        if (w == null) {
            val q = studyQuery.trim()
            studyCardBox.addView(studyEmptyCard("🔍 ‘$q’에 맞는 단어가 없어요.\n\n다른 철자나 한글 뜻으로 다시 검색해 보세요.\n검색창을 비우면 28개 단어가 모두 다시 보여요."))
            return
        }

        // 날짜 배지
        val badgeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dateBadge = Ui.badge(this, R.color.green_100, R.color.green_700).apply {
            text = "📅 ${studyDateLabel(w.date)}"
            textSize = 12.5f
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        badgeRow.addView(dateBadge)
        studyCardBox.addView(badgeRow)

        // 영단어 + 한글발음 + 🔊 발음 듣기(TTS)
        val wordRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        val wordCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wordCol.addView(Ui.text(this, w.word, 36f, R.color.green_900, true))
        wordCol.addView(Ui.text(this, "발음 [${w.pron}]", 15f, R.color.text_secondary, false).apply { setPadding(0, dp(2), 0, 0) })
        wordRow.addView(wordCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val ttsBtn = MaterialButton(this).apply {
            text = "🔊 발음 듣기"
            textSize = 13.5f
            cornerRadius = dp(12)
            backgroundTintList = ColorStateList.valueOf(color(R.color.green_600))
            setTextColor(color(R.color.white))
            isAllCaps = false
            minWidth = 0
            setOnClickListener { speakWord(w.word) }
        }
        wordRow.addView(ttsBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
        studyCardBox.addView(wordRow)

        // 품사 · 한글 뜻
        studyCardBox.addView(Ui.text(this, "${w.pos} · ${w.mean}", 18f, R.color.text_primary, true).apply {
            setPadding(0, dp(10), 0, 0)
            setLineSpacing(dp(2).toFloat(), 1.1f)
        })

        // 어형 변형
        addCardSection("어형 변형", buildString {
            append("과거 · 과거분사: ${w.past}\n")
            append("-ing · 3인칭 단수: ${w.ing}\n")
            append("복수형: ${w.pl}\n")
            append("파생어: ${w.deriv}")
        }, topDp = 12)
        // 문법 · 스펠링 팁
        addCardSection("문법 · 스펠링 팁", w.tip.ifBlank { "—" }, topDp = 10)
        // 쉬운 예문 + 한글 해석
        addCardSection("쉬운 예문", "${w.exEn}\n${w.exKo}", topDp = 10)
    }

    private fun studyEmptyCard(msg: String): TextView {
        return Ui.text(this, msg, 15f, R.color.text_secondary, false).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(38), dp(8), dp(38))
            setLineSpacing(dp(3).toFloat(), 1.15f)
        }
    }

    private fun addCardSection(title: String, body: String, topDp: Int) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 14, R.color.green_50, R.color.green_100)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        box.addView(Ui.text(this, title, 12.5f, R.color.green_700, true))
        box.addView(Ui.text(this, body, 15f, R.color.text_primary, false).apply {
            setPadding(0, dp(4), 0, 0)
            setLineSpacing(dp(3).toFloat(), 1.12f)
        })
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(topDp)
        studyCardBox.addView(box, lp)
    }

    private fun stepWord(delta: Int) {
        val list = studyList()
        if (list.isEmpty()) return
        wordIndex = ((wordIndex + delta) % list.size + list.size) % list.size
        touchStudy()
        renderStudyDeck()
    }

    private fun startStudy() {
        if (studyRunning) return
        if (studyDate != Ui.todayStr() || prefs.kid == null) return
        studyRunning = true
        studyPaused = false
        studyIdle = 0
        updateStudyStatus()
        handler.removeCallbacks(studyTick)
        handler.postDelayed(studyTick, 1000L)
    }

    private fun pauseStudy(auto: Boolean) {
        if (!studyRunning) {
            if (studyDate == Ui.todayStr() && currentScreen == SCR_STUDY) {
                studyPaused = true
                updateStudyStatus()
            }
            return
        }
        studyRunning = false
        handler.removeCallbacks(studyTick)
        if (studyDate == Ui.todayStr()) studyPaused = true
        updateStudyStatus()
        if (auto) {
            Toast.makeText(this, "2분 동안 조작이 없어서 잠시 멈췄어요 · 화면을 만지면 이어집니다", Toast.LENGTH_SHORT).show()
        }
        // v2.4: 일시정지·화면 이탈 때 오늘 공부 시간을 시트 StudyLog 로 (늘었을 때만)
        if (studyDate == Ui.todayStr()) sendStudyIfChanged()
        refreshHomeDataIfHome()
    }

    private fun refreshHomeDataIfHome() {
        if (currentScreen == SCR_HOME && mainShown) refreshHomeData()
    }

    /* ─────────────────────── v2.4: 📚 영단어 공부 — 📖 단어장 | 🧩 퀴즈 ─────────────────────── */

    /** 상단 세그먼트 탭 전환 — 퀴즈로 가면 문제가 없을 때 새 퀴즈를 만든다 (타이머는 계속) */
    private fun selectStudyTab(tab: String) {
        val target = if (tab == "quiz") "quiz" else "deck"
        if (target != studyTab) hideStudyKeyboard()
        studyTab = target
        paintStudyTabs()
        if (studyTab == "quiz") {
            if (quizQuestions.isEmpty()) newQuiz()
            renderQuiz()
        } else {
            renderStudyDeck()
        }
        touchStudy()
    }

    private fun paintStudyTabs() {
        val quiz = studyTab == "quiz"
        for ((tv, on) in listOf(studyTabDeck to !quiz, studyTabQuiz to quiz)) {
            tv.background = Ui.pillBg(this@MainActivity, if (on) R.color.green_600 else R.color.white, 12, if (on) 0 else R.color.green_200)
            tv.setTextColor(color(if (on) R.color.white else R.color.green_700))
        }
        if (::studyDeckPane.isInitialized) studyDeckPane.visibility = if (quiz) View.GONE else View.VISIBLE
        if (::studyQuizPane.isInitialized) studyQuizPane.visibility = if (quiz) View.VISIBLE else View.GONE
    }

    /** 지금 이 기기 아이·설정에 맞는 퀴즈 난이도 (자동이면 이름 기준: 이산 중3 · 이서 중1 · 이설·이수·이솔 초6) */
    private fun currentQuizLevel(): String = QuizLogic.resolveLevel(prefs.quizLevel, prefs.kid)

    /** v2.4: 28단어에서 중복 없이 랜덤 N문제로 새 퀴즈를 만든다 */
    private fun newQuiz(count: Int = quizCount) {
        val total = quizWords.size
        val n = if (total <= 0) 0 else if (count <= 0 || count > total) total else count
        quizQuestions = if (total > 0) QuizLogic.generate(quizWords, currentQuizLevel(), n, System.nanoTime()) else emptyList()
        quizRetryMode = false
        quizIndex = 0
        quizAnswered = false
        quizCorrect = 0
        quizWrong = emptyList()
        quizFinished = false
        quizSelectedOption = -1
        quizInputText = ""
        quizBuiltFor = (prefs.kid ?: "") + "|" + currentQuizLevel()
    }

    private fun renderQuiz() {
        quizBox.removeAllViews()
        quizInputView = null
        val kid = prefs.kid
        val level = currentQuizLevel()
        val total = quizWords.size
        if (quizQuestions.isEmpty() && kid != null && total > 0) newQuiz()

        // ── 머리 카드: 아이 · 난이도(학년 자동) + 새 퀴즈 버튼 ──
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 18, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headRow.addView(
            Ui.text(this, "🎯 ${kid ?: "이름 없음"} · ${QuizLogic.levelLabel(level)} 난이도", 15.5f, R.color.green_900, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        val newBtn = pillButton(this, "🔄 새 퀴즈", R.color.green_100, R.color.green_700) {
            newQuiz()
            touchStudy()
            renderQuiz()
        }
        newBtn.textSize = 12.5f
        newBtn.setPadding(dp(10), dp(8), dp(10), dp(8))
        headRow.addView(newBtn)
        head.addView(headRow)
        head.addView(
            Ui.text(
                this,
                "${QuizLogic.levelDescription(level)}\n설정: ${QuizLogic.levelSettingLabel(prefs.quizLevel, kid)} · 단어 ${total}개",
                12f, R.color.text_secondary, false
            ).apply {
                setPadding(0, dp(6), 0, 0)
                setLineSpacing(dp(2).toFloat(), 1.12f)
            }
        )
        addTopMargin(quizBox, head, 0)

        if (quizWords.isEmpty()) {
            val msg = Ui.text(this, "단어를 불러오지 못했어요", 15f, R.color.text_secondary, false).apply {
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(30), dp(8), dp(30))
            }
            addTopMargin(quizBox, msg, 10)
            return
        }

        // ── 문제 수 선택: 5문제 | 10문제 | 전체 ──
        val counts = QuizLogic.countChoices(total)
        val countRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((i, n) in counts.withIndex()) {
            val on = quizCount == n || (quizCount >= total && n == total)
            val p = togglePill(QuizLogic.countLabel(n, total), on) {
                quizCount = n
                newQuiz(n)
                touchStudy()
                renderQuiz()
            }
            p.textSize = 13f
            p.setPadding(dp(4), dp(9), dp(4), dp(9))
            countRow.addView(p, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = if (i < counts.size - 1) dp(5) else 0
            })
        }
        addTopMargin(quizBox, countRow, 8)

        // ── 결과 화면 ──
        if (quizFinished) {
            val totalQ = quizQuestions.size
            val pct = QuizLogic.scorePercent(quizCorrect, totalQ)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.cardBg(this@MainActivity, 20, R.color.green_50, R.color.green_200)
                setPadding(dp(16), dp(14), dp(16), dp(16))
            }
            card.addView(
                Ui.text(
                    this,
                    if (quizRetryMode && quizWrong.isEmpty()) "🎉 틀린 문제를 모두 맞혔어요!" else "🎉 퀴즈 결과",
                    15f, R.color.green_700, true
                )
            )
            card.addView(Ui.text(this, "${quizCorrect} / ${totalQ}", 38f, R.color.green_900, true).apply { setPadding(0, dp(6), 0, 0) })
            card.addView(
                Ui.text(this, "${pct}점 · 맞힘 ${quizCorrect} · 틀림 ${quizWrong.size}", 15f, R.color.text_primary, true).apply {
                    setPadding(0, dp(4), 0, 0)
                }
            )
            addTopMargin(quizBox, card, 10)

            if (quizWrong.isNotEmpty()) {
                quizBox.addView(Ui.text(this, "틀린 단어 ${quizWrong.size}개", 15f, R.color.text_primary, true).apply { setPadding(dp(2), dp(14), 0, dp(4)) })
                for (wq in quizWrong) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = Ui.cardBg(this@MainActivity, 14, R.color.card_bg, R.color.card_stroke)
                        setPadding(dp(12), dp(11), dp(12), dp(11))
                    }
                    row.addView(Ui.text(this, "❌ ${wq.word}", 16f, R.color.red_600, true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    row.addView(Ui.text(this, wq.meaning, 13f, R.color.text_secondary, false))
                    val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    lp.topMargin = dp(6)
                    quizBox.addView(row, lp)
                }
            }
            if (quizWrong.isNotEmpty()) {
                val retry = pillButton(this, "🔁 틀린 문제만 다시 풀기 (${quizWrong.size}문제)", R.color.green_600, R.color.white) { quizRetryWrong() }
                retry.textSize = 14.5f
                retry.setPadding(dp(12), dp(13), dp(12), dp(13))
                addTopMargin(quizBox, retry, 14)
            }
            val again = pillButton(this, "🔄 새 퀴즈 시작 (${quizQuestions.size}문제)", R.color.green_100, R.color.green_700) {
                newQuiz()
                touchStudy()
                renderQuiz()
            }
            again.textSize = 14.5f
            again.setPadding(dp(12), dp(13), dp(12), dp(13))
            addTopMargin(quizBox, again, 8)
            return
        }

        // ── 문제 ──
        val q = quizQuestions.getOrNull(quizIndex) ?: return
        val progRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        progRow.addView(
            Ui.text(this, "문제 ${quizIndex + 1} / ${quizQuestions.size}" + if (quizRetryMode) " · 다시 풀기" else "", 14f, R.color.green_700, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        progRow.addView(Ui.text(this, "✅ $quizCorrect · ❌ ${quizWrong.size}", 13.5f, R.color.text_secondary, true))
        addTopMargin(quizBox, progRow, 12)

        val qCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 20, R.color.green_50, R.color.green_200)
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        qCard.addView(Ui.text(this, QuizLogic.typeInstruction(q.type), 13f, R.color.green_700, true))
        qCard.addView(
            Ui.text(this, q.prompt, if (q.type == QuizLogic.T_MEANING4) 30f else 21f, R.color.text_primary, true).apply {
                setPadding(0, dp(8), 0, 0)
                setLineSpacing(dp(3).toFloat(), 1.15f)
            }
        )
        if (q.sub.isNotBlank()) {
            qCard.addView(
                Ui.text(this, q.sub, 14f, R.color.green_700, true).apply {
                    setPadding(0, dp(10), 0, 0)
                    setLineSpacing(dp(2).toFloat(), 1.12f)
                }
            )
        }
        // 주관식 빈칸에만 (첫 글자, 글자 수) 힌트 — 보기(단어 목록)는 제공하지 않는다
        if (q.hint.isNotBlank()) {
            qCard.addView(Ui.text(this, "힌트: ${q.hint}", 14.5f, R.color.warn_text, true).apply { setPadding(0, dp(8), 0, 0) })
        }
        addTopMargin(quizBox, qCard, 8)

        // ── 답안 입력 ──
        if (q.isChoice) {
            if (q.options.size <= 2) {
                // 괄호 2지선다 — 두 보기를 한 줄에
                val optsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for ((i, opt) in q.options.withIndex()) {
                    val tv = quizOptionView(q, i, opt, compact = true)
                    optsRow.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = if (i == 0) 0 else dp(5)
                        marginEnd = if (i == q.options.size - 1) 0 else dp(5)
                    })
                }
                addTopMargin(quizBox, optsRow, 10)
            } else {
                for ((i, opt) in q.options.withIndex()) {
                    val tv = quizOptionView(q, i, opt, compact = false)
                    val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    lp.topMargin = if (i == 0) dp(10) else dp(6)
                    quizBox.addView(tv, lp)
                }
            }
        } else {
            val et = EditText(this).apply {
                hint = "영단어를 쓰세요"
                textSize = 21f
                setSingleLine(true)
                setTextColor(color(if (!quizAnswered) R.color.text_primary else if (quizWrong.none { it.id == q.id }) R.color.green_700 else R.color.red_600))
                setHintTextColor(color(R.color.text_muted))
                background = Ui.pillBg(
                    this@MainActivity,
                    if (!quizAnswered) R.color.white else if (quizWrong.none { it.id == q.id }) R.color.green_100 else R.color.red_100,
                    14,
                    if (!quizAnswered) R.color.green_200 else if (quizWrong.none { it.id == q.id }) R.color.green_600 else R.color.red_600
                )
                setPadding(dp(14), dp(13), dp(14), dp(13))
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                isEnabled = !quizAnswered
                if (quizInputText.isNotEmpty()) setText(quizInputText)
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: Editable?) {
                        if (!quizAnswered) quizInputText = s?.toString() ?: ""
                    }
                })
                setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                        quizAnswerTyped()
                        true
                    } else false
                }
            }
            quizInputView = et
            val etLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            etLp.topMargin = dp(10)
            quizBox.addView(et, etLp)
            if (!quizAnswered) {
                val okBtn = pillButton(this, "확인", R.color.green_600, R.color.white) { quizAnswerTyped() }
                okBtn.textSize = 15f
                okBtn.setPadding(dp(12), dp(13), dp(12), dp(13))
                addTopMargin(quizBox, okBtn, 8)
            }
        }

        // ── 채점 결과 + 어형 변형 · 문법 해설 카드 (답을 보는 즉시) + 다음 문제 ──
        if (quizAnswered) {
            val wasRight = quizWrong.none { it.id == q.id }
            val banner = Ui.text(
                this,
                if (wasRight) "✅ 정답! ${q.word}" else "❌ 아쉬워요 · 정답은 '${q.word}'",
                17f,
                if (wasRight) R.color.green_700 else R.color.red_600,
                true
            ).apply {
                setPadding(dp(14), dp(11), dp(14), dp(11))
                background = Ui.pillBg(this@MainActivity, if (wasRight) R.color.green_100 else R.color.red_100, 14, 0)
            }
            addTopMargin(quizBox, banner, 12)

            val expCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.cardBg(this@MainActivity, 16, R.color.card_bg, R.color.card_stroke)
                setPadding(dp(14), dp(12), dp(14), dp(13))
            }
            expCard.addView(Ui.text(this, "📘 어형 변형 · 문법 해설", 13.5f, R.color.green_700, true))
            expCard.addView(
                Ui.text(this, q.explanation, 14.5f, R.color.text_primary, false).apply {
                    setPadding(0, dp(6), 0, 0)
                    setLineSpacing(dp(3).toFloat(), 1.15f)
                }
            )
            addTopMargin(quizBox, expCard, 8)

            val last = quizIndex >= quizQuestions.size - 1
            val nextBtn = pillButton(this, if (last) "결과 보기 ▶" else "다음 문제 ▶", R.color.green_600, R.color.white) { quizNext() }
            nextBtn.textSize = 15f
            nextBtn.setPadding(dp(12), dp(13), dp(12), dp(13))
            addTopMargin(quizBox, nextBtn, 12)

            try {
                expCard.post {
                    try {
                        expCard.requestRectangleOnScreen(android.graphics.Rect(0, 0, expCard.width, expCard.height + dp(4)))
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    /** 선택형 보기 하나 — 답하기 전에는 탭 가능, 답한 뒤에는 정답(초록) · 고른 오답(빨강) 표시 */
    private fun quizOptionView(q: QuizQuestion, index: Int, text: String, compact: Boolean): TextView {
        val correct = index == q.answerIndex
        val picked = quizSelectedOption == index
        val fillRes = when {
            quizAnswered && correct -> R.color.green_100
            quizAnswered && picked && !correct -> R.color.red_100
            else -> R.color.white
        }
        val strokeRes = when {
            quizAnswered && correct -> R.color.green_600
            quizAnswered && picked && !correct -> R.color.red_600
            quizAnswered -> R.color.card_stroke
            else -> R.color.green_200
        }
        val textColorRes = when {
            quizAnswered && correct -> R.color.green_700
            quizAnswered && picked && !correct -> R.color.red_600
            quizAnswered -> R.color.text_muted
            else -> R.color.text_primary
        }
        val label = if (compact) "( $text )" else text
        return Ui.text(this, label, if (compact) 19f else 16f, textColorRes, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), if (compact) dp(15) else dp(13), dp(8), if (compact) dp(15) else dp(13))
            setLineSpacing(dp(2).toFloat(), 1.1f)
            background = Ui.pillBg(this@MainActivity, fillRes, 14, strokeRes)
            if (!quizAnswered) {
                isClickable = true
                setOnClickListener { quizAnswerChoice(index) }
            }
        }
    }

    private fun quizAnswerTyped() {
        val q = quizQuestions.getOrNull(quizIndex) ?: return
        if (quizAnswered || q.isChoice) return
        val input = (quizInputView?.text?.toString() ?: quizInputText).trim()
        if (input.isEmpty()) {
            Toast.makeText(this, "답을 입력해 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        quizInputText = input
        applyQuizGrade(q, QuizLogic.isCorrect(q, input))
    }

    private fun quizAnswerChoice(index: Int) {
        val q = quizQuestions.getOrNull(quizIndex) ?: return
        if (quizAnswered || !q.isChoice) return
        quizSelectedOption = index
        applyQuizGrade(q, QuizLogic.isCorrectChoice(q, index))
    }

    /** 즉시 채점 — 맞힘/틀림 기록 후 바로 결과·해설 카드를 그린다 */
    private fun applyQuizGrade(q: QuizQuestion, ok: Boolean) {
        quizAnswered = true
        if (ok) quizCorrect++ else quizWrong = quizWrong + q
        hideQuizKeyboard()
        renderQuiz()
    }

    private fun quizNext() {
        if (quizIndex + 1 >= quizQuestions.size) {
            quizFinished = true
        } else {
            quizIndex++
            quizAnswered = false
            quizSelectedOption = -1
            quizInputText = ""
        }
        touchStudy()
        renderQuiz()
    }

    /** 틀린 문제만 다시 풀기 — 틀린 문제들을 그대로 다시 낸다 */
    private fun quizRetryWrong() {
        val wrong = quizWrong
        if (wrong.isEmpty()) return
        quizQuestions = QuizLogic.retrySet(wrong)
        quizIndex = 0
        quizAnswered = false
        quizCorrect = 0
        quizWrong = emptyList()
        quizFinished = false
        quizSelectedOption = -1
        quizInputText = ""
        quizRetryMode = true
        touchStudy()
        renderQuiz()
    }

    /** 아이·퀴즈 난이도가 바뀌면 퀴즈를 새로 만든다 (이름 기준 학년 자동 적용) */
    private fun resetQuizForProfile() {
        quizQuestions = emptyList()
        quizIndex = 0
        quizAnswered = false
        quizCorrect = 0
        quizWrong = emptyList()
        quizFinished = false
        quizRetryMode = false
        quizSelectedOption = -1
        quizInputText = ""
        quizBuiltFor = ""
        if (currentScreen == SCR_STUDY && studyTab == "quiz") {
            newQuiz()
            renderQuiz()
        }
    }

    private fun hideQuizKeyboard() {
        try {
            val et = quizInputView ?: return
            et.clearFocus()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            imm?.hideSoftInputFromWindow(et.windowToken, 0)
        } catch (_: Throwable) {
        }
    }

    private fun hideStudyKeyboard() {
        try {
            studySearch.clearFocus()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
            imm?.hideSoftInputFromWindow(studySearch.windowToken, 0)
        } catch (_: Throwable) {
        }
    }

    /* ─────────────────────────── 6. 📅 가족 스케줄 (v2.4 · FamilySchedule 실시간 공유) ─────────────────────────── */

    private fun buildScheduleScreen(): ScrollView {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(color(R.color.bg))
            visibility = View.GONE
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(28))
        }
        scroll.addView(col)

        schedRefreshBtn = pillButton(this, "↻ 새로고침", R.color.green_100, R.color.green_700) { refreshSchedule(manual = true) }
        col.addView(topBar("📅 가족 스케줄", schedRefreshBtn))

        schedStatus = Ui.text(this, "", 12f, R.color.text_muted, false).apply { setPadding(dp(4), dp(6), dp(4), 0) }
        col.addView(schedStatus)

        // 사람 필터 칩: 전체 / 가족 / 이산 / 이서 / 이설 / 이수 / 이솔 (가로 스크롤)
        val hs = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
        }
        val filterRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (f in ScheduleLogic.FILTERS) {
            val pill = Ui.text(this, f, 14f, R.color.green_700, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(15), dp(9), dp(15), dp(9))
                setOnClickListener {
                    schedFilter = f
                    paintSchedFilters()
                    renderSchedule()
                }
            }
            schedFilterPills[f] = pill
            filterRow.addView(pill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(6)
            })
        }
        hs.addView(filterRow)
        addTopMargin(col, hs, 8)
        paintSchedFilters()

        // 월간 달력 카드 (◀ YYYY년 M월 ▶ + 오늘 · 일요일 시작)
        val calCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 20, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(10), dp(10), dp(10), dp(12))
        }
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val prev = pillButton(this, "◀", R.color.green_100, R.color.green_700) { moveSchedMonth(-1) }
        prev.setPadding(dp(14), dp(9), dp(14), dp(9))
        val next = pillButton(this, "▶", R.color.green_100, R.color.green_700) { moveSchedMonth(1) }
        next.setPadding(dp(14), dp(9), dp(14), dp(9))
        schedMonthTv = Ui.text(this, "", 18f, R.color.green_900, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        val todayBtn = pillButton(this, "오늘", R.color.green_100, R.color.green_700) { gotoSchedToday() }
        nav.addView(prev)
        nav.addView(schedMonthTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        nav.addView(todayBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        nav.addView(next)
        calCard.addView(nav)

        // 요일 머리 (일요일 시작)
        val wdRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val wds = listOf("일", "월", "화", "수", "목", "금", "토")
        for ((i, wd) in wds.withIndex()) {
            val tv = Ui.text(
                this, wd, 12.5f,
                if (i == 0) R.color.red_600 else if (i == 6) R.color.blue_600 else R.color.text_secondary, true
            ).apply { gravity = Gravity.CENTER }
            wdRow.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        val wdLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        wdLp.topMargin = dp(8)
        calCard.addView(wdRow, wdLp)

        schedGridBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        calCard.addView(schedGridBox)
        addTopMargin(col, calCard, 10)

        // 선택 날짜 일정 + ＋ 일정 추가
        val dayHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        schedDayLabel = Ui.text(this, "", 16f, R.color.text_primary, true)
        dayHead.addView(schedDayLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val addBtn = pillButton(this, "＋ 일정 추가", R.color.green_600, R.color.white) { showScheduleDialog(null) }
        dayHead.addView(addBtn)
        addTopMargin(col, dayHead, 16)

        schedDayBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addTopMargin(col, schedDayBox, 8)

        addTopMargin(col, Ui.text(this, "다가오는 일정", 16f, R.color.text_primary, true), 16)
        schedUpcomingBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addTopMargin(col, schedUpcomingBox, 8)

        addTopMargin(
            col,
            Ui.text(this, "부모님 앱 「우리집 부모님」과 같은 가족 스케줄(FamilySchedule 시트)을 실시간으로 함께 봐요.", 11.5f, R.color.text_muted, false).apply {
                setLineSpacing(dp(2).toFloat(), 1.15f)
            },
            16
        )
        return scroll
    }

    private fun paintSchedFilters() {
        for ((f, tv) in schedFilterPills) {
            val on = f == schedFilter
            tv.background = Ui.pillBg(this@MainActivity, if (on) R.color.green_600 else R.color.white, 999, if (on) 0 else R.color.green_200)
            tv.setTextColor(color(if (on) R.color.white else R.color.green_700))
        }
    }

    /** 새로고침 버튼 — GET ?action=list 로 FamilySchedule 실시간 재조회 (스케줄·용돈·정산 한 번에) */
    private fun refreshSchedule(manual: Boolean) {
        refreshSettle(force = true, manual = manual)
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
        val today = Ui.todayStr()
        val d = Ui.parseDate(today)
        if (d != null) {
            schedYear = d.year
            schedMonth = d.monthValue
        }
        schedSelectedDate = today
        renderSchedule()
    }

    private fun scheduleStatusText(): String {
        val base = when {
            settleFetching && !schedulesLoaded -> "불러오는 중…"
            settleError.isNotEmpty() -> "조회 실패 — $settleError (마지막 조회 ${if (scheduleLastFetchAt > 0) Ui.fmtTimeHm(scheduleLastFetchAt) else "-"})"
            scheduleLastFetchAt > 0 -> "실시간 공유 · 마지막 조회 ${Ui.fmtTimeHm(scheduleLastFetchAt)}"
            else -> "가족 모두와 실시간 공유 · 화면에 들어오면 자동으로 불러와요"
        }
        // v2.7: 아직 못 보낸 변경이 있으면 대기 건수 안내
        val pending = opsSnapshot().size
        return if (pending > 0) "⏳ 저장 대기 ${pending}건 (연결되면 자동 반영) · $base" else base
    }

    private fun renderSchedule() {
        if (!::schedGridBox.isInitialized) return
        schedRefreshBtn.alpha = if (settleFetching) 0.4f else 1f
        schedRefreshBtn.isEnabled = !settleFetching
        schedStatus.text = scheduleStatusText()
        paintSchedFilters()
        schedMonthTv.text = "${schedYear}년 ${schedMonth}월"
        val today = Ui.todayStr()

        // ── 월간 달력 그리드 (일요일 시작) — 일정 있는 날짜에 색깔 점 ──
        schedGridBox.removeAllViews()
        val cells = ScheduleLogic.buildMonthCells(schedYear, schedMonth)
        var idx = 0
        while (idx < cells.size) {
            val week = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until 7) {
                val d = cells.getOrNull(idx + c)
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(0, dp(4), 0, dp(3))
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
                val dots = ScheduleLogic.dotsForDate(schedules, ds, schedFilter, 3)
                for ((ci, hex) in dots.withIndex()) {
                    val dv = Ui.dotView(this, ScheduleLogic.parseHexColor(hex), 6)
                    val dlp = LinearLayout.LayoutParams(dp(6), dp(6))
                    dlp.marginStart = if (ci == 0) 0 else dp(2)
                    dlp.topMargin = dp(3)
                    dotRow.addView(dv, dlp)
                }
                cell.addView(dotRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(12)))
                cell.isClickable = true
                cell.setOnClickListener {
                    schedSelectedDate = ds
                    renderSchedule()
                }
                week.addView(cell, LinearLayout.LayoutParams(0, dp(50), 1f))
            }
            schedGridBox.addView(week)
            idx += 7
        }

        // ── 선택 날짜 일정 ──
        val dayList = ScheduleLogic.onDate(schedules, schedSelectedDate, schedFilter)
        schedDayLabel.text = "${ScheduleLogic.dayLabel(schedSelectedDate)} 일정 ${dayList.size}건"
        schedDayBox.removeAllViews()
        when {
            !schedulesLoaded && settleFetching -> schedDayBox.addView(
                Ui.text(this, "불러오는 중…", 13.5f, R.color.text_secondary, false).apply { setPadding(0, dp(6), 0, dp(6)) }
            )
            dayList.isEmpty() -> schedDayBox.addView(
                Ui.text(this, "이 날짜에는 일정이 없어요 — '＋ 일정 추가'로 새 일정을 넣어 보세요.", 13.5f, R.color.text_secondary, false).apply {
                    setPadding(0, dp(6), 0, dp(6))
                }
            )
            else -> for (s in dayList) {
                val card = buildScheduleCard(s, withDate = false, selectOnClick = false)
                val clp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                clp.topMargin = dp(6)
                schedDayBox.addView(card, clp)
            }
        }

        // ── 다가오는 일정 (오늘 이후 · 선택 날짜에 이미 보이는 건 제외) ──
        schedUpcomingBox.removeAllViews()
        val upcoming = ScheduleLogic.upcoming(schedules, today, schedFilter, 12)
        val shownIds = dayList.map { it.id }.toSet()
        val rest = upcoming.filter { it.id !in shownIds }
        when {
            !schedulesLoaded && settleFetching -> schedUpcomingBox.addView(
                Ui.text(this, "불러오는 중…", 13.5f, R.color.text_secondary, false).apply { setPadding(0, dp(6), 0, dp(6)) }
            )
            rest.isEmpty() -> schedUpcomingBox.addView(
                Ui.text(this, "다가오는 일정이 없어요.", 13.5f, R.color.text_secondary, false).apply { setPadding(0, dp(6), 0, dp(6)) }
            )
            else -> for (s in rest) {
                val card = buildScheduleCard(s, withDate = true, selectOnClick = true)
                val ulp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                ulp.topMargin = dp(6)
                schedUpcomingBox.addView(card, ulp)
            }
        }
    }

    /** 일정 카드 한 장 — 색 점 · 시각 배지 · 제목 · 대상 배지 · 메모 · 입력자 · 수정/삭제 */
    private fun buildScheduleCard(s: ScheduleItem, withDate: Boolean, selectOnClick: Boolean): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 18, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        if (selectOnClick) {
            c.isClickable = true
            c.setOnClickListener {
                val d = Ui.parseDate(s.date)
                schedSelectedDate = s.date
                if (d != null) {
                    schedYear = d.year
                    schedMonth = d.monthValue
                }
                renderSchedule()
            }
        }
        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val dot = Ui.dotView(this, ScheduleLogic.parseHexColor(s.color), 12)
        row1.addView(dot, LinearLayout.LayoutParams(dp(12), dp(12)).apply {
            topMargin = dp(5)
            marginEnd = dp(8)
        })
        val timeBadge = Ui.badge(
            this,
            if (s.time.isNotBlank()) R.color.green_100 else R.color.gray_100,
            if (s.time.isNotBlank()) R.color.green_700 else R.color.text_secondary
        ).apply {
            text = ScheduleLogic.timeLabel(s)
            textSize = 12.5f
            setPadding(dp(9), dp(4), dp(9), dp(4))
        }
        row1.addView(timeBadge)
        row1.addView(
            Ui.text(this, s.title, 16.5f, R.color.text_primary, true).apply {
                setPadding(dp(8), 0, dp(6), 0)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        row1.addView(Ui.badge(this, R.color.amber_100, R.color.warn_text).apply {
            text = ScheduleLogic.whoLabel(s.who)
            textSize = 11.5f
            setPadding(dp(8), dp(3), dp(8), dp(3))
        })
        c.addView(row1)

        val meta = ArrayList<String>()
        val range = ScheduleLogic.rangeLabel(s)
        if (withDate) {
            meta.add(if (range.isNotEmpty()) "${ScheduleLogic.dateLabel(s.date)} ~ ${ScheduleLogic.dateLabel(s.endDate)}" else ScheduleLogic.dateLabel(s.date))
        } else if (range.isNotEmpty()) {
            meta.add(range)
        }
        if (s.memo.isNotBlank()) meta.add(s.memo)
        if (meta.isNotEmpty()) {
            c.addView(Ui.text(this, meta.joinToString(" · "), 13.5f, R.color.text_secondary, false).apply {
                setPadding(0, dp(6), 0, 0)
                setLineSpacing(dp(2).toFloat(), 1.12f)
            })
        }
        val byParts = ArrayList<String>()
        if (s.createdBy.isNotBlank()) byParts.add("입력: ${s.createdBy}")
        val at = ScheduleLogic.updatedLabel(s.updatedAt)
        if (at.isNotEmpty()) byParts.add(at)
        if (byParts.isNotEmpty()) {
            c.addView(Ui.text(this, byParts.joinToString(" · "), 12f, R.color.text_muted, false).apply { setPadding(0, dp(3), 0, 0) })
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        val editBtn = Ui.text(this, "수정", 12.5f, R.color.green_700, true).apply {
            setPadding(dp(12), dp(8), dp(8), dp(4))
            setOnClickListener { showScheduleDialog(s) }
        }
        val delBtn = Ui.text(this, "삭제", 12.5f, R.color.red_600, true).apply {
            setPadding(dp(8), dp(8), 0, dp(4))
            setOnClickListener { askDeleteSchedule(s) }
        }
        btnRow.addView(editBtn)
        btnRow.addView(delBtn)
        val blp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        blp.topMargin = dp(4)
        c.addView(btnRow, blp)
        return c
    }

    private fun askDeleteSchedule(s: ScheduleItem) {
        AlertDialog.Builder(this)
            .setTitle("일정 삭제")
            .setMessage("${s.title}\n${s.date}${if (s.time.isNotBlank()) " ${s.time}" else ""} · ${ScheduleLogic.whoLabel(s.who)}\n이 일정을 삭제할까요?\n되돌릴 수 없어요. (가족 모두의 앱에서 사라져요)")
            .setNegativeButton("취소", null)
            .setPositiveButton("삭제") { _, _ -> deleteSchedule(s) }
            .show()
    }

    /* ─────────────────────── v2.7: 스케줄 Optimistic UI + 재시도 대기열 ─────────────────────── */

    private fun opsSnapshot(): List<ScheduleSync.PendingOp> = synchronized(scheduleOpsLock) { scheduleOps }

    private fun opsEnqueue(op: ScheduleSync.PendingOp) {
        synchronized(scheduleOpsLock) {
            scheduleOps = ScheduleSync.enqueue(scheduleOps, op)
            ScheduleStore.saveOps(this, scheduleOps)
        }
    }

    private fun opsRemoveDone(done: ScheduleSync.PendingOp) {
        synchronized(scheduleOpsLock) {
            scheduleOps = ScheduleSync.dequeue(scheduleOps, done)
            ScheduleStore.saveOps(this, scheduleOps)
        }
    }

    /**
     * v2.7: 일정 추가·수정 — 화면·캐시에 0초 반영(Optimistic) + 대기열 등록 → 백그라운드 전송.
     * 서버 응답을 기다리지 않고 다이얼로그는 이미 닫꼈으며, 실패하면 대기열에 남아 자동 재시도된다.
     */
    private fun applyScheduleSave(item: ScheduleItem, isNew: Boolean) {
        schedules = ScheduleSync.applySave(schedules, item)
        schedulesLoaded = true
        opsEnqueue(ScheduleSync.PendingOp(ScheduleSync.OP_SAVE, item.id, item))
        ScheduleStore.save(this, schedules)
        // 닫력·선택 날짜를 저장한 일정에 맞춰 보여 준다
        val d = Ui.parseDate(item.date)
        schedSelectedDate = item.date
        if (d != null) {
            schedYear = d.year
            schedMonth = d.monthValue
        }
        renderSchedule()
        refreshHomeData()
        Toast.makeText(this, if (isNew) "일정을 추가했어요" else "일정을 수정했어요", Toast.LENGTH_SHORT).show()
        flushScheduleOps()
    }

    /** v2.7: 일정 삭제 — 화면·캐시에서 즉시 제거 + delete 대기(되살아나지 않게 보호) → 백그라운드 전송 */
    private fun deleteSchedule(s: ScheduleItem) {
        schedules = ScheduleSync.applyDelete(schedules, s.id)
        opsEnqueue(ScheduleSync.PendingOp(ScheduleSync.OP_DELETE, s.id, null))
        ScheduleStore.save(this, schedules)
        renderSchedule()
        refreshHomeData()
        Toast.makeText(this, "일정을 삭제했어요", Toast.LENGTH_SHORT).show()
        flushScheduleOps()
    }

    /** 다기열의 스케줄 변경(save/delete)을 순서대로 시트로 보낸다 — 실패하면 거기서 멈추고 다음 기회(30초 tick · 화면 진입)에 재시도 */
    private fun flushScheduleOps(round: Int = 0) {
        if (scheduleFlushing) return
        if (opsSnapshot().isEmpty()) return
        scheduleFlushing = true
        Thread {
            var failed = false
            var guard = 0
            try {
                while (guard < 60) {
                    guard++
                    val op = opsSnapshot().firstOrNull() ?: break
                    if (op.op == ScheduleSync.OP_DELETE) {
                        val r = try {
                            SheetClient.deleteSchedule(prefs.apiUrl, op.id)
                        } catch (_: Throwable) {
                            SheetClient.WriteResult(false, "network")
                        }
                        if (!r.ok) {
                            failed = true
                            break
                        }
                        opsRemoveDone(op)
                    } else {
                        val item = op.item
                        if (item == null) {
                            opsRemoveDone(op)
                            continue
                        }
                        val r = try {
                            SheetClient.saveSchedule(prefs.apiUrl, item, item.createdBy.ifBlank { prefs.kid ?: "" })
                        } catch (_: Throwable) {
                            SheetClient.ScheduleSaveResult(false, null, "network")
                        }
                        if (!r.ok) {
                            failed = true
                            break
                        }
                        opsRemoveDone(op)
                        val saved = r.item
                        if (saved != null) {
                            runOnUiThread {
                                if (isFinishing || isDestroyed) return@runOnUiThread
                                // 전송 중 더 새 수정이 들어왔으면 로컬 최신 값을 유지, 아니면 서버가 정리한 일정으로 교체
                                schedules = ScheduleSync.applyServerSaved(schedules, saved, opsSnapshot())
                                ScheduleStore.save(this, schedules)
                                if (currentScreen == SCR_SCHEDULE) renderSchedule()
                                refreshHomeData()
                            }
                        }
                    }
                }
            } finally {
                runOnUiThread {
                    scheduleFlushing = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (!failed && round < 2 && opsSnapshot().isNotEmpty()) flushScheduleOps(round + 1)
                    if (failed) {
                        // 토스트는 가볍게 — 15초에 한 번만
                        val now = System.currentTimeMillis()
                        if (now - scheduleRetryNoticeAt > 15_000L) {
                            scheduleRetryNoticeAt = now
                            Toast.makeText(this, "저장 대기 — 연결되면 자동으로 반영돼요", Toast.LENGTH_SHORT).show()
                        }
                        if (currentScreen == SCR_SCHEDULE) renderSchedule()
                    }
                }
            }
        }.start()
    }

    /** 일정 추가(edit == null) · 수정 — createdBy 는 현재 기기 아이 이름 */
    private fun showScheduleDialog(edit: ScheduleItem?) {
        if (prefs.kid == null) {
            showProfileDialog(first = true)
            return
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(4))
        }

        fun input(hint: String, text: String = ""): EditText {
            return EditText(this).apply {
                this.hint = hint
                inputType = InputType.TYPE_CLASS_TEXT
                textSize = 16f
                setText(text)
                setTextColor(color(R.color.text_primary))
                setHintTextColor(color(R.color.text_muted))
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = Ui.cardBg(this@MainActivity, 12, R.color.white, R.color.card_stroke)
            }
        }
        fun lab(s: String): TextView = Ui.text(this, s, 13f, R.color.text_secondary, true).apply { setPadding(0, dp(13), 0, 0) }
        fun topLp(marginDp: Int = 6): LinearLayout.LayoutParams =
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(marginDp) }
        fun pickDate(et: EditText) {
            val cur = Ui.parseDate(et.text.toString().trim()) ?: Ui.parseDate(Ui.todayStr())
            if (cur != null) {
                try {
                    android.app.DatePickerDialog(this@MainActivity, { _, y, m, dd ->
                        et.setText(String.format(Locale.KOREA, "%04d-%02d-%02d", y, m + 1, dd))
                    }, cur.year, cur.monthValue - 1, cur.dayOfMonth).show()
                } catch (_: Throwable) {
                }
            }
        }

        var selWho = ScheduleLogic.normalizeWho(edit?.who)
        var selColor = ScheduleLogic.normalizeColor(edit?.color)
        if (selColor !in ScheduleLogic.COLORS) selColor = ScheduleLogic.COLORS[0]

        val titleEt = input("예: 가족 저녁 · 치과 예약", edit?.title ?: "")
        col.addView(lab("제목"))
        col.addView(titleEt, topLp(6))

        val dateEt = input("YYYY-MM-DD", edit?.date ?: schedSelectedDate)
        dateEt.isFocusable = false
        dateEt.isClickable = true
        dateEt.setOnClickListener { pickDate(dateEt) }
        col.addView(lab("날짜"))
        col.addView(dateEt, topLp(6))

        // v2.8: 시작 시간 — 수기 입력 대신 탭하면 TimePickerDialog(선택 시 HH:mm 자동 입력) + 옆에 「하루 종일」(비우기) 버튼
        val timeEt = input("시간 선택 (비면 종일)", ScheduleLogic.normalizeTime(edit?.time ?: ""))
        timeEt.isFocusable = false
        timeEt.isFocusableInTouchMode = false
        timeEt.isClickable = true
        timeEt.setSingleLine(true)
        val allDayBtn = pillButton(this, "하루 종일", R.color.green_100, R.color.green_700) {}
        fun paintAllDay() {
            val allDay = timeEt.text.toString().trim().isEmpty()
            allDayBtn.background = Ui.pillBg(this@MainActivity, if (allDay) R.color.green_600 else R.color.green_100, 12, 0)
            allDayBtn.setTextColor(color(if (allDay) R.color.white else R.color.green_700))
        }
        fun pickTime() {
            try {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                imm?.hideSoftInputFromWindow(timeEt.windowToken, 0)
            } catch (_: Throwable) {
            }
            val cur = ScheduleLogic.normalizeTime(timeEt.text.toString())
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
                    timeEt.setText(String.format(Locale.KOREA, "%02d:%02d", h, m))
                    paintAllDay()
                }, hh, mm, DateFormat.is24HourFormat(this@MainActivity)).show()
            } catch (_: Throwable) {
            }
        }
        timeEt.setOnClickListener { pickTime() }
        allDayBtn.setOnClickListener {
            timeEt.setText("")
            paintAllDay()
        }
        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        timeRow.addView(timeEt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        timeRow.addView(allDayBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        paintAllDay()
        col.addView(lab("시작 시간 (선택 · 눌러서 고르기)"))
        col.addView(timeRow, topLp(6))

        val endEt = input("YYYY-MM-DD — 비우면 하루 일정", edit?.endDate ?: "")
        endEt.isFocusable = false
        endEt.isClickable = true
        endEt.setOnClickListener { pickDate(endEt) }
        endEt.setOnLongClickListener {
            endEt.setText("")
            true
        }
        val endRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        endRow.addView(endEt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val clearEnd = pillButton(this, "비우기", R.color.green_100, R.color.green_700) { endEt.setText("") }
        endRow.addView(clearEnd, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        col.addView(lab("종료일 (선택 · 여러 날 일정)"))
        col.addView(endRow, topLp(6))

        // 대상 — 4개씩 줄바꿈 (가족전체 · 엄마 · 아빠 · 이산 ...)
        col.addView(lab("대상"))
        val whoBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val whoPills = ArrayList<Pair<TextView, String>>()
        lateinit var paintWho: () -> Unit
        paintWho = {
            for ((tv, w) in whoPills) {
                val on = w == selWho
                tv.background = Ui.pillBg(this@MainActivity, if (on) R.color.green_600 else R.color.white, 12, if (on) 0 else R.color.green_200)
                tv.setTextColor(color(if (on) R.color.white else R.color.green_700))
            }
        }
        val whos = ScheduleLogic.WHO_LIST
        var wi = 0
        while (wi < whos.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (j in 0 until 4) {
                val k = wi + j
                if (k >= whos.size) {
                    row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                    continue
                }
                val w = whos[k]
                val tv = Ui.text(this, ScheduleLogic.whoLabel(w), 14.5f, R.color.green_700, true).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(4), dp(11), dp(4), dp(11))
                    setOnClickListener {
                        selWho = w
                        paintWho()
                    }
                }
                whoPills.add(tv to w)
                row.addView(tv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (j < 3) dp(6) else 0
                })
            }
            val rlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            rlp.topMargin = dp(6)
            whoBox.addView(row, rlp)
            wi += 4
        }
        paintWho()
        col.addView(whoBox, topLp(2))

        // 색깔 (달력 점 색)
        col.addView(lab("색깔 (달력 점 색)"))
        val colorRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun renderColors() {
            colorRow.removeAllViews()
            for (hex in ScheduleLogic.COLORS) {
                val on = hex == selColor
                val v = View(this).apply {
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.OVAL
                        setColor(ScheduleLogic.parseHexColor(hex))
                        if (on) setStroke(dp(3), color(R.color.text_primary))
                    }
                    setOnClickListener {
                        selColor = hex
                        renderColors()
                    }
                }
                val lp = LinearLayout.LayoutParams(dp(30), dp(30))
                lp.marginEnd = dp(8)
                lp.topMargin = dp(6)
                colorRow.addView(v, lp)
            }
        }
        renderColors()
        col.addView(colorRow, topLp(2))

        val memoEt = input("예: 3시 픽업", edit?.memo ?: "")
        col.addView(lab("메모 (선택)"))
        col.addView(memoEt, topLp(6))

        col.addView(
            Ui.text(this, "저장하면 FamilySchedule 시트에 바로 반영되고, 가족 모두의 앱에 실시간으로 보여요. (입력: ${prefs.kid} 기기)", 12f, R.color.text_secondary, false).apply {
                setPadding(0, dp(10), 0, 0)
                setLineSpacing(dp(2).toFloat(), 1.12f)
            }
        )

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (edit == null) "일정 추가" else "일정 수정")
            .setView(ScrollView(this).apply { addView(col) })
            .setNegativeButton("취소", null)
            .setPositiveButton("저장", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val title = titleEt.text.toString().replace(Regex("\\s+"), " ").trim()
                val date = dateEt.text.toString().trim()
                val end = endEt.text.toString().trim()
                val timeRaw = timeEt.text.toString().trim()
                when {
                    title.isEmpty() -> {
                        Toast.makeText(this@MainActivity, "일정 제목을 넣어 주세요", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    !ScheduleLogic.validDateStr(date) -> {
                        Toast.makeText(this@MainActivity, "날짜는 YYYY-MM-DD 형식으로 넣어 주세요", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    end.isNotEmpty() && !ScheduleLogic.validDateStr(end) -> {
                        Toast.makeText(this@MainActivity, "종료일은 YYYY-MM-DD 형식으로 넣어 주세요 (비워 두면 하루 일정)", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    !ScheduleLogic.isTimeInputValid(timeRaw) -> {
                        Toast.makeText(this@MainActivity, "시간은 HH:mm 형식(예: 18:30)으로 넣어 주세요", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                }
                val time = ScheduleLogic.normalizeTime(timeRaw)
                var endDate = if (end.length >= 10) end else ""
                if (endDate.isNotEmpty() && endDate < date) endDate = date
                val kid = prefs.kid ?: return@setOnClickListener
                // v2.7: 새 일정은 클라이언트 임시 id 를 미리 발급 (Code.gs v8 이 그대로 채택 — 재시도해도 중복 0)
                val item = ScheduleItem(
                    id = edit?.id?.takeIf { it.isNotBlank() } ?: ScheduleSync.newClientId(),
                    date = date,
                    time = time,
                    endDate = endDate,
                    title = title,
                    who = ScheduleLogic.normalizeWho(selWho),
                    memo = memoEt.text.toString().trim(),
                    color = ScheduleLogic.normalizeColor(selColor),
                    createdBy = kid,
                    updatedAt = ScheduleSync.nowIso()
                )
                dialog.dismiss()
                applyScheduleSave(item, isNew = edit == null)
            }
        }
        dialog.show()
    }

    /* ─────────────────────────── 유틸 ─────────────────────────── */

    private fun color(id: Int): Int = ContextCompat.getColor(this, id)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
}
