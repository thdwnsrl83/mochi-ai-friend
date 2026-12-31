package com.songi.parentapp

import android.app.DatePickerDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

/** 「우리집 부모님」 공통 UI 도우미 (프로그램matic 뷰 · 패밀리 룩: 연그린·화이트 카드·큰 라운드 버튼) */
object Ui {

    fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()

    fun dpf(c: Context, v: Float): Float = v * c.resources.displayMetrics.density

    fun color(c: Context, res: Int): Int = ContextCompat.getColor(c, res)

    fun cardBg(
        c: Context,
        radiusDp: Int = 18,
        fillRes: Int = R.color.card_bg,
        strokeRes: Int = R.color.card_stroke
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(c, radiusDp).toFloat()
        setColor(color(c, fillRes))
        if (strokeRes != 0) setStroke(dp(c, 1), color(c, strokeRes))
    }

    fun pillBg(c: Context, fillRes: Int, radiusDp: Int = 999, strokeRes: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(c, radiusDp).toFloat()
            setColor(color(c, fillRes))
            if (strokeRes != 0) setStroke(dp(c, 1), color(c, strokeRes))
        }

    fun solidBg(colorInt: Int, radiusDp: Int = 999): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp.toFloat()
        setColor(colorInt)
    }

    fun text(c: Context, s: CharSequence, sp: Float, colorRes: Int, bold: Boolean = false): TextView =
        TextView(c).apply {
            text = s
            textSize = sp
            setTextColor(color(c, colorRes))
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    fun textColor(c: Context, s: CharSequence, sp: Float, colorInt: Int, bold: Boolean = false): TextView =
        TextView(c).apply {
            text = s
            textSize = sp
            setTextColor(colorInt)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    /** 큰 라운드 버튼 (초록 채움 / 흰 바탕 초록 테두리 / 회색) */
    fun button(
        c: Context,
        label: String,
        sp: Float = 14.5f,
        fillRes: Int = R.color.green_600,
        textRes: Int = R.color.white,
        strokeRes: Int = 0,
        radiusDp: Int = 12,
        padH: Int = 14,
        padV: Int = 10,
        onClick: (() -> Unit)? = null
    ): TextView = text(c, label, sp, textRes, true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(c, padH), dp(c, padV), dp(c, padH), dp(c, padV))
        background = pillBg(c, fillRes, radiusDp, strokeRes)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        if (onClick != null) setOnClickListener { onClick() }
    }

    /** 작은 둥근 배지 */
    fun badge(c: Context, fillRes: Int, textColorRes: Int, sp: Float = 11.5f): TextView = text(c, "", sp, textColorRes, true).apply {
        gravity = Gravity.CENTER
        background = pillBg(c, fillRes, 999, 0)
        setPadding(dp(c, 8), dp(c, 3), dp(c, 8), dp(c, 3))
        maxLines = 1
    }

    val KST: java.time.ZoneId = K.KST

    fun todayStr(): String = todayKst(System.currentTimeMillis())

    fun addDays(date: String, delta: Long): String = plusDays(date, delta)

    fun weekdayKo(d: java.time.LocalDate): String =
        arrayOf("월", "화", "수", "목", "금", "토", "일")[d.dayOfWeek.value - 1]

    /** "2026-12-31 (목)" */
    fun dateLabel(date: String): String {
        val d = try {
            java.time.LocalDate.parse(date.trim())
        } catch (_: Throwable) {
            return date
        }
        return String.format(java.util.Locale.KOREA, "%04d-%02d-%02d (%s)", d.year, d.monthValue, d.dayOfMonth, weekdayKo(d))
    }

    /** 알약 모양의 동그란 색 점 (칩 색상 배지용) */
    fun dotView(c: Context, colorHex: Int, sizeDp: Int = 10): View = View(c).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(colorHex)
        }
        layoutParams = LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp))
    }

    const val CHIP_BLACK = 0xFF111827.toInt()
    const val CHIP_WHITE = 0xFFFFFFFF.toInt()
    const val CHIP_BLUE = 0xFF3B82F6.toInt()
    const val CHIP_RED = 0xFFEF4444.toInt()
    const val CHIP_GREEN = 0xFF16A34A.toInt()

    fun chipColor(value: Int): Int = when (value) {
        100 -> CHIP_BLACK
        200 -> CHIP_WHITE
        300 -> CHIP_BLUE
        400 -> CHIP_RED
        else -> CHIP_GREEN
    }

    /** 원형으로 잘라낸 캐리커처 비트맵 */
    fun circleBitmap(c: Context, resId: Int): Bitmap? {
        if (resId == 0) return null
        return try {
            val src = BitmapFactory.decodeResource(c.resources, resId)
            val size = Math.min(src.width, src.height)
            val scaled = Bitmap.createScaledBitmap(src, size, size, true)
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = BitmapShader(scaled, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
            out
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * ◀ YYYY-MM-DD (요일) ▶ 날짜 검색 바 — 가운데 날짜를 누르면 달력(DatePickerDialog).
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
    private val btnNext: TextView

    init {
        val btnPrev = navBtn("◀") { setDate(Ui.addDays(date, -1), true) }
        btnNext = navBtn("▶") { setDate(Ui.addDays(date, 1), true) }
        tvDate = Ui.text(ctx, "", 16f, R.color.text_primary, true).apply {
            gravity = Gravity.CENTER
            setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 10), Ui.dp(ctx, 4), Ui.dp(ctx, 10))
            setOnClickListener {
                val d = try {
                    java.time.LocalDate.parse(date)
                } catch (_: Throwable) {
                    null
                } ?: return@setOnClickListener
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

    private fun navBtn(label: String, onClick: () -> Unit): TextView =
        Ui.text(ctx, label, 15f, R.color.green_700, true).apply {
            gravity = Gravity.CENTER
            setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 9), Ui.dp(ctx, 14), Ui.dp(ctx, 9))
            background = Ui.pillBg(ctx, R.color.green_100, 12, 0)
            setOnClickListener { onClick() }
        }

    fun setDate(d: String, notify: Boolean) {
        var dd = d
        if (!validDateStr(dd)) return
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

/**
 * 가로 스크롤 알약 필터 (전체 / 아이별 / PC별 / 분류 선택 등).
 *  - 선택된 알약: 초록 채움 + 흰 글씨 · 나머지: 흰 바탕 + 초록 글씨 + 연초록 테두리
 */
class PillStrip(
    private val ctx: Context,
    private val labels: List<String>,
    private val values: List<String>,
    initial: String?,
    private val small: Boolean = false,
    private val onSelect: ((String) -> Unit)? = null
) {
    val root: HorizontalScrollView = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
    }
    private val row: LinearLayout = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private val pills = ArrayList<Pair<TextView, String>>()

    var selected: String? = initial
        private set

    init {
        root.addView(row)
        labels.forEachIndexed { i, lab ->
            val v = values[i]
            val tv = Ui.text(ctx, lab, if (small) 13f else 14.5f, R.color.green_700, true).apply {
                gravity = Gravity.CENTER
                val h = if (small) 10 else 12
                val vv = if (small) 6 else 8
                setPadding(Ui.dp(ctx, h), Ui.dp(ctx, vv), Ui.dp(ctx, h), Ui.dp(ctx, vv))
                setOnClickListener { select(v) }
            }
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.marginEnd = Ui.dp(ctx, 6)
            lp.topMargin = Ui.dp(ctx, 3)
            lp.bottomMargin = Ui.dp(ctx, 3)
            row.addView(tv, lp)
            pills.add(tv to v)
        }
        paint()
    }

    fun select(v: String) {
        if (values.indexOf(v) < 0) return
        selected = v
        paint()
        onSelect?.invoke(v)
    }

    /** 콜백 없이 선택만 바꿔 그린다 */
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
                999,
                if (on) 0 else R.color.green_200
            )
            tv.setTextColor(Ui.color(ctx, if (on) R.color.white else R.color.green_700))
        }
    }
}

