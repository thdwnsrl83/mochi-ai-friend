package com.songi.timetracker

import android.Manifest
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
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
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
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.songi.timetracker.databinding.ActivityMainBinding
import org.json.JSONArray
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

        private const val PARENT_PIN = "0000"
        private const val STUDY_IDLE_LIMIT_SEC = 120
        private const val SETTLE_MIN_GAP_MS = 2500L
        private const val KIDS_CSV = "이산,이서,이설,이수,이솔"

        /** 키오스크(chip-ledger) GitHub Pages + ?api= Apps Script 배포 URL (2026-12-31 배포본) */
        const val KIOSK_URL =
            "https://thdwnsrl83.github.io/mochi-ai-friend/chip-ledger/?api=https%3A%2F%2Fscript.google.com%2Fmacros%2Fs%2FAKfycbxWe_IBdDIw94ZghFTvZvk6YpR87PZhNLDjjA6CsXTWKUZgQnX9bwbTQewSvwl1LaXq%2Fexec"

        /** 이 주소 안에서만 WebView 로 이동하고, 바깥 링크는 기본 브라우저로 보낸다 */
        private const val KIOSK_URL_PREFIX = "https://thdwnsrl83.github.io/mochi-ai-friend/chip-ledger/"
    }

    data class Word(
        val word: String,
        val pos: String,
        val mean: String,
        val pron: String,
        val past: String,
        val ing: String,
        val pl: String,
        val deriv: String,
        val tip: String,
        val exEn: String,
        val exKo: String
    )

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

    /* ── 홈 ── */
    private lateinit var homeAvatar: ImageView
    private lateinit var homeName: TextView
    private lateinit var homeDevice: TextView
    private lateinit var homeSubUsage: TextView
    private lateinit var homeSubSettle: TextView
    private lateinit var homeSubAllow: TextView
    private lateinit var homeSubStudy: TextView
    private lateinit var homeBadgeSettle: TextView

    /* ── ⏱️ 핸드폰 시간 ── */
    private lateinit var usageBar: DateBarView
    private var usageDate = Ui.todayStr()
    private lateinit var usageTvTime: TextView
    private lateinit var usageTvOver: TextView
    private lateinit var usageTvChips: TextView
    private lateinit var usageTvRule: TextView
    private lateinit var usageTvInfo: TextView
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

    /* ── 🛒 키오스크 ── */
    private lateinit var kioskContainer: FrameLayout
    private var kioskWeb: WebView? = null
    private var kioskCurrentUrl: String = ""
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
    private lateinit var allowListBox: LinearLayout
    private lateinit var allowTvEmpty: TextView

    /* ── 📚 영단어 공부 ── */
    private lateinit var studyBar: DateBarView
    private var studyDate = Ui.todayStr()
    private lateinit var studyTvLabel: TextView
    private lateinit var studyTvTime: TextView
    private lateinit var studyTvReward: TextView
    private lateinit var studyBtnToggle: MaterialButton
    private lateinit var studyCurrentWord: TextView
    private lateinit var studyCurrentPron: TextView
    private lateinit var studyCurrentMean: TextView
    private lateinit var studyListBox: LinearLayout
    private var words: List<Word> = emptyList()
    private var wordIndex = 0
    private var studyRunning = false
    private var studyIdle = 0
    private var tts: TextToSpeech? = null
    private var ttsReady = false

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
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (mainShown) {
                if (currentScreen == SCR_HOME) refreshHomeData()
                if (currentScreen == SCR_USAGE && usageDate == Ui.todayStr()) refreshUsage()
            }
            handler.postDelayed(this, 30_000L)
        }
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
            val kid = prefs.kid ?: run { pauseStudy(false); return }
            val secs = StudyStore.addSecond(this@MainActivity, kid, today)
            studyIdle++
            if (currentScreen == SCR_STUDY) renderStudyTimer(secs)
            if (studyIdle >= STUDY_IDLE_LIMIT_SEC) {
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

        // 6개 화면(홈 + 메뉴 5개)을 모두 만들어 mainRoot 에 넣어 두고 visibility 로 전환
        screenHome = buildHomeScreen()
        screenUsage = buildUsageScreen()
        screenSettle = buildSettleScreen()
        screenKiosk = buildKioskScreen()
        screenAllow = buildAllowanceScreen()
        screenStudy = buildStudyScreen()
        for (v in listOf<View>(screenHome, screenUsage, screenSettle, screenKiosk, screenAllow, screenStudy)) {
            b.mainRoot.addView(v)
            v.visibility = View.GONE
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
        // 공부 타이머는 화면을 벗어나면 자동 일시정지 (화면 켜 놓고 딴짓 방지)
        if (studyRunning) pauseStudy(false)
        try {
            kioskWeb?.onPause()
        } catch (_: Throwable) {
        }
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

    /** 공부 타이머: 2분 동안 터치가 없으면 자동 일시정지 — 화면 어디를 눌러도 idle 초기화 */
    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (currentScreen == SCR_STUDY && studyRunning) studyIdle = 0
        return super.dispatchTouchEvent(ev)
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
        return usage && write
    }

    private fun enterMain() {
        val wasShown = mainShown
        b.gate.root.visibility = View.GONE
        b.mainRoot.visibility = View.VISIBLE
        mainShown = true

        ScreenTimeout.enforceIfNeeded(this, prefs.auto30, prefs.screenOffMs)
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
        refreshSettle(force = false) // 읽기 전용 list 조회 (홈 미정산 배지 · 정산내역)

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
        currentScreen = s
        screenHome.visibility = if (s == SCR_HOME) View.VISIBLE else View.GONE
        screenUsage.visibility = if (s == SCR_USAGE) View.VISIBLE else View.GONE
        screenSettle.visibility = if (s == SCR_SETTLE) View.VISIBLE else View.GONE
        screenKiosk.visibility = if (s == SCR_KIOSK) View.VISIBLE else View.GONE
        screenAllow.visibility = if (s == SCR_ALLOWANCE) View.VISIBLE else View.GONE
        screenStudy.visibility = if (s == SCR_STUDY) View.VISIBLE else View.GONE
        backCallback.isEnabled = s != SCR_HOME

        val wv = kioskWeb
        if (wv != null) {
            try {
                if (s == SCR_KIOSK) wv.onResume() else wv.onPause()
            } catch (_: Throwable) {
            }
        }
        when (s) {
            SCR_HOME -> refreshHomeData()
            SCR_USAGE -> refreshUsage()
            SCR_SETTLE -> {
                renderSettle()
                refreshSettle(force = false)
            }
            SCR_ALLOWANCE -> renderAllowance()
            SCR_STUDY -> renderStudy()
            else -> {}
        }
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

        // 상단: 원형 캐리커처 + 이름 + 기기 배지 (탭 → 부모님 PIN → 부모님 설정)
        val profile = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.cardBg(this@MainActivity, 22, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            isClickable = true
            setOnClickListener { askParentPin { showProfileDialog(first = false) } }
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
        homeName = Ui.text(this, "이름", 23f, R.color.green_900, true)
        nameCol.addView(homeName)
        val devRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, 0)
        }
        homeDevice = Ui.text(this, "폰", 12f, R.color.green_700, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(3), dp(10), dp(3))
            background = Ui.pillBg(this@MainActivity, R.color.green_100, 999, 0)
        }
        devRow.addView(homeDevice)
        nameCol.addView(devRow)
        profile.addView(nameCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        profile.addView(Ui.text(this, "⚙ 부모님", 12f, R.color.text_muted, false))
        col.addView(profile)

        // 아이콘 카드 5개 (2열 그리드 + 마지막 전체폭 카드)
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val gridTop = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        gridTop.topMargin = dp(14)

        val c1 = iconCard("⏱️", "핸드폰 시간")
        homeSubUsage = c1.second
        c1.first.setOnClickListener {
            usageDate = Ui.todayStr()
            usageBar.setDate(usageDate, false)
            showScreen(SCR_USAGE)
        }
        val c2 = iconCard("🪙", "정산내역")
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
                topMargin = dp(10)
                rightMargin = dp(10)
            }
        )
        c2.first.setOnClickListener { showScreen(SCR_SETTLE) }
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

        row1.addView(c1.first, gridLp(endDp = 6))
        row1.addView(c2.first, gridLp(startDp = 6))
        row2.addView(c3.first, gridLp(endDp = 6).apply { topMargin = dp(12) })
        row2.addView(c4.first, gridLp(startDp = 6).apply { topMargin = dp(12) })

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        grid.addView(row1)
        grid.addView(row2)
        val fullLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(112))
        fullLp.topMargin = dp(12)
        grid.addView(c5.first, fullLp)
        col.addView(grid, gridTop)

        // 맨 아래 안내
        val foot = Ui.text(this, "사용시간은 매일 저녁 9시에 자동으로 부모님께 전송돼요.\n이름·기기·화면 꺼짐 시간 변경은 위 이름을 눌러 부모님 PIN 으로 해요.", 12f, R.color.text_muted, false)
        foot.setLineSpacing(dp(2).toFloat(), 1.15f)
        addTopMargin(col, foot, 18)
        return scroll
    }

    /** c3 카드 부제 (키오스크: TV · 간식) — buildHomeScreen 안에서만 쓰지만 필드로 보관 */
    private lateinit var homeSubKiosk: TextView

    private fun gridLp(startDp: Int = 0, endDp: Int = 0): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(0, dp(132), 1f).apply {
            marginStart = dp(startDp)
            marginEnd = dp(endDp)
        }
    }

    /** 라운드 아이콘 카드: (카드 FrameLayout, 부제 TextView) */
    private fun iconCard(emoji: String, title: String): Pair<FrameLayout, TextView> {
        val frame = FrameLayout(this).apply {
            background = Ui.cardBg(this@MainActivity, 20, R.color.card_bg, R.color.card_stroke)
            isClickable = true
        }
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        inner.addView(Ui.text(this, emoji, 30f, R.color.text_primary, false))
        inner.addView(Ui.text(this, title, 17f, R.color.text_primary, true).apply { setPadding(0, dp(4), 0, 0) })
        val sub = Ui.text(this, "", 13f, R.color.text_secondary, false).apply {
            setPadding(0, dp(2), 0, 0)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        inner.addView(sub)
        frame.addView(inner, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return Pair(frame, sub)
    }

    private fun refreshHomeData() {
        val kid = prefs.kid
        homeName.text = kid ?: "이름 없음"
        homeDevice.text = prefs.deviceType
        applyAvatar(kid)

        // ⏱️ 오늘 사용시간 (캐시로 먼저 표시 → 백그라운드 집계로 갱신)
        val today = Ui.todayStr()
        val cachedMins = Math.round(UsageCache.totalMs(this, today) / 60000.0).toInt()
        homeSubUsage.text = "오늘 ${Ui.fmtMin(cachedMins)}"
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
                        homeSubUsage.text = "오늘 ${Ui.fmtMin(m)}"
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
            homeSubSettle.text = "미정산 ${unpaidCount}건 · 확인해요"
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
        parts.add("이 기기: $kid · ${prefs.deviceType}")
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
        val devGroup = PillGroup(this, devices, devices, if (prefs.deviceType in devices) prefs.deviceType else "폰")
        col.addView(devGroup.root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        var timeoutGroup: PillGroup? = null
        if (!first) {
            col.addView(Ui.text(this, "화면 꺼짐 시간", 14f, R.color.text_secondary, true).apply { setPadding(0, dp(14), 0, 0) })
            val cur = prefs.screenOffMs.toString()
            timeoutGroup = PillGroup(this, timeoutLabels, timeoutVals, if (cur in timeoutVals) cur else "30000")
            col.addView(timeoutGroup.root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            col.addView(Ui.text(this, "길어지면 자동으로 다시 맞춰요 (부모님 PIN 으로만 변경)", 11f, R.color.text_muted).apply { setPadding(0, dp(6), 0, 0) })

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
                dialog.dismiss()
                onProfileApplied(oldKid, name, first)
                Toast.makeText(this@MainActivity, "$name · $dev 기기로 저장했어요", Toast.LENGTH_SHORT).show()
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
        if (currentScreen == SCR_USAGE) refreshUsage()
        if (currentScreen == SCR_SETTLE) renderSettle()
        if (currentScreen == SCR_ALLOWANCE) renderAllowance()
        if (currentScreen == SCR_STUDY) renderStudy()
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
        renderUsageSummary(mins)
        val rows = ArrayList<UsageRow>()
        for (a in res.apps) {
            rows.add(UsageRow(a.pkg, a.label, a.ms, a.installedToday && !a.deleted, a.deleted))
        }
        rows.sortByDescending { it.ms }
        renderUsageApps(rows)
        usageTvInfo.text = autoSendInfoText(Ui.todayStr())
        val phoneMin = Math.round(res.phoneMs / 60000.0).toInt()
        val smsMin = Math.round(res.smsMs / 60000.0).toInt()
        usageTvExcluded.text = "전화·문자 (계산 제외) — 전화 ${Ui.fmtMin(phoneMin)} · 문자 ${Ui.fmtMin(smsMin)}"
    }

    private fun renderUsage(date: String) {
        val snap = UsageCache.load(this, date)
        val totalMs = snap.values.sumOf { it.maxDurationMs }
        val mins = Math.round(totalMs / 60000.0).toInt()
        renderUsageSummary(mins)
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

    private fun renderUsageSummary(mins: Int) {
        usageTvTime.text = Ui.fmtMin(mins)
        val c = SettleLogic.calc(mins, prefs.freeMin, prefs.chipPer30, prefs.payoutRound100)
        usageTvOver.text = Ui.fmtMin(c.overMin)
        usageTvOver.setTextColor(color(if (c.overMin > 0) R.color.warn_text else R.color.text_primary))
        usageTvChips.text = "${Ui.fmtNum(c.payoutChips)}칩"
        usageTvChips.setTextColor(color(if (c.payoutChips > 0) R.color.warn_text else R.color.green_700))
        usageTvRule.text = "${Ui.fmtMin(prefs.freeMin)} 무료 · 초과 30분당 ${prefs.chipPer30}칩" +
            (if (prefs.payoutRound100) " · 100칩 단위" else "")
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
     *  - 아빠 확정 불필요: deviceUsage 에서 본인 폰+태블릿 합산으로 초과시간·낼 칩을 자동 계산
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
        if (!force && now - settleLastFetchAt < SETTLE_MIN_GAP_MS) return

        settleFetching = true
        settleLastFetchAt = now
        if (currentScreen == SCR_SETTLE) renderSettle()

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
                    settleHasData = true
                    settleError = ""
                    rebuildSettleDays()
                    applySettleDefaultDate()
                    if (currentScreen == SCR_SETTLE) renderSettle()
                    refreshHomeData()
                    if (manual) Toast.makeText(this, "새로고침했어요", Toast.LENGTH_SHORT).show()
                } else {
                    settleError = res.error.ifBlank { "연결 실패" }
                    if (currentScreen == SCR_SETTLE) renderSettle()
                    if (manual) Toast.makeText(this, "새로고침 실패 — 연결을 확인해 주세요", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun rebuildSettleDays() {
        val kid = prefs.kid ?: return
        val local = LocalSettleStore.settledDates(this, kid)
        settleDays = SettleLogic.daysFor(
            settleUsage, kid, settleRecords, local,
            prefs.freeMin, prefs.chipPer30, prefs.payoutRound100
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
            dcard.addView(Ui.text(
                this,
                if (settleHasData) "이 날은 기기 사용시간 기록이 없어요" else "정산 내역을 불러오는 중이에요",
                14f, R.color.text_secondary, false
            ).apply { setPadding(0, dp(10), 0, dp(2)) })
            if (settleHasData) {
                dcard.addView(Ui.text(this, "기록은 매일 저녁 9시에 자동으로 올라와요", 12f, R.color.text_muted, false).apply { setPadding(0, dp(2), 0, 0) })
            }
        } else {
            val breakdown = buildString {
                append("사용시간 ")
                if (day.phoneMin > 0) append("· 폰 ${Ui.fmtMin(day.phoneMin)} ")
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
        if (kioskCurrentUrl != target) loadKioskUrl(target)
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
        wv.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        wv.setBackgroundColor(color(R.color.white))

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

        // 수입 / 지출 / 잔액 요약 카드
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 20, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(12), dp(14), dp(12), dp(14))
        }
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

        // 전체 / 수입 / 지출 필터
        val filter = PillGroup(this, listOf("전체", "수입", "지출"), listOf("0", "1", "2"), "0") { v ->
            allowFilter = v.toInt()
            renderAllowance()
        }
        addTopMargin(col, filter.root, 12)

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
        addTopMargin(col, dateRow, 10)
        paintAllowToggle()

        allowListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        addTopMargin(col, allowListBox, 10)

        allowTvEmpty = Ui.text(this, "아직 기록이 없어요 · + 입력을 눌러 적어 보세요", 14f, R.color.text_secondary, false).apply {
            setPadding(dp(4), dp(14), dp(4), 0)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        col.addView(allowTvEmpty)
        return scroll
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

    private fun renderAllowance() {
        val kid = prefs.kid ?: return
        val all = AllowanceStore.list(this, kid)
        val s = AllowanceStore.summary(all)
        allowTvIn.text = "${Ui.fmtNum(s.totalIn)}원"
        allowTvOut.text = "${Ui.fmtNum(s.totalOut)}원"
        allowTvBal.text = "${Ui.fmtNum(s.balance)}원"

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
            val title = when {
                e.memo.isNotBlank() -> e.memo
                e.isIncome -> "수입"
                else -> "지출"
            }
            left.addView(Ui.text(this, title, 16f, R.color.text_primary, true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            left.addView(Ui.text(this, "사용 날짜 ${e.date}", 12f, R.color.text_secondary, false).apply { setPadding(0, dp(2), 0, 0) })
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
            val del = Ui.text(this, "삭제", 12f, R.color.red_600, true).apply {
                setPadding(dp(8), dp(8), 0, dp(2))
                gravity = Gravity.END
                setOnClickListener { askDeleteAllowance(e) }
            }
            right.addView(del)
            row.addView(right)
            addTopMargin(allowListBox, row, 8)
        }
    }

    private fun askDeleteAllowance(e: AllowanceEntry) {
        AlertDialog.Builder(this)
            .setTitle("기록 삭제")
            .setMessage("${e.memo.ifBlank { if (e.isIncome) "수입" else "지출" }} · ${Ui.fmtNum(e.amount)}원 (${e.date})\n이 기록을 지울까요?")
            .setNegativeButton("취소", null)
            .setPositiveButton("삭제") { _, _ ->
                val kid = prefs.kid ?: return@setPositiveButton
                AllowanceStore.delete(this, kid, e.id)
                renderAllowance()
                refreshHomeData()
                Toast.makeText(this, "삭제했어요", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showAllowanceAddDialog() {
        if (prefs.kid == null) {
            showProfileDialog(first = true)
            return
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(4))
        }
        val typeGroup = PillGroup(this, listOf("수입", "지출"), listOf("in", "out"), "out")
        col.addView(Ui.text(this, "종류", 13f, R.color.text_secondary, true))
        col.addView(typeGroup.root, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        fun input(hint: String, inputType: Int): EditText {
            return EditText(this).apply {
                this.hint = hint
                this.inputType = inputType
                textSize = 16f
                setTextColor(color(R.color.text_primary))
                setHintTextColor(color(R.color.text_muted))
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = Ui.cardBg(this@MainActivity, 12)
            }
        }

        val amount = input("금액 (원)", InputType.TYPE_CLASS_NUMBER)
        col.addView(Ui.text(this, "금액", 13f, R.color.text_secondary, true).apply { setPadding(0, dp(12), 0, 0) })
        col.addView(amount, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        val memo = input("내용 (예: 할머니 용돈, 문방구)", InputType.TYPE_CLASS_TEXT)
        col.addView(Ui.text(this, "내용", 13f, R.color.text_secondary, true).apply { setPadding(0, dp(12), 0, 0) })
        col.addView(memo, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        val dateEt = input("YYYY-MM-DD (눌러서 달력에서 고르기)", InputType.TYPE_CLASS_TEXT)
        dateEt.setText(Ui.todayStr())
        dateEt.isFocusable = false
        dateEt.isClickable = true
        dateEt.setOnClickListener {
            val cur = Ui.parseDate(dateEt.text.toString().trim()) ?: Ui.parseDate(Ui.todayStr())
            if (cur != null) {
                try {
                    android.app.DatePickerDialog(this@MainActivity, { _, y, m, dd ->
                        dateEt.setText(String.format("%04d-%02d-%02d", y, m + 1, dd))
                    }, cur.year, cur.monthValue - 1, cur.dayOfMonth).show()
                } catch (_: Throwable) {
                }
            }
        }
        col.addView(Ui.text(this, "사용 날짜", 13f, R.color.text_secondary, true).apply { setPadding(0, dp(12), 0, 0) })
        val dateRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        dateRow.addView(dateEt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val todayBtn = pillButton(this, "오늘", R.color.green_100, R.color.green_700) { dateEt.setText(Ui.todayStr()) }
        dateRow.addView(todayBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8) })
        col.addView(dateRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        val dialog = AlertDialog.Builder(this)
            .setTitle("용돈기입장 입력")
            .setView(ScrollView(this).apply { addView(col) })
            .setNegativeButton("취소", null)
            .setPositiveButton("저장", null)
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
                if (d == null || String.format("%04d-%02d-%02d", d.year, d.monthValue, d.dayOfMonth) != dstr) {
                    Toast.makeText(this, "날짜를 YYYY-MM-DD 형식으로 적어 주세요", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val kid = prefs.kid ?: return@setOnClickListener
                AllowanceStore.add(
                    this, kid, dstr,
                    isIncome = typeGroup.selected == "in",
                    amount = amt,
                    memo = memo.text.toString()
                )
                dialog.dismiss()
                renderAllowance()
                refreshHomeData()
                Toast.makeText(this, "저장했어요", Toast.LENGTH_SHORT).show()
            }
        }
        dialog.show()
    }

    /* ─────────────────────────── 5. 📚 영단어 공부 ─────────────────────────── */

    private fun loadWords() {
        try {
            val txt = assets.open("words28.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            val arr = JSONArray(txt)
            val out = ArrayList<Word>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    Word(
                        word = o.optString("word", ""),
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
            words = out
        } catch (_: Throwable) {
            words = emptyList()
        }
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
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(28))
        }
        scroll.addView(col)

        col.addView(topBar("📚 영단어 공부"))

        studyBar = DateBarView(this, studyDate, Ui.todayStr()) { d ->
            studyDate = d
            onStudyDateChanged()
        }
        addTopMargin(col, studyBar.root, 8)

        // 타이머 카드
        val timerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 20, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        studyTvLabel = Ui.text(this, "오늘 공부 시간", 13f, R.color.text_secondary, false)
        timerCard.addView(studyTvLabel)
        studyTvTime = Ui.text(this, "0초", 30f, R.color.green_900, true).apply { setPadding(0, dp(4), 0, 0) }
        timerCard.addView(studyTvTime)
        studyTvReward = Ui.text(this, "+0칩 · 30분당 500칩", 14f, R.color.green_700, true).apply { setPadding(0, dp(2), 0, 0) }
        timerCard.addView(studyTvReward)
        studyBtnToggle = MaterialButton(this).apply {
            text = "▶ 공부 시작"
            textSize = 16f
            cornerRadius = dp(14)
            backgroundTintList = ColorStateList.valueOf(color(R.color.green_600))
            setTextColor(color(R.color.white))
            isAllCaps = false
            setOnClickListener { toggleStudy() }
        }
        timerCard.addView(studyBtnToggle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(54)).apply { topMargin = dp(12) })
        timerCard.addView(Ui.text(this, "2분 동안 터치나 단어 전환이 없으면 자동으로 일시정지돼요 (화면을 끄거나 나가도 정지)", 11.5f, R.color.text_muted, false).apply {
            setPadding(0, dp(8), 0, 0)
        })
        addTopMargin(col, timerCard, 10)

        // 지금 공부하는 단어 카드 (누르면 상세 + 발음 듣기)
        val wordCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 20, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            isClickable = true
            setOnClickListener { openWordDetail(wordIndex) }
        }
        wordCard.addView(Ui.text(this, "지금 공부하는 단어 · 눌러서 자세히 보기", 12f, R.color.text_secondary, false))
        studyCurrentWord = Ui.text(this, "-", 34f, R.color.green_900, true).apply { setPadding(0, dp(6), 0, 0) }
        wordCard.addView(studyCurrentWord)
        studyCurrentPron = Ui.text(this, "", 15f, R.color.text_secondary, false).apply { setPadding(0, dp(2), 0, 0) }
        wordCard.addView(studyCurrentPron)
        studyCurrentMean = Ui.text(this, "", 16f, R.color.text_primary, true).apply { setPadding(0, dp(4), 0, 0) }
        wordCard.addView(studyCurrentMean)
        addTopMargin(col, wordCard, 10)

        // 이전 / 다음 단어
        val navRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val prev = pillButton(this, "◀ 이전 단어", R.color.green_100, R.color.green_700) { stepWord(-1) }
        prev.gravity = Gravity.CENTER
        prev.setPadding(dp(10), dp(12), dp(10), dp(12))
        val next = pillButton(this, "다음 단어 ▶", R.color.green_600, R.color.white) { stepWord(1) }
        next.gravity = Gravity.CENTER
        next.setPadding(dp(10), dp(12), dp(10), dp(12))
        navRow.addView(prev, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        navRow.addView(next, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) })
        addTopMargin(col, navRow, 10)

        // 28단어 전체 목록
        val listCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 20, R.color.card_bg, R.color.card_stroke)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        listCard.addView(Ui.text(this, "28단어 전체", 16f, R.color.text_primary, true))
        listCard.addView(Ui.text(this, "단어를 누르면 뜻·어형 변형·팁·예문과 발음 듣기를 볼 수 있어요", 11.5f, R.color.text_muted, false).apply { setPadding(0, dp(2), 0, 0) })
        studyListBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listCard.addView(studyListBox)
        addTopMargin(col, listCard, 10)
        return scroll
    }

    private fun onStudyDateChanged() {
        if (studyDate != Ui.todayStr() && studyRunning) pauseStudy(false)
        renderStudy()
    }

    private fun renderStudy() {
        val kid = prefs.kid ?: return
        val today = Ui.todayStr()
        val isToday = studyDate == today
        val secs = StudyStore.seconds(this, kid, studyDate)
        studyTvLabel.text = if (isToday) "오늘 공부 시간" else "${Ui.shortDate(studyDate)} 공부 시간"
        studyTvTime.text = StudyStore.fmtTime(secs)
        studyTvReward.text = "+${Ui.fmtNum(StudyStore.reward(secs))}칩 · 30분당 500칩"
        if (isToday) {
            studyBtnToggle.isEnabled = true
            studyBtnToggle.alpha = 1f
            studyBtnToggle.text = if (studyRunning) "⏸ 일시정지" else "▶ 공부 시작"
        } else {
            studyBtnToggle.isEnabled = false
            studyBtnToggle.alpha = 0.45f
            studyBtnToggle.text = "지난 날 기록 (보기만 할 수 있어요)"
        }
        renderStudyCurrentWord()
        renderStudyList()
    }

    private fun renderStudyTimer(secs: Long) {
        studyTvTime.text = StudyStore.fmtTime(secs)
        studyTvReward.text = "+${Ui.fmtNum(StudyStore.reward(secs))}칩 · 30분당 500칩"
    }

    private fun renderStudyCurrentWord() {
        if (words.isEmpty()) {
            studyCurrentWord.text = "-"
            studyCurrentPron.text = ""
            studyCurrentMean.text = "단어를 불러오지 못했어요"
            return
        }
        val w = words[wordIndex.coerceIn(0, words.size - 1)]
        studyCurrentWord.text = w.word
        studyCurrentPron.text = "[${w.pron}]"
        studyCurrentMean.text = "${w.pos} · ${w.mean}"
    }

    private fun renderStudyList() {
        studyListBox.removeAllViews()
        if (words.isEmpty()) {
            studyListBox.addView(Ui.text(this, "단어를 불러오지 못했어요", 14f, R.color.text_secondary, false))
            return
        }
        words.forEachIndexed { i, w ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(9), 0, dp(9))
                isClickable = true
                setOnClickListener {
                    wordIndex = i
                    studyIdle = 0
                    renderStudyCurrentWord()
                    openWordDetail(i)
                }
            }
            row.addView(Ui.text(this, w.word, 16f, if (i == wordIndex) R.color.green_700 else R.color.text_primary, true),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(Ui.text(this, "[${w.pron}]", 12f, R.color.text_muted, false).apply { setPadding(0, 0, dp(8), 0) })
            row.addView(Ui.text(this, w.mean, 13f, R.color.text_secondary, false).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f))
            studyListBox.addView(row)
        }
    }

    private fun stepWord(delta: Int) {
        if (words.isEmpty()) return
        wordIndex = ((wordIndex + delta) % words.size + words.size) % words.size
        studyIdle = 0
        renderStudyCurrentWord()
        renderStudyList()
    }

    private fun toggleStudy() {
        if (studyDate != Ui.todayStr()) {
            Toast.makeText(this, "지난 날 기록은 보기만 할 수 있어요", Toast.LENGTH_SHORT).show()
            return
        }
        if (prefs.kid == null) {
            showProfileDialog(first = true)
            return
        }
        if (studyRunning) pauseStudy(false) else startStudy()
    }

    private fun startStudy() {
        if (studyRunning) return
        studyRunning = true
        studyIdle = 0
        studyBtnToggle.text = "⏸ 일시정지"
        handler.removeCallbacks(studyTick)
        handler.postDelayed(studyTick, 1000L)
    }

    private fun pauseStudy(auto: Boolean) {
        if (!studyRunning) return
        studyRunning = false
        handler.removeCallbacks(studyTick)
        if (studyDate == Ui.todayStr()) studyBtnToggle.text = "▶ 공부 시작"
        if (studyRunning) return
        if (auto) {
            Toast.makeText(this, "2분 동안 터치가 없어서 자동으로 일시정지했어요", Toast.LENGTH_LONG).show()
        }
        refreshHomeDataIfHome()
    }

    private fun refreshHomeDataIfHome() {
        if (currentScreen == SCR_HOME && mainShown) refreshHomeData()
    }

    private fun openWordDetail(index: Int) {
        if (words.isEmpty()) return
        val i = index.coerceIn(0, words.size - 1)
        wordIndex = i
        studyIdle = 0
        renderStudyCurrentWord()
        val w = words[i]

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(26))
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(Ui.text(this, w.word, 32f, R.color.green_900, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(Ui.text(this, "[${w.pron}]", 16f, R.color.text_secondary, false))
        col.addView(head)
        col.addView(Ui.text(this, "${w.pos} · ${w.mean}", 17f, R.color.text_primary, true).apply { setPadding(0, dp(4), 0, 0) })

        val ttsBtn = MaterialButton(this).apply {
            text = "🔊 발음 듣기"
            textSize = 15f
            cornerRadius = dp(12)
            backgroundTintList = ColorStateList.valueOf(color(R.color.green_600))
            setTextColor(color(R.color.white))
            isAllCaps = false
            setOnClickListener { speakWord(w.word) }
        }
        col.addView(ttsBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(12) })

        col.addView(detailSection("어형 변형", buildString {
            append("과거 · 과거분사: ${w.past}\n")
            append("-ing · 3인칭 단수: ${w.ing}\n")
            append("복수형: ${w.pl}\n")
            append("파생어: ${w.deriv}")
        }))
        col.addView(detailSection("스펠링 · 문법 팁", w.tip))
        col.addView(detailSection("쉬운 예문", "${w.exEn}\n${w.exKo}"))

        val scroll = ScrollView(this).apply { addView(col) }
        val sheet = BottomSheetDialog(this)
        sheet.setContentView(scroll)
        sheet.show()
    }

    private fun detailSection(title: String, body: String): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.cardBg(this@MainActivity, 14, R.color.green_50, R.color.green_100)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        box.addView(Ui.text(this, title, 12f, R.color.green_700, true))
        box.addView(Ui.text(this, body, 15f, R.color.text_primary, false).apply {
            setPadding(0, dp(4), 0, 0)
            setLineSpacing(dp(3).toFloat(), 1.1f)
        })
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.topMargin = dp(10)
        box.layoutParams = lp
        return box
    }

    /* ─────────────────────────── 유틸 ─────────────────────────── */

    private fun color(id: Int): Int = ContextCompat.getColor(this, id)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
}
