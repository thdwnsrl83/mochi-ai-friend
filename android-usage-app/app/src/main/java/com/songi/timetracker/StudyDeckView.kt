package com.songi.timetracker

import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.sign

/**
 * v2.2 영단어 공부 — 상세 단어 카드 1장을 담고 좌우 스와이프로 이전/다음 단어를 넘기는 컨테이너.
 *
 *  v2.1 에서는 onInterceptTouchEvent 에서만 dragging 을 켜서, 카드 안의 글자(터치를 소비하지 않는 TextView)를
 *  누른 채 밀면 onInterceptTouchEvent 가 MOVE 를 받지 못해(자식이 DOWN 을 먹지 않으면 ViewGroup 이
 *  onInterceptTouchEvent 를 건너뛰고 onTouchEvent 로 보냄) 실기기에서 스와이프가 전혀 동작하지 않았다.
 *  → v2.2: onInterceptTouchEvent 와 onTouchEvent 가 같은 판정 함수(decide)를 쓰도록 통일했다.
 *
 *  - 가로 드래그(|dx| > touchSlop && |dx| > |dy| * 1.1)만 가로채고, 그 순간 parent.requestDisallowInterceptTouchEvent(true)
 *    로 바깥 ScrollView 가 터치를 가져가지 못하게 한다. 세로 스크롤은 바깥 ScrollView 에 그대로 넘긴다.
 *  - 손가락을 따라 카드가 실제로 옆으로 밀리고(translationX), 빠른 플릭(VelocityTracker) 또는 폭의 15% 이상
 *    드래그면 onSwipe(direction) 호출.
 *      direction = +1 : 다음 단어 (왼쪽으로 스와이프)
 *      direction = -1 : 이전 단어 (오른쪽으로 스와이프)
 *  - 카드 안의 🔊 발음 듣기 버튼 등 자식 뷰의 탭 클릭은 그대로 동작한다(가로로 끌지 않으면 가로채지 않음).
 */
class StudyDeckView(context: Context) : FrameLayout(context) {

    var onSwipe: ((Int) -> Unit)? = null
    var canSwipe: Boolean = true

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val minFlingVp = ViewConfiguration.get(context).scaledMinimumFlingVelocity * 2
    private val maxFlingVp = ViewConfiguration.get(context).scaledMaximumFlingVelocity

    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var decided = false
    private var busy = false
    private var velocity: VelocityTracker? = null

    init {
        clipChildren = false
    }