/** 세그먼트 탭 — 회색 트랙 안에 균등 분할, 선택된 칸은 초록 채움 + 흰 글씨 */
class SegTabs(
    private val ctx: Context,
    private val labels: List<String>,
    private val values: List<String>,
    initial: String?,
    private val onSelect: ((String) -> Unit)? = null
) {
    val root: LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        background = Ui.pillBg(ctx, R.color.seg_track, 12, 0)
        setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 4), Ui.dp(ctx, 4), Ui.dp(ctx, 4))
    }
    private val cells = ArrayList<Pair<TextView, String>>()

    var selected: String? = initial
        private set

    init {
        labels.forEachIndexed { i, lab ->
            val v = values[i]
            val tv = Ui.text(ctx, lab, 14.5f, R.color.text_secondary, true).apply {
                gravity = Gravity.CENTER
                setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 9), Ui.dp(ctx, 6), Ui.dp(ctx, 9))
                setOnClickListener { select(v) }
            }
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            lp.marginStart = if (i == 0) 0 else Ui.dp(ctx, 3)
            lp.marginEnd = if (i == labels.size - 1) 0 else Ui.dp(ctx, 3)
            root.addView(tv, lp)
            cells.add(tv to v)
        }
        paint()
    }

    fun select(v: String) {
        if (values.indexOf(v) < 0) return
        selected = v
        paint()
        onSelect?.invoke(v)
    }

    fun setSelected(v: String) {
        if (values.indexOf(v) < 0) return
        selected = v
        paint()
    }

    private fun paint() {
        for ((tv, v) in cells) {
            val on = v == selected
            tv.background = if (on) Ui.pillBg(ctx, R.color.green_600, 9, 0) else null
            tv.setTextColor(Ui.color(ctx, if (on) R.color.white else R.color.text_secondary))
        }
    }
}
