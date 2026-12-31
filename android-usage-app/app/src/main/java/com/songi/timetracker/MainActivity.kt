package com.songi.timetracker

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.provider.Settings
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.songi.timetracker.databinding.ActivityMainBinding
import com.songi.timetracker.databinding.DialogProfileBinding
import com.songi.timetracker.databinding.ItemSettleBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAB_TODAY = 0
        private const val TAB_SETTLE = 1
        private const val TAB_KIOSK = 2

        /** 자동 list 조회를 너무 자주 하지 않도록 (onCreate + onResume 등 연속 호출 합치기) */
        private const val SETTLE_MIN_GAP_MS = 2500L

        /** 키오스크(chip-ledger) GitHub Pages + ?api= Apps Script 배포 URL (2026-12-31 배포본) */
        const val KIOSK_URL =
            "https://thdwnsrl83.github.io/mochi-ai-friend/chip-ledger/?api=https%3A%2F%2Fscript.google.com%2Fmacros%2Fs%2FAKfycbxWe_IBdDIw94ZghFTvZvk6YpR87PZhNLDjjA6CsXTWKUZgQnX9bwbTQewSvwl1LaXq%2Fexec"

        /** 이 주소 안에서만 WebView 로 이동하고, 바깥 링크는 기본 브라우저로 보낸다 */
        private const val KIOSK_URL_PREFIX = "https://thdwnsrl83.github.io/mochi-ai-friend/chip-ledger/"
    }

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())
    private var busy = false
    private var receiverRegistered = false
    private var profileDialogShowing = false

    /* ── 탭 ── */
    private var currentTab = TAB_TODAY

    /* ── 정산 확인 탭 (v1.2) ── */
    private var settleRecords: List<SettleRec> = emptyList()   // 내 확정 기록(최신순)
    private var settleHasData = false                          // 한 번이라도 list 를 받아왔는지
    private var settleError = ""                               // 마지막 list 조회 오류(빈 문자열 = 정상)
    private var settleFetching = false
    private var settleLastFetchAt = 0L
    private var payingKey: String? = null                      // markPaid 보내는 중인 카드(date|kid)

    /* ── 키오스크 탭 (v1.2, WebView 는 처음 열 때 lazy load) ── */
    private var kioskWeb: WebView? = null
    private var pendingWebPermission: PermissionRequest? = null

    /** 뒤로가기: 키오스크 탭일 때만 가로챈다 (canGoBack 이면 뒤로, 아니면 오늘 사용시간 탭으로) */
    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (currentTab != TAB_KIOSK) return
            val wv = kioskWeb
            if (wv != null && wv.canGoBack()) {
                wv.goBack()
                return
            }
            // 키오스크 탭에서 더 돌아갈 페이지가 없으면 오늘 사용시간 탭으로
            b.bottomNav.selectedItemId = R.id.nav_today
        }
    }

    /**
     * WebView 카메라 요청(RESOURCE_VIDEO_CAPTURE) 때 Android CAMERA 런타임 권한을 결과받아
     * 허용됐으면 그때 WebView 권한 요청을 grant, 거부됐으면 deny 한다.
     */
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
            refreshUsage()
            handler.postDelayed(this, 30_000L)
        }
    }

    private val sentReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshSheetCard()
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

        // 메인 화면 (탭 1: 오늘 사용시간)
        b.swAuto30.isChecked = prefs.auto30
        b.swAutoSend.isChecked = prefs.autoSend

        b.btnSettings.setOnClickListener { showProfileDialog(false) }
        b.btn15.setOnClickListener { setScreenTimeout(15_000) }
        b.btn30.setOnClickListener { setScreenTimeout(30_000) }
        b.btn60.setOnClickListener { setScreenTimeout(60_000) }
        b.tvSendHint.setOnClickListener { openBatterySettings() }

        b.swAuto30.setOnCheckedChangeListener { _, checked ->
            prefs.auto30 = checked
            if (checked) {
                ScreenTimeout.enforceIfNeeded(this, true)
                Toast.makeText(this, "30초로 자동 유지할게요", Toast.LENGTH_SHORT).show()
            }
            refreshTimeout()
        }
        b.swAutoSend.setOnCheckedChangeListener { _, checked ->
            prefs.autoSend = checked
            refreshSheetCard()
        }
        b.btnSend.setOnClickListener { sendNow() }

        // 하단 탭 3개: 오늘 사용시간 · 정산 확인 · 키오스크
        b.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_today -> selectTab(TAB_TODAY)
                R.id.nav_settle -> selectTab(TAB_SETTLE)
                R.id.nav_kiosk -> selectTab(TAB_KIOSK)
                else -> return@setOnItemSelectedListener false
            }
            true
        }

        // 정산 확인 탭
        b.btnSettleRefresh.setOnClickListener { refreshSettle(force = true, manual = true) }

        // 키오스크 탭 (상단 ↻ 새로고침)
        b.btnKioskRefresh.setOnClickListener {
            val wv = kioskWeb
            if (wv == null) {
                ensureKioskLoaded()
                applyTabVisibility()
            } else {
                wv.reload()
            }
        }

        applyTabVisibility()
        updateSettleBadge()

        // 처음 프레임부터 게이트/메인 중 맞는 화면만 보이게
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
        // 게이트 화면: 권한 2개 상태를 새로 읽고, 둘 다 허용되면 자동으로 메인 진입
        val ready = refreshGate()
        if (ready) enterMain() else leaveMain()
    }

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
        // 키오스크 WebView 상태 보존(타이머·미디어만 잠시 멈춤)
        try {
            kioskWeb?.onPause()
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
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
        super.onDestroy()
    }

    /* ─────────────────────────── 필수 권한 게이트 ─────────────────────────── */

    private fun bothPermissionsGranted(): Boolean =
        UsageCollector.hasPermission(this) && ScreenTimeout.canWrite(this)

    /** 게이트 버튼 2개의 상태를 갱신하고, 두 권한이 모두 허용됐는지 돌려준다 */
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
        b.gate.root.visibility = View.GONE
        b.mainRoot.visibility = View.VISIBLE
        applyTabVisibility()

        ScreenTimeout.enforceIfNeeded(this, prefs.auto30)
        refreshTimeout()
        refreshSheetCard()

        // 화면이 꺼질 때 즉시 전송(ACTION_SCREEN_OFF)을 받기 위한 조용한 포그라운드 서비스
        UsageMonitorService.start(this)

        if (!prefs.hasProfile && !profileDialogShowing) showProfileDialog(true)

        refreshUsage()
        if (currentTab == TAB_SETTLE) renderSettle()
        // 메인 진입 + onResume 마다 가볍게 list 1회 조회 (게이트 미통과 시에는 호출되지 않는다)
        refreshSettle(force = false)

        handler.removeCallbacks(ticker)
        handler.postDelayed(ticker, 30_000L)
    }

    private fun leaveMain() {
        b.mainRoot.visibility = View.GONE
        b.gate.root.visibility = View.VISIBLE
        handler.removeCallbacks(ticker)
        // 게이트 화면일 때는 키오스크 WebView 도 멈춰 둔다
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

    private fun openBatterySettings() {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
            }
        }
    }

    /* ─────────────────────────── 하단 탭 3개 ─────────────────────────── */

    private fun selectTab(tab: Int) {
        currentTab = tab
        if (tab == TAB_KIOSK) ensureKioskLoaded()
        applyTabVisibility()
        when (tab) {
            TAB_SETTLE -> {
                // 정산 확인 탭을 열 때마다 가볍게 list 1회 조회
                renderSettle()
                refreshSettle(force = false)
            }
            TAB_KIOSK -> {
                // ensureKioskLoaded() 가 처음 한 번만 페이지를 불러온다
            }
        }
    }

    /** 현재 탭에 맞는 화면만 보이게 한다 (다른 탭의 스크롤 위치·WebView 상태는 그대로 보존) */
    private fun applyTabVisibility() {
        b.mainScroll.visibility = if (currentTab == TAB_TODAY) View.VISIBLE else View.GONE
        b.settleScroll.visibility = if (currentTab == TAB_SETTLE) View.VISIBLE else View.GONE
        b.kioskPage.visibility = if (currentTab == TAB_KIOSK) View.VISIBLE else View.GONE
        backCallback.isEnabled = currentTab == TAB_KIOSK

        val wv = kioskWeb
        if (wv != null) {
            try {
                if (currentTab == TAB_KIOSK) wv.onResume() else wv.onPause()
            } catch (_: Throwable) {
            }
        }
    }

    /* ─────────────────────────── 화면 꺼짐 시간 ─────────────────────────── */

    private fun setScreenTimeout(ms: Int) {
        if (!ScreenTimeout.canWrite(this)) {
            Toast.makeText(this, "먼저 ② 시스템 설정 수정을 허용해 주세요", Toast.LENGTH_SHORT).show()
            openWriteSettings()
            return
        }
        val ok = ScreenTimeout.set(this, ms)
        if (!ok) {
            Toast.makeText(this, "화면 꺼짐 시간을 바꾸지 못했어요", Toast.LENGTH_SHORT).show()
            return
        }
        if (ms != ScreenTimeout.TARGET_MS && prefs.auto30) {
            prefs.auto30 = false
            b.swAuto30.isChecked = false
            Toast.makeText(
                this,
                "화면 꺼짐 ${ScreenTimeout.format(ms)}로 바꿨어요 · '30초 자동 유지'는 껐어요",
                Toast.LENGTH_SHORT
            ).show()
        } else {
            Toast.makeText(this, "화면 꺼짐 ${ScreenTimeout.format(ms)}로 바꿨어요", Toast.LENGTH_SHORT).show()
        }
        refreshTimeout()
    }

    private fun refreshTimeout() {
        val cur = ScreenTimeout.current(this)
        val can = ScreenTimeout.canWrite(this)
        b.tvTimeout.text = ScreenTimeout.format(cur)
        paintTimeoutButton(b.btn15, can && cur == 15_000)
        paintTimeoutButton(b.btn30, can && cur == 30_000)
        paintTimeoutButton(b.btn60, can && cur == 60_000)
        b.tvTimeoutHint.text = when {
            !can -> "② 시스템 설정 수정을 허용하면 아래 버튼으로 바로 바꿀 수 있어요"
            prefs.auto30 -> "30초보다 길어지면 앱을 열 때 · 15분마다 자동으로 30초로 맞춰요"
            else -> "'30초로 자동 유지'가 꺼져 있어요"
        }
    }

    private fun paintTimeoutButton(btn: MaterialButton, selected: Boolean) {
        if (selected) {
            btn.backgroundTintList = ColorStateList.valueOf(color(R.color.green_600))
            btn.setTextColor(color(R.color.white))
            btn.strokeWidth = 0
        } else {
            btn.backgroundTintList = ColorStateList.valueOf(color(R.color.white))
            btn.setTextColor(color(R.color.green_700))
            btn.strokeWidth = dp(1)
            btn.strokeColor = ColorStateList.valueOf(color(R.color.green_200))
        }
    }

    /* ─────────────────────────── 탭 1: 오늘 사용시간 (v1.1 그대로) ─────────────────────────── */

    private fun refreshUsage() {
        if (!UsageCollector.hasPermission(this)) {
            b.tvTotal.text = "권한 필요"
            b.tvChips.text = ""
            b.tvRule.text = "3시간 무료 · 초과 시 30분당 500칩"
            b.tvUpdated.text = "① 사용 정보 접근을 허용하면 오늘 사용시간이 보여요"
            b.listApps.removeAllViews()
            b.tvNoApps.visibility = View.VISIBLE
            b.tvNoApps.text = "① 사용 정보 접근을 허용해 주세요"
            b.tvExcluded.text = "전화 0분 · 문자 0분"
            return
        }
        Thread {
            val res = try {
                UsageCollector.collect(this)
            } catch (_: Throwable) {
                null
            }
            runOnUiThread {
                if (res != null && !isFinishing && !isDestroyed) renderUsage(res)
            }
        }.start()
    }

    private fun renderUsage(res: UsageResult) {
        val mins = Math.round(res.totalMs / 60000.0).toInt()
        b.tvTotal.text = formatMinutes(mins)

        val free = prefs.freeMin
        val per = prefs.chipPer30
        val over = Math.max(0, mins - free)
        if (over <= 0) {
            b.tvChips.text = "무료 ${formatMinutes(free)} 이내 · 예상 칩 0칩"
            b.tvChips.setTextColor(color(R.color.green_700))
        } else {
            val exact = Math.round(over * per / 30.0).toInt()
            val payout = if (prefs.payoutRound100) (Math.round(exact / 100.0) * 100).toInt() else exact
            val extra = if (payout != exact) " · 지급 ${payout}칩" else ""
            b.tvChips.text = "초과 ${formatMinutes(over)} · 예상 칩 ${exact}칩$extra"
            b.tvChips.setTextColor(color(R.color.warn_text))
        }
        b.tvRule.text = "${formatMinutes(free)} 무료 · 초과 시 30분당 ${per}칩"

        val endFmt = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(res.endMs))
        b.tvUpdated.text = "오늘 00:00 ~ $endFmt 기준 · 전화·문자는 합계에서 빠져요"

        renderApps(res.apps)
        val phoneMin = Math.round(res.phoneMs / 60000.0).toInt()
        val smsMin = Math.round(res.smsMs / 60000.0).toInt()
        b.tvExcluded.text = "전화 ${formatMinutes(phoneMin)} · 문자 ${formatMinutes(smsMin)}"
    }

    private fun renderApps(apps: List<AppUsage>) {
        b.listApps.removeAllViews()
        if (apps.isEmpty()) {
            b.tvNoApps.visibility = View.VISIBLE
            b.tvNoApps.text = "아직 기록이 없어요"
            return
        }
        b.tvNoApps.visibility = View.GONE
        for (a in apps) {
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            row.setPadding(0, dp(7), 0, dp(7))

            val name = TextView(this)
            name.text = a.label
            name.textSize = 16f
            name.setTextColor(color(if (a.deleted) R.color.text_secondary else R.color.text_primary))
            name.maxLines = 1
            name.ellipsize = TextUtils.TruncateAt.END
            row.addView(name, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            val time = TextView(this)
            time.text = formatAppMs(a.ms)
            time.textSize = 16f
            time.setTypeface(null, Typeface.BOLD)
            time.setTextColor(color(if (a.deleted) R.color.text_secondary else R.color.green_700))
            row.addView(time, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

            b.listApps.addView(row)
        }
    }

    private fun formatMinutes(totalMin: Int): String {
        if (totalMin <= 0) return "0분"
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h == 0 -> "${m}분"
            m == 0 -> "${h}시간"
            else -> "${h}시간 ${m}분"
        }
    }

    private fun formatAppMs(ms: Long): String {
        if (ms < 60_000L) return "${Math.max(1, (ms / 1000).toInt())}초"
        return formatMinutes(Math.round(ms / 60000.0).toInt())
    }

    /* ─────────────────────────── 탭 2: 정산 확인 (v1.2) ─────────────────────────── */

    /**
     * GET ?action=list (읽기 전용) 로 확정 내역을 다시 받아 온다.
     *  - 권한 게이트 미통과 시 호출하지 않는다
     *  - force=false 면 2.5초 안의 연속 호출(메인 진입 + onResume 등)은 합친다
     */
    private fun refreshSettle(force: Boolean, manual: Boolean = false) {
        if (!bothPermissionsGranted()) {
            if (manual) Toast.makeText(this, "필수 권한 2개를 먼저 허용해 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        val kid = prefs.kid
        if (kid.isNullOrEmpty()) {
            settleRecords = emptyList()
            settleHasData = false
            updateSettleBadge()
            if (currentTab == TAB_SETTLE) renderSettle()
            if (manual) Toast.makeText(this, "먼저 이 기기 주인을 정해 주세요", Toast.LENGTH_SHORT).show()
            return
        }
        if (settleFetching) return
        val now = System.currentTimeMillis()
        if (!force && now - settleLastFetchAt < SETTLE_MIN_GAP_MS) return

        settleFetching = true
        settleLastFetchAt = now
        b.btnSettleRefresh.isEnabled = false
        if (currentTab == TAB_SETTLE) renderSettle()

        Thread {
            val res = SheetClient.fetchList(prefs.apiUrl)
            runOnUiThread {
                settleFetching = false
                b.btnSettleRefresh.isEnabled = true
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (res.ok) {
                    // 무료 시간·칩 단가·지급 모드도 시트 설정과 맞춰 둔다
                    res.config?.let { c -> prefs.saveRemoteConfig(c.freeMin, c.chipPer30, c.payoutMode) }
                    if (prefs.kid != kid) {
                        // 조회 중에 기기 주인이 바뀌었으면 새 주인 것으로 다시 받아 온다
                        refreshSettle(force = true)
                        return@runOnUiThread
                    }
                    settleRecords = SettleLogic.confirmedFor(res.records, kid)
                    settleHasData = true
                    settleError = ""
                    updateSettleBadge()
                    if (currentTab == TAB_SETTLE) renderSettle()
                    if (manual) Toast.makeText(this, "새로고침했어요", Toast.LENGTH_SHORT).show()
                } else {
                    settleError = res.error.ifBlank { "연결 실패" }
                    if (currentTab == TAB_SETTLE) renderSettle()
                    if (manual) Toast.makeText(this, "새로고침 실패 — 연결을 확인해 주세요", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun renderSettle() {
        val kid = prefs.kid
        b.tvSettleTitle.text = if (kid.isNullOrEmpty()) "정산 확인" else "${kid}님 정산 확인"
        b.btnSettleRefresh.isEnabled = !settleFetching

        val list = settleRecords
        val unpaid = SettleLogic.unpaidOf(list)

        // ── 미정산 요약 카드 ──
        when {
            kid.isNullOrEmpty() -> {
                b.tvSettleSummary.text = "이 기기 주인을 먼저 정해 주세요"
                b.tvSettleSummarySub.text = "오늘 사용시간 탭에서 '누구 기기?'를 눌러 고를 수 있어요"
                b.tvSettleSummary.setTextColor(color(R.color.text_secondary))
            }
            !settleHasData && settleFetching -> {
                b.tvSettleSummary.text = "불러오는 중…"
                b.tvSettleSummarySub.text = ""
                b.tvSettleSummary.setTextColor(color(R.color.text_secondary))
            }
            !settleHasData && settleError.isNotEmpty() -> {
                b.tvSettleSummary.text = "정산 내역을 불러오지 못했어요"
                b.tvSettleSummarySub.text = "↻ 새로고침을 눌러 다시 시도해 주세요"
                b.tvSettleSummary.setTextColor(color(R.color.warn_text))
            }
            else -> {
                b.tvSettleSummary.text = SettleLogic.summaryText(list)
                b.tvSettleSummarySub.text = SettleLogic.summarySubText(list)
                b.tvSettleSummary.setTextColor(
                    color(if (list.isNotEmpty() && unpaid.isEmpty()) R.color.green_700 else R.color.green_900)
                )
            }
        }

        // ── 조회 상태 줄 ──
        b.tvSettleStatus.text = when {
            settleError.isNotEmpty() && settleHasData -> "새로고침 실패 — $settleError"
            settleFetching && !settleHasData -> "불러오는 중…"
            settleLastFetchAt > 0 -> {
                val t = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(settleLastFetchAt))
                "마지막 조회 $t" + (if (settleFetching) " · 새로고침 중…" else "")
            }
            else -> ""
        }
        b.tvSettleStatus.setTextColor(color(if (settleError.isNotEmpty()) R.color.warn_text else R.color.text_muted))

        // ── 확정 항목 카드 (최신순) ──
        b.listSettle.removeAllViews()
        for (r in list) addSettleCard(r)

        updateSettleBadge()
    }

    private fun addSettleCard(r: SettleRec) {
        val cb = ItemSettleBinding.inflate(layoutInflater, b.listSettle, false)
        cb.tvSettleDate.text = SettleLogic.dateLabel(r.date)
        cb.tvSettleUse.text = SettleLogic.useText(r)
        cb.tvSettleChips.text = "${SettleLogic.fmtNum(r.payoutChips)}칩"

        val status = SettleLogic.statusOf(r)
        when (status) {
            SettleStatus.UNPAID -> {
                cb.tvSettleBadge.text = "정산 대기"
                cb.tvSettleBadge.setTextColor(color(R.color.warn_text))
                cb.tvSettleBadge.backgroundTintList = ColorStateList.valueOf(color(R.color.amber_100))
                cb.tvSettleChips.setTextColor(color(R.color.green_700))
            }
            SettleStatus.PAID -> {
                cb.tvSettleBadge.text = "정산 완료"
                cb.tvSettleBadge.setTextColor(color(R.color.green_700))
                cb.tvSettleBadge.backgroundTintList = ColorStateList.valueOf(color(R.color.green_100))
                cb.tvSettleChips.setTextColor(color(R.color.text_muted))
            }
            SettleStatus.NO_CHIPS -> {
                cb.tvSettleBadge.text = "낼 칩 없음"
                cb.tvSettleBadge.setTextColor(color(R.color.text_secondary))
                cb.tvSettleBadge.backgroundTintList = ColorStateList.valueOf(color(R.color.gray_100))
                cb.tvSettleChips.setTextColor(color(R.color.text_muted))
            }
        }

        if (status == SettleStatus.UNPAID) {
            val key = r.date + "|" + r.kid
            cb.btnSettlePay.visibility = View.VISIBLE
            if (payingKey == key) {
                cb.btnSettlePay.isEnabled = false
                cb.btnSettlePay.text = "보내는 중…"
            } else {
                cb.btnSettlePay.isEnabled = payingKey == null
                cb.btnSettlePay.text = "칩 내고 정산완료"
            }
            cb.btnSettlePay.setOnClickListener { askPay(r) }
        } else {
            cb.btnSettlePay.visibility = View.GONE
        }
        b.listSettle.addView(cb.root)
    }

    /** '칩 내고 정산완료' → 확인 다이얼로그 → [네, 넣었어요] 일 때만 markPaid 호출 */
    private fun askPay(r: SettleRec) {
        if (payingKey != null) return
        val dialog = AlertDialog.Builder(this)
            .setTitle("${SettleLogic.shortDate(r.date)} 정산")
            .setMessage(
                "${SettleLogic.fmtNum(r.payoutChips)}칩을 통에 넣었나요?\n\n" +
                    "${r.kid} · ${SettleLogic.useText(r)}"
            )
            .setNegativeButton("취소", null)
            .setPositiveButton("네, 넣었어요", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                dialog.dismiss()
                confirmPay(r)
            }
        }
        dialog.show()
    }

    /** POST { action:'markPaid', date, kid } — Code.gs doPost 의 markPaid 그대로 */
    private fun confirmPay(r: SettleRec) {
        if (payingKey != null) return
        val key = r.date + "|" + r.kid
        payingKey = key
        renderSettle()

        Thread {
            val res = SheetClient.markPaid(prefs.apiUrl, r.date, r.kid)
            runOnUiThread {
                payingKey = null
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (res.ok) {
                    // 서버가 돌려준 기록(paid=true)으로 그 카드만 교체 → 즉시 '정산 완료' 초록 배지
                    settleRecords = settleRecords.map { cur ->
                        if (cur.date == r.date && cur.kid == r.kid) {
                            val nr = res.record
                            if (nr != null) nr.copy(paid = true) else cur.copy(paid = true)
                        } else {
                            cur
                        }
                    }
                    renderSettle()
                    Toast.makeText(
                        this,
                        "정산 완료 ✓ · ${SettleLogic.fmtNum(r.payoutChips)}칩",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    // 실패: paid 는 그대로 두고 버튼만 원래대로 되돌린다
                    renderSettle()
                    Toast.makeText(
                        this,
                        "정산 실패 — ${SettleLogic.payErrorText(res.error)}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }.start()
    }

    /** 정산 확인 탭 배지: 미정산 확정 건수(N), 0건이면 숨김 */
    private fun updateSettleBadge() {
        val n = SettleLogic.unpaidOf(settleRecords).size
        val badge = b.bottomNav.getOrCreateBadge(R.id.nav_settle)
        if (n > 0) {
            badge.setBackgroundColor(color(R.color.orange_600))
            badge.setBadgeTextColor(color(R.color.white))
            badge.setMaxCharacterCount(3)
            badge.number = n
            badge.setVisible(true)
        } else {
            badge.clearNumber()
            badge.setVisible(false)
        }
    }

    /* ─────────────────────────── 탭 3: 키오스크 WebView (v1.2) ─────────────────────────── */

    /** 키오스크 탭을 처음 열 때만 WebView 를 만들고 페이지를 불러온다 (lazy load) */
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
            // target="_blank" 링크(구글·네이버 검색 등)는 onCreateWindow 로 받아 기본 브라우저로 보낸다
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
            /** 바코드 스캔(getUserMedia) → RESOURCE_VIDEO_CAPTURE 권한 요청 처리 */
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
                    // 이미 카메라 권한이 있으면 WebView 에 바로 허용
                    try {
                        request.grant(res)
                    } catch (_: Throwable) {
                    }
                } else {
                    // Android CAMERA 런타임 권한을 먼저 받고(결과는 cameraPermLauncher), 받으면 grant / 아니면 deny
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

        // JSON 백업(blob:) 다운로드는 WebView 에서 바로 저장할 수 없어 안내만, http(s) 는 브라우저로
        wv.setDownloadListener { url, _, _, _, _ ->
            when {
                url.startsWith("http://") || url.startsWith("https://") -> openExternal(url)
                url.startsWith("blob:") || url.startsWith("data:") ->
                    Toast.makeText(this, "파일 저장은 크롬 브라우저에서 할 수 있어요", Toast.LENGTH_LONG).show()
            }
        }

        b.kioskContainer.addView(wv)
        wv.loadUrl(KIOSK_URL)
    }

    private fun openExternal(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Throwable) {
        }
    }

    /* ─────────────────────────── 시트 전송 (v1.1 그대로) ─────────────────────────── */

    private fun refreshSheetCard() {
        val kid = prefs.kid
        b.btnSettings.text = if (kid == null) "누구 기기?" else "$kid · ${prefs.deviceType} ▾"
        b.tvSheetWho.text = if (kid == null) "아직 이 기기 주인이 정해지지 않았어요" else "이 기기: $kid · ${prefs.deviceType}"
        b.btnSend.isEnabled = kid != null && !busy
        b.swAutoSend.isEnabled = kid != null

        when {
            prefs.lastSendAt == 0L -> {
                b.tvSendStatus.text = "아직 보내지 않음"
                b.tvSendStatus.setTextColor(color(R.color.text_secondary))
            }
            prefs.lastSendOk -> {
                val t = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(prefs.lastSendAt))
                b.tvSendStatus.text = "마지막 전송 $t ✓ 성공 (오늘 ${prefs.lastSendMinutes}분)"
                b.tvSendStatus.setTextColor(color(R.color.green_700))
            }
            else -> {
                val t = SimpleDateFormat("HH:mm", Locale.KOREA).format(Date(prefs.lastSendAt))
                b.tvSendStatus.text = "마지막 전송 $t ✗ ${prefs.lastSendMsg}"
                b.tvSendStatus.setTextColor(color(R.color.warn_text))
            }
        }
    }

    private fun sendNow() {
        val kid = prefs.kid
        if (kid == null) {
            showProfileDialog(true)
            return
        }
        if (!UsageCollector.hasPermission(this)) {
            Toast.makeText(this, "먼저 ① 사용 정보 접근을 허용해 주세요", Toast.LENGTH_SHORT).show()
            openUsageAccessSettings()
            return
        }
        busy = true
        b.btnSend.isEnabled = false
        b.btnSend.text = "보내는 중…"
        Thread {
            val res = try {
                UsageCollector.collect(this)
            } catch (_: Throwable) {
                null
            }
            val mins = if (res != null) Math.round(res.totalMs / 60000.0).toInt() else -1
            SheetClient.fetchConfig(prefs.apiUrl)?.let { cfg ->
                prefs.saveRemoteConfig(
                    cfg.optInt("freeMin", prefs.freeMin),
                    cfg.optInt("chipPer30", prefs.chipPer30),
                    cfg.optString("payoutMode", if (prefs.payoutRound100) "round100" else "exact")
                )
            }
            val r = if (mins >= 0) {
                SheetClient.sendDeviceUsage(this, prefs, mins)
            } else {
                SheetClient.SendResult(false, "사용시간을 읽지 못했어요")
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                busy = false
                b.btnSend.text = "지금 시트로 전송"
                Toast.makeText(
                    this,
                    if (r.ok) "시트로 보냈어요 ✓ (오늘 ${r.minutes}분)" else r.message,
                    if (r.ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
                ).show()
                refreshSheetCard()
                refreshUsage()
            }
        }.start()
    }

    /* ─────────────────────────── 누구 기기인가요? ─────────────────────────── */

    private fun showProfileDialog(force: Boolean) {
        if (profileDialogShowing) return
        profileDialogShowing = true
        val d = DialogProfileBinding.inflate(layoutInflater)
        fillChips(d.chipKids, listOf("이산", "이서", "이설", "이수", "이솔"), prefs.kid)
        fillChips(d.chipDevice, listOf("폰", "태블릿"), prefs.deviceType)
        d.etApi.setText(prefs.apiUrl)

        val builder = AlertDialog.Builder(this)
            .setView(d.root)
            .setCancelable(!force)
            .setPositiveButton(if (force) "시작하기" else "저장", null)
        if (!force) builder.setNegativeButton("취소", null)
        val dialog = builder.create()
        dialog.setCanceledOnTouchOutside(!force)
        dialog.setOnDismissListener { profileDialogShowing = false }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val kidChip = d.chipKids.findViewById<Chip>(d.chipKids.checkedChipId)
                if (kidChip == null) {
                    Toast.makeText(this, "이름을 먼저 눌러 주세요", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val devChip = d.chipDevice.findViewById<Chip>(d.chipDevice.checkedChipId)
                if (devChip == null) {
                    Toast.makeText(this, "폰 / 태블릿을 먼저 눌러 주세요", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val dev = devChip.text.toString()
                val oldKid = prefs.kid
                val oldApi = prefs.apiUrl
                prefs.kid = kidChip.text.toString()
                prefs.deviceType = dev
                val url = d.etApi.text.toString().trim()
                if (url.isNotEmpty()) prefs.apiUrl = url
                dialog.dismiss()
                refreshSheetCard()
                refreshTimeout()
                refreshUsage()
                // 기기 주인·시트 주소가 바뀌면 정산 확인 내역을 새로 받아 온다
                if (oldKid != prefs.kid || oldApi != prefs.apiUrl) {
                    settleRecords = emptyList()
                    settleHasData = false
                    settleError = ""
                    settleLastFetchAt = 0L
                    updateSettleBadge()
                    if (currentTab == TAB_SETTLE) renderSettle()
                    refreshSettle(force = true)
                }
                Toast.makeText(this, "${prefs.kid} · $dev 기기로 저장했어요", Toast.LENGTH_SHORT).show()
            }
        }
        dialog.show()
    }

    private fun fillChips(group: ChipGroup, items: List<String>, selected: String?) {
        group.removeAllViews()
        var checkedId = View.NO_ID
        for (item in items) {
            val chip = layoutInflater.inflate(R.layout.view_chip, group, false) as Chip
            chip.text = item
            chip.id = View.generateViewId()
            group.addView(chip)
            if (item == selected) checkedId = chip.id
        }
        if (checkedId != View.NO_ID) group.check(checkedId)
    }

    private fun color(id: Int): Int = ContextCompat.getColor(this, id)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
