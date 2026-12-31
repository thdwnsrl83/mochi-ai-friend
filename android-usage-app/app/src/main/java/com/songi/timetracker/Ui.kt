package com.songi.timetracker

import android.app.DatePickerDialog
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import java.time.LocalDate
import java.time.ZoneId

/** v2.0 화면 공통 UI 도우미 (프로그램matic 뷰) */
object Ui {

    val KST: ZoneId = ZoneId.of("Asia/Seoul")

    fun todayStr(): String = LocalDate.now(KST).toString()

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()

    fun color(c: Context, res: Int): Int = ContextCompat.getColor(c, res)

    fun cardBg(
        c: Context,
        radiusDp: Int = 18,
        fillRes: Int = R.color.card_bg,
        strokeRes: Int = R.color.card_stroke
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(c, radiusDp).toFloat()
            setColor(color(c, fillRes))
            if (strokeRes != 0) setStroke(dp(c, 1), color(c, strokeRes))
        }
    }

    fun pillBg(c: Context, fillRes: Int, radiusDp: Int = 999, strokeRes: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(c, radiusDp).toFloat()
            setColor(color(c, fillRes))
            if (strokeRes != 0) setStroke(dp(c, 1), color(c, strokeRes))
        }
    }

    /** v2.4: 색 Int 로 직접 만드는 알약 배경 (스케줄 색 #RRGGBB 등) */
    fun pillBgColor(c: Context, fillColor: Int, radiusDp: Int = 999, strokeColor: Int = 0, strokeDp: Int = 1): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(c, radiusDp).toFloat()
            setColor(fillColor)
            if (strokeColor != 0) setStroke(dp(c, strokeDp), strokeColor)
        }
    }

    /** v2.4: 작은 색 점 (스케줄 색 · 달력 표시) */
    fun dotView(c: Context, colorInt: Int, sizeDp: Int): View {
        val s = dp(c, sizeDp)
        return View(c).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(colorInt)
            }
            layoutParams = ViewGroup.LayoutParams(s, s)
        }
    }

    fun text(c: Context, s: CharSequence, sp: Float, colorRes: Int, bold: Boolean = false): TextView {
        return TextView(c).apply {
            text = s
            textSize = sp
            setTextColor(color(c, colorRes))
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }
    }

    /** 작은 둥근 배지 (초록/회색/주황 등) */
    fun badge(c: Context, fillRes: Int, textColorRes: Int): TextView {
        return TextView(c).apply {
            textSize = 11f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(color(c, textColorRes))
            background = pillBg(c, fillRes, 999, 0)
            setPadding(dp(c, 7), dp(c, 2), dp(c, 7), dp(c, 2))
        }
    }

    fun weekdayKo(d: LocalDate): String =
        arrayOf("월", "화", "수", "목", "금", "토", "일")[d.dayOfWeek.value - 1]

    fun parseDate(s: String): LocalDate? = try {
        LocalDate.parse(s.trim())
    } catch (_: Throwable) {
        null
    }

    /** "2026-12-31 (목)" */
    fun dateLabel(date: String): String {
        val d = parseDate(date) ?: return date
        return String.format("%04d-%02d-%02d (%s)", d.year, d.monthValue, d.dayOfMonth, weekdayKo(d))
    }

    /** "12-31(목)" */
    fun shortDate(date: String): String {
        val d = parseDate(date) ?: return date
        return String.format("%02d-%02d(%s)", d.monthValue, d.dayOfMonth, weekdayKo(d))
    }

    fun addDays(date: String, delta: Long): String = try {
        LocalDate.parse(date).plusDays(delta).toString()
    } catch (_: Throwable) {
        date
    }

    fun fmtNum(n: Int): String = String.format(java.util.Locale.KOREA, "%,d", n)

    fun fmtMin(totalMin: Int): String {
        if (totalMin <= 0) return "0분"
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h == 0 -> "${m}분"
            m == 0 -> "${h}시간"
            else -> "${h}시간 ${m}분"
        }
    }

    /** 사용시간 앱별 표기: 1분 미만은 "N초" */
    fun fmtAppMs(ms: Long): String {
        if (ms < 60_000L) return "${Math.max(1, (ms / 1000).toInt())}초"
        return fmtMin(Math.round(ms / 60000.0).toInt())
    }

    fun fmtDateTime(ms: Long): String {
        if (ms <= 0L) return "-"
        return java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.KOREA).format(java.util.Date(ms))
    }

    fun fmtTimeHm(ms: Long): String {
        if (ms <= 0L) return ""
        return java.text.SimpleDateFormat("HH:mm", java.util.Locale.KOREA).format(java.util.Date(ms))
    }
}

