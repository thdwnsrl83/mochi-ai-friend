package com.songi.parentapp

/**
 * v1.7 — 줄바꿈(Flow) 레이아웃 순수 계산 로직.
 *  - Android 의존 없음 → 단위 테스트 대상.
 *  - FlowLayout 이 줄 나누기·전체 높이 계산에 그대로 쓴다.
 *
 * 칩 배지 줄이 화면 폭을 넘으면 오른쪽이 잘리거나(가로 스크롤) 글자가 두 줄로 찌그러지던 문제를 막기 위해,
 * 각 항목은 '자연 크기'(줄바꿈 없음)로 재고, 남은 폭을 넘으면 통째로 다음 줄로 내린다.
 */
object FlowLogic {

    /**
     * 항목 폭 목록을 maxWidth 안에서 줄 단위로 나눈다.
     *  - 앞 항목부터 차례로 채운다. 다음 항목까지 넣으면 (남은 폭)을 넘으면 새 줄로 내린다.
     *  - 항목 하나가 한 줄 폭보다 넓어도 빈 줄을 만들지 않고 그 항목 하나로 한 줄을 만든다.
     *  - 폭이 0 이하인 항목은 0 으로 본다.
     * @param widths 항목별 폭(px)
     * @param maxWidth 한 줄에 들어갈 수 있는 폭(px)
     * @param gap 같은 줄의 이웃 항목 사이 간격(px)
     * @return 줄마다 항목 인덱스 목록 (빈 목록이면 항목 없음)
     */
    fun arrangeLines(widths: List<Int>, maxWidth: Int, gap: Int): List<List<Int>> {
        val lines = ArrayList<List<Int>>()
        var cur = ArrayList<Int>()
        var used = 0
        val g = Math.max(0, gap)
        val limit = if (maxWidth < 0) 0 else maxWidth
        for (i in widths.indices) {
            val w = if (widths[i] > 0) widths[i] else 0
            val add = if (cur.isEmpty()) w else g + w
            if (cur.isNotEmpty() && used.toLong() + add.toLong() > limit.toLong()) {
                lines.add(cur)
                cur = ArrayList()
                used = 0
            }
            cur.add(i)
            used += if (cur.size == 1) w else g + w
        }
        if (cur.isNotEmpty()) lines.add(cur)
        return lines
    }

    /** 한 줄에 들어가는 폭 — 항목 폭 합 + (항목 수 - 1) × gap. 빈 줄이면 0. */
    fun lineWidth(widths: List<Int>, line: List<Int>, gap: Int): Int {
        if (line.isEmpty()) return 0
        var w = 0
        for (idx in line) w += if (idx in widths.indices && widths[idx] > 0) widths[idx] else 0
        return w + Math.max(0, gap) * (line.size - 1)
    }

    /** 줄별 콘텐츠 높이(그 줄에서 가장 큰 항목 높이) — 항목 높이가 0 이하면 0 으로 본다. */
    fun lineHeights(heights: List<Int>, lines: List<List<Int>>): List<Int> =
        lines.map { line ->
            var h = 0
            for (idx in line) if (idx in heights.indices && heights[idx] > h) h = heights[idx]
            if (h < 0) 0 else h
        }

    /** 전체 높이 = 줄 높이 합 + 줄 사이 간격 × (줄 수 - 1). 줄이 없으면 0. */
    fun totalHeight(lineHeights: List<Int>, vGap: Int): Int {
        if (lineHeights.isEmpty()) return 0
        var t = 0
        for (h in lineHeights) t += if (h > 0) h else 0
        return t + Math.max(0, vGap) * (lineHeights.size - 1)
    }

    /** 가장 넓은 줄의 폭. 줄이 없으면 0. */
    fun maxLineWidth(widths: List<Int>, lines: List<List<Int>>, gap: Int): Int {
        var m = 0
        for (line in lines) {
            val w = lineWidth(widths, line, gap)
            if (w > m) m = w
        }
        return m
    }
}
