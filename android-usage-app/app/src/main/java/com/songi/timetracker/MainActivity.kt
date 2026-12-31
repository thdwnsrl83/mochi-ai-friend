package com.songi.timetracker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.songi.timetracker.databinding.ActivityMainBinding
import com.songi.timetracker.databinding.DialogProfileBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())
    private var busy = false
    private var receiverRegistered = false
    private var profileDialogShowing = false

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

        // 필수 권한 게이트 버튼
        b.gate.btnGateUsage.setOnClickListener { openUsageAccessSettings() }
        b.gate.btnGateWrite.setOnClickListener { openWriteSettings() }

        // 메인 화면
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
        b.mainScroll.visibility = View.VISIBLE

        ScreenTimeout.enforceIfNeeded(this, prefs.auto30)
        refreshTimeout()
        refreshSheetCard()

        // 화면이 꺼질 때 즉시 전송(ACTION_SCREEN_OFF)을 받기 위한 조용한 포그라운드 서비스
        UsageMonitorService.start(this)

        if (!prefs.hasProfile && !profileDialogShowing) showProfileDialog(true)

        refreshUsage()
        handler.removeCallbacks(ticker)
        handler.postDelayed(ticker, 30_000L)
    }

    private fun leaveMain() {
        b.mainScroll.visibility = View.GONE
        b.gate.root.visibility = View.VISIBLE
        handler.removeCallbacks(ticker)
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
                this, "화면 꺼짐 ${ScreenTimeout.format(ms)}로 바꿨어요 · '30초 자동 유지'는 껐어요",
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

    /* ─────────────────────────── 오늘 사용시간 ─────────────────────────── */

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

    /* ─────────────────────────── 시트 전송 ─────────────────────────── */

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
                prefs.kid = kidChip.text.toString()
                prefs.deviceType = dev
                val url = d.etApi.text.toString().trim()
                if (url.isNotEmpty()) prefs.apiUrl = url
                dialog.dismiss()
                refreshSheetCard()
                refreshTimeout()
                refreshUsage()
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