    val cardView: View
        get() {
            if (childCount == 0) {
                val c = FrameLayout(context)
                addView(c, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
            return getChildAt(0)
        }

    /** 자식 뷰가 가로채기 금지를 요청해도 스와이프 판정은 계속되게 한다 */
    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        try {
            super.requestDisallowInterceptTouchEvent(false)
        } catch (_: Throwable) {
        }
    }

    /** 현재 카드를 움직이던 중이면 제자리로 되돌린다 (단어 목록이 바뀌었을 때) */
    fun resetPosition() {
        if (busy || childCount == 0) return
        val c = getChildAt(0) ?: return
        c.animate().cancel()
        c.translationX = 0f
        c.alpha = 1f
    }

    /* ── 제스처 판정 공통 함수 ── */

    private fun beginGesture(ev: MotionEvent) {
        downX = ev.x
        downY = ev.y
        decided = false
        dragging = false
        velocity?.recycle()
        velocity = VelocityTracker.obtain()
        try {
            velocity?.addMovement(ev)
        } catch (_: Throwable) {
        }
        if (!busy && childCount > 0) {
            val c = getChildAt(0)
            c.animate().cancel()
            if (c.translationX != 0f || c.alpha != 1f) {
                c.translationX = 0f
                c.alpha = 1f
            }
        }
    }

    /**
     * 이 MOVE 가 가로 드래그인지 판정한다.
     * @return true = 가로 드래그 확정(dragging) · false = 아직 미정 또는 세로 이동
     */
    private fun decide(ev: MotionEvent): Boolean {
        if (busy) return false
        if (decided) return dragging
        val dx = ev.x - downX
        val dy = ev.y - downY
        if (abs(dx) <= slop && abs(dy) <= slop) return false
        decided = true
        if (abs(dx) > slop && abs(dx) > abs(dy) * 1.1f) {
            dragging = true
            try {
                parent?.requestDisallowInterceptTouchEvent(true)
            } catch (_: Throwable) {
            }
            return true
        }
        dragging = false
        return false
    }

    private fun endGesture() {
        dragging = false
        decided = false
        try {
            parent?.requestDisallowInterceptTouchEvent(false)
        } catch (_: Throwable) {
        }
    }

    private fun recycleVelocity() {
        try {
            velocity?.recycle()
        } catch (_: Throwable) {
        }
        velocity = null
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (childCount == 0) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 자식(발음 버튼 등)이 DOWN 을 받도록 여기서는 가로채지 않는다
                beginGesture(ev)
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (busy) return false
                return decide(ev)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) endGesture()
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (childCount == 0) return false
        val c = getChildAt(0)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 자식이 DOWN 을 소비하지 않은 영역(카드 글자·여백)을 누른 경우 여기로 들어온다
                beginGesture(ev)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (busy) return true
                if (!dragging) {
                    if (!decide(ev)) {
                        // 세로 이동으로 확정되면 바깥 ScrollView 가 스크롤을 가져가게 넘긴다
                        return !decided
                    }
                }
                try {
                    velocity?.addMovement(ev)
                } catch (_: Throwable) {
                }
                val dx = ev.x - downX
                val w = Math.max(1, width).toFloat()
                c.translationX = dx * 0.95f
                c.alpha = (1f - Math.min(0.45f, abs(dx) / w * 0.6f)).coerceAtLeast(0.55f)
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging) {
                    endGesture()
                    recycleVelocity()
                    return true
                }
                var vx = 0f
                try {
                    velocity?.addMovement(ev)
                    velocity?.computeCurrentVelocity(1000, maxFlingVp.toFloat())
                    vx = velocity?.xVelocity ?: 0f
                } catch (_: Throwable) {
                }
                val dx = ev.x - downX
                val w = Math.max(1, width).toFloat()
                val far = abs(dx) > w * 0.15f          // 폭의 15% 이상 밀었으면 넘김
                val fling = abs(vx) > minFlingVp && sign(vx) == sign(dx) && dx != 0f
                endGesture()
                recycleVelocity()
                if (canSwipe && !busy && (far || fling) && abs(dx) > slop) {
                    val dir = if (dx < 0f) 1 else -1
                    flingOut(c, dir)
                } else {
                    snapBack(c)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                val wasDragging = dragging
                endGesture()
                recycleVelocity()
                if (wasDragging && !busy) snapBack(c)
                return true
            }
        }
        return true
    }

    private fun snapBack(c: View) {
        c.animate().translationX(0f).alpha(1f).setDuration(150).start()
    }

    private fun flingOut(c: View, dir: Int) {
        if (busy) return
        busy = true
        val w = Math.max(1, width).toFloat()
        val outX = if (dir > 0) -w else w
        c.animate()
            .translationX(outX)
            .alpha(0.2f)
            .setDuration(140)
            .withEndAction {
                // 새 단어로 내용 교체 (onSwipe 안에서 카드 내용만 다시 그린다)
                try {
                    onSwipe?.invoke(dir)
                } catch (_: Throwable) {
                }
                // 새 카드는 반대쪽에서 살짝 들어와 제자리에 앉는다
                val startX = if (dir > 0) w * 0.32f else -w * 0.32f
                c.translationX = startX
                c.alpha = 0.35f
                c.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(165)
                    .withEndAction { busy = false }
                    .start()
            }
            .start()
    }
}
