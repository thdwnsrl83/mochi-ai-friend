package com.songi.timetracker

import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * v2.1 영단어 공부 — 상세 단어 카드 1장을 담고 좌우 스와이프로 이전/다음 단어를 넘기는 컨테이너.
 *
 *  - 가로 방향 드래그만 가로채고 세로 스크롤은 바깥 ScrollView 에 그대로 넘긴다.
 *  - 손가락을 따라 카드가 움직이고, 충분히 밀거나 빠르게 튕기면 onSwipe(direction) 호출.
 *      direction = +1 : 다음 단어 (왼쪽으로 스와이프)
 *      direction = -1 : 이전 단어 (오른쪽으로 스와이프)
 *  - onSwipe 안에서 카드 내용만 새 단어로 바꿔 그리면, 이어서 새 카드가 옆에서 들어오는 애니메이션을 보여 준다.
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

    /** 현재 카드를 움직이던 중이면 제자리로 되돌린다 (단어 목록이 바뀌었을 때) */
    fun resetPosition() {
        if (busy || childCount == 0) return
        val c = getChildAt(0) ?: return
        c.animate().cancel()
        c.translationX = 0f
        c.alpha = 1f
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (childCount == 0) return false
        val c = getChildAt(0)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                dragging = false
                decided = false
                if (!busy) c.animate().cancel()
            }
            MotionEvent.ACTION_MOVE -> {
                if (busy) return false
                val dx = ev.x - downX
                val dy = ev.y - downY
                if (!decided && (abs(dx) > slop || abs(dy) > slop)) {
                    decided = true
                    if (abs(dx) > abs(dy) * 1.2f) {
                        dragging = true
                        startVelocityTracker(ev)
                        try {
                            parent?.requestDisallowInterceptTouchEvent(true)
                        } catch (_: Throwable) {
                        }
                        return true
                    }
                }
                return dragging
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                decided = false
            }
        }
        return false
    }

    private fun startVelocityTracker(ev: MotionEvent) {
        velocity?.recycle()
        velocity = VelocityTracker.obtain()
        try {
            velocity?.addMovement(ev)
        } catch (_: Throwable) {
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (childCount == 0) return false
        val c = getChildAt(0)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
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
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return false
                dragging = false
                decided = false
                try {
                    parent?.requestDisallowInterceptTouchEvent(false)
                } catch (_: Throwable) {
                }
                var vx = 0f
                try {
                    velocity?.addMovement(ev)
                    velocity?.computeCurrentVelocity(1000, maxFlingVp.toFloat())
                    vx = velocity?.xVelocity ?: 0f
                } catch (_: Throwable) {
                }
                velocity?.recycle()
                velocity = null
                val dx = ev.x - downX
                val w = Math.max(1, width).toFloat()
                val far = abs(dx) > w * 0.22f
                val fling = abs(vx) > minFlingVp
                if (canSwipe && !busy && ev.actionMasked == MotionEvent.ACTION_UP && (far || fling) && abs(dx) > slop) {
                    val dir = if (dx < 0f) 1 else -1
                    flingOut(c, dir)
                } else {
                    snapBack(c)
                }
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