/**
 * ◀ YYYY-MM-DD (요일) ▶ 날짜 검색 바 — 모든 메뉴에서 공용.
 * 가운데 날짜를 누르면 달력(DatePickerDialog)으로도 고를 수 있다.
 * @param maxDate 이 날짜보다 미래로는 못 간다 (기본: 오늘)
 */
class DateBarView(
    private val ctx: Context,
    initial: String,
    private val maxDate: String,
    private val onChange: (String) -> Unit
) {
    val root: LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    var date: String = if (initial > maxDate) maxDate else initial
        private set

    private val tvDate: TextView
    private val btnPrev: TextView
    private val btnNext: TextView

    init {
        btnPrev = navBtn("◀") { setDate(Ui.addDays(date, -1), true) }
        btnNext = navBtn("▶") { setDate(Ui.addDays(date, 1), true) }
        tvDate = Ui.text(ctx, "", 16f, R.color.text_primary, true).apply {
            gravity = Gravity.CENTER
            setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 10), Ui.dp(ctx, 4), Ui.dp(ctx, 10))
            setOnClickListener {
                val d = Ui.parseDate(date) ?: return@setOnClickListener
                try {
                    DatePickerDialog(ctx, { _, y, m, dd ->
                        val picked = String.format("%04d-%02d-%02d", y, m + 1, dd)
                        setDate(if (picked > maxDate) maxDate else picked, true)
                    }, d.year, d.monthValue - 1, d.dayOfMonth).show()
                } catch (_: Throwable) {
                }
            }
        }
        root.addView(btnPrev)
        root.addView(
            tvDate,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = Ui.dp(ctx, 6)
                marginEnd = Ui.dp(ctx, 6)
            }
        )
        root.addView(btnNext)
        refresh()
    }

    private fun navBtn(label: String, onClick: () -> Unit): TextView {
        return Ui.text(ctx, label, 15f, R.color.green_700, true).apply {
            gravity = Gravity.CENTER
            setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 9), Ui.dp(ctx, 14), Ui.dp(ctx, 9))
            background = Ui.pillBg(ctx, R.color.green_100, 12, 0)
            setOnClickListener { onClick() }
        }
    }

    fun setDate(d: String, notify: Boolean) {
        var dd = d
        if (Ui.parseDate(dd) == null) return
        if (dd > maxDate) dd = maxDate
        val changed = dd != date
        date = dd
        refresh()
        if (notify && changed) onChange(date)
    }

    private fun refresh() {
        tvDate.text = Ui.dateLabel(date)
        val canNext = date < maxDate
        btnNext.isEnabled = canNext
        btnNext.alpha = if (canNext) 1f else 0.3f
    }
}

/** 알약 모양 단일 선택 버튼 묶음 (이름 · 기기 · 화면 꺼짐 시간 · 필터 등) */
class PillGroup(
    private val ctx: Context,
    private val labels: List<String>,
    private val values: List<String>,
    initial: String?,
    private val onSelect: ((String) -> Unit)? = null
) {
    val root: LinearLayout = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }

    var selected: String? = initial
        private set

    private val pills = ArrayList<Pair<TextView, String>>()

    init {
        labels.forEachIndexed { i, lab ->
            val v = values[i]
            val tv = Ui.text(ctx, lab, 15f, R.color.green_700, true).apply {
                gravity = Gravity.CENTER
                setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 10), Ui.dp(ctx, 6), Ui.dp(ctx, 10))
                setOnClickListener { select(v) }
            }
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.marginEnd = Ui.dp(ctx, 6)
            root.addView(tv, lp)
            pills.add(tv to v)
        }
        paint()
    }

    fun select(v: String) {
        selected = v
        paint()
        onSelect?.invoke(v)
    }

    /** v2.2: 콜백 없이 선택만 바꿔 그린다 (화면을 첫 상태로 되돌릴 때) */
    fun setSelected(v: String) {
        if (values.indexOf(v) < 0) return
        selected = v
        paint()
    }

    private fun paint() {
        for ((tv, v) in pills) {
            val on = v == selected
            tv.background = Ui.pillBg(
                ctx,
                if (on) R.color.green_600 else R.color.white,
                12,
                if (on) 0 else R.color.green_200
            )
            tv.setTextColor(Ui.color(ctx, if (on) R.color.white else R.color.green_700))
        }
    }
}

/** 작은 알약 버튼 (텍스트만) */
fun pillButton(ctx: Context, label: String, fillRes: Int, textRes: Int, onClick: () -> Unit): TextView {
    return Ui.text(ctx, label, 13f, textRes, true).apply {
        gravity = Gravity.CENTER
        setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 9), Ui.dp(ctx, 12), Ui.dp(ctx, 9))
        background = Ui.pillBg(ctx, fillRes, 12, 0)
        setOnClickListener { onClick() }
    }
}
