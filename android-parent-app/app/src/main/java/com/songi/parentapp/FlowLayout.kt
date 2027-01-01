package com.songi.parentapp

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup

/**
 * v1.7 — 칩 배지용 줄바꿈 레이아웃 (Flow layout).
 *
 *  - 자식을 **자연 크기**로 잰다(폭 제한 없음 = `MeasureSpec.UNSPECIFIED`) → 좁은 화면에서도 배지 안 글자가
 *    두 줄로 찌그러지지 않는다.
 *  - 한 줄에 다 안 들어가면 **통째로 다음 줄**로 내려간다 → 화면 오른쪽 밖으로 잘리지 않는다.
 *  - 각 줄 안에서는 세로 가운데 정렬.
 *  - `hGap`(같은 줄 이웃 사이) · `vGap`(줄 사이) 간격(px)을 직접 준다 — 자식 margin 은 쓰지 않는다.
 */
class FlowLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ViewGroup(context, attrs) {

    /** 같은 줄의 이웃 항목 사이 간격(px) */
    var hGap: Int = 0
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    /** 줄과 줄 사이 간격(px) */
    var vGap: Int = 0
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    /** 마지막 onMeasure 에서 계산한 줄 구성 (onLayout 에서 그대로 사용) */
    private val lineViews = ArrayList<ArrayList<View>>()
    private val lineHeightsPx = ArrayList<Int>()

    fun lineCount(): Int = lineViews.size

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val padH = paddingLeft + paddingRight
        val padV = paddingTop + paddingBottom

        // UNSPECIFIED(스크롤 안 등)면 폭 제한 없음으로 본다 — 한 줄로 전부 놓는다.
        val avail: Int = when (widthMode) {
            MeasureSpec.UNSPECIFIED -> UNBOUNDED
            else -> Math.max(0, widthSize - padH)
        }

        val vis = ArrayList<View>()
        val widths = ArrayList<Int>()
        val heights = ArrayList<Int>()
        val unspec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == View.GONE) continue
            c.measure(unspec, unspec)
            var w = c.measuredWidth
            // 항목 하나가 한 줄 폭보다 넓으면 그 줄 폭 안으로 다시 잰다(그래도 다음 줄을 침범하지 않게).
            if (widthMode != MeasureSpec.UNSPECIFIED && avail > 0 && w > avail) {
                c.measure(MeasureSpec.makeMeasureSpec(avail, MeasureSpec.AT_MOST), unspec)
                w = c.measuredWidth
            }
            vis.add(c)
            widths.add(w)
            heights.add(c.measuredHeight)
        }

        val lines = FlowLogic.arrangeLines(widths, avail, hGap)
        val lh = FlowLogic.lineHeights(heights, lines)

        lineViews.clear()
        lineHeightsPx.clear()
        for (line in lines) {
            val lv = ArrayList<View>()
            for (idx in line) lv.add(vis[idx])
            lineViews.add(lv)
        }
        lineHeightsPx.addAll(lh)

        val contentW = FlowLogic.maxLineWidth(widths, lines, hGap)
        val contentH = FlowLogic.totalHeight(lh, vGap)
        val desiredW = padH + if (contentW < avail) contentW else avail
        val desiredH = padV + contentH

        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec)
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var y = paddingTop
        for (li in 0 until lineViews.size) {
            val line = lineViews[li]
            val lineH = if (li < lineHeightsPx.size) lineHeightsPx[li] else 0
            var x = paddingLeft
            for (v in line) {
                val cw = v.measuredWidth
                val ch = v.measuredHeight
                val top = y + Math.max(0, (lineH - ch) / 2)   // 줄 안 세로 가운데
                v.layout(x, top, x + cw, top + ch)
                x += cw + hGap
            }
            y += lineH + vGap
        }
    }

    override fun generateDefaultLayoutParams(): ViewGroup.LayoutParams =
        ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    override fun generateLayoutParams(attrs: AttributeSet?): ViewGroup.LayoutParams =
        ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    override fun checkLayoutParams(p: ViewGroup.LayoutParams?): Boolean = p != null

    companion object {
        private const val UNBOUNDED = 1 shl 28
    }
}
