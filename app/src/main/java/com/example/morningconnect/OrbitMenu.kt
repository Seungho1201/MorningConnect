package com.example.morningconnect

import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.constraintlayout.widget.ConstraintLayout
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 연결 전 '곧 내려요' 둘레: 자리를 넘기려는 같은 칸 사람의 프로필을 원 위에 띄운다 (가운데 버튼 [R.id.center] 기준).
 * 손가락으로 원을 따라 돌릴 수 있고, 놓으면 관성으로 조금 더 돌다가 가장 가까운 자리(60° 간격)에 멈춘다.
 */
class OrbitMenu(context: Context, attrs: AttributeSet? = null) : ConstraintLayout(context, attrs) {
    private val slotCount = 6                 // 원 위 자리 수 (프로필은 최대 이만큼)
    private val radius = 156.dp               // 가운데 버튼 중심에서 프로필 중심까지

    // 전체 회전 각도 (시계 방향, 도)
    var offset = 0f
        private set

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastAngle = 0f
    private var lastTime = 0L
    private var velocity = 0f   // 도/초
    private var dragging = false
    private var anim: ValueAnimator? = null

    // 원 위에 띄우는 뷰 (자리를 넘기려는 사람). 메뉴를 돌리면 같이 돎.
    // 목록에서 빠진 뷰는 부르는 쪽이 지움 (사라지는 애니메이션이 끝난 뒤)
    private var badges: List<View> = emptyList()

    fun setBadges(views: List<View>) {
        badges = views.take(slotCount)
        badges.filter { it.parent == null }.forEach { v ->
            addView(v, (v.layoutParams as LayoutParams).apply { circleConstraint = R.id.center; circleRadius = radius })
        }
        apply()
    }

    private val step get() = 360f / slotCount

    private fun apply() {
        badges.forEachIndexed { i, v ->
            val lp = v.layoutParams as LayoutParams
            lp.circleAngle = Math.floorMod((step / 2 + i * step + offset).roundToInt(), 360).toFloat()
            v.layoutParams = lp
        }
    }

    // 가운데를 기준으로 한 터치 각도 (맨 위 0°, 시계 방향)
    private fun angleOf(x: Float, y: Float) =
        Math.toDegrees(atan2((x - width / 2f).toDouble(), -(y - height / 2f).toDouble())).toFloat()

    private fun onRing(x: Float, y: Float): Boolean {
        val r = hypot(x - width / 2f, y - height / 2f)
        return r > 84.dp   // 가운데 '곧 내려요' 버튼 위에서는 돌리지 않음
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x; downY = ev.y
                lastAngle = angleOf(ev.x, ev.y); lastTime = ev.eventTime
                velocity = 0f
                dragging = false
                anim?.cancel()
            }
            MotionEvent.ACTION_MOVE -> if (!dragging && onRing(downX, downY) &&
                hypot(ev.x - downX, ev.y - downY) > slop
            ) {
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                lastAngle = angleOf(ev.x, ev.y); lastTime = ev.eventTime
            }
        }
        return dragging
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> return onRing(ev.x, ev.y).also {
                downX = ev.x; downY = ev.y; lastAngle = angleOf(ev.x, ev.y); lastTime = ev.eventTime
                anim?.cancel()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && hypot(ev.x - downX, ev.y - downY) > slop) dragging = true
                if (!dragging) return true
                val a = angleOf(ev.x, ev.y)
                var delta = a - lastAngle
                if (delta > 180) delta -= 360
                if (delta < -180) delta += 360
                val dt = (ev.eventTime - lastTime).coerceAtLeast(1)
                velocity = 0.6f * velocity + 0.4f * (delta * 1000f / dt)
                offset += delta
                lastAngle = a; lastTime = ev.eventTime
                apply()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) settle() else if (ev.actionMasked == MotionEvent.ACTION_UP) performClick()
                dragging = false
            }
        }
        return true
    }

    override fun performClick() = super.performClick()

    // 관성 + 가장 가까운 자리로 맞춤. 손을 뗄 때 돌던 속도를 이어받아 스프링으로 (애플 initialSpringVelocity)
    private fun settle() {
        val target = Math.round((offset + velocity * 0.25f) / step) * step
        val distance = target - offset
        val v = if (abs(distance) < 0.01f) 0f else velocity / distance  // 전체 거리를 1로 본 초당 속도
        anim = ValueAnimator.ofFloat(offset, target).spring(Spring.SNAPPY, velocity = v).apply {
            addUpdateListener { offset = it.animatedValue as Float; apply() }
            start()
        }
    }

    // 버튼 한 칸씩 돌리기 (화면 읽기 등 드래그가 어려운 경우)
    fun rotateBy(slots: Int) {
        anim?.cancel()
        val target = Math.round(offset / step) * step + slots * step
        anim = ValueAnimator.ofFloat(offset, target).spring(Spring.SNAPPY).apply {
            addUpdateListener { offset = it.animatedValue as Float; apply() }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        anim?.cancel()
        super.onDetachedFromWindow()
    }
}
