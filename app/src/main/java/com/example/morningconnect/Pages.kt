package com.example.morningconnect

import android.app.Activity
import android.os.Bundle
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.children
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentContainerView
import kotlin.math.abs

/** 뉴스·오늘의 룩 화면을 띄운 곳: 홈(옆 화면으로 끼워 둠) 또는 따로 띄운 화면 (NewsActivity · LookActivity) */
interface PageHost {
    fun closePage()
}

// 옆 화면 조각의 뿌리 뷰: 바탕(창 배경과 같은 색)을 깔고 상태바·내비게이션바만큼 여백
fun View.pageSetup() {
    if (background == null) setBackgroundColor(context.getColor(R.color.bg))
    padForBars()
}

// 화면 조각 하나만 띄우는 화면 (홈이 아닌 곳에서 뉴스·오늘의 룩을 열 때)
fun AppCompatActivity.hostPage(savedInstanceState: Bundle?, id: Int, make: () -> Fragment) {
    edgeToEdge()
    setContentView(FragmentContainerView(this).apply { this.id = id })
    if (savedInstanceState == null) supportFragmentManager.beginTransaction().add(id, make()).commitNow()
}

/**
 * 손가락으로 옆으로 밀기 (Activity.dispatchTouchEvent 에서 부름).
 * 가로로 START_DP 넘게 밀면 미는 중으로 보고 손가락 아래 뷰의 누름은 취소, 그때부터 민 거리를 onDrag 로 계속 알림.
 * 손을 떼면 onRelease(가로 속도 px/s). 가로로 스크롤되는 뷰(탭 줄 · 좌석 배치도 등) 위에서 시작하면,
 * 그 뷰가 미는 쪽으로 더 스크롤될 수 있는 동안은 그 뷰에 맡기고, 끝에 닿아 있으면 옆 화면으로 넘김.
 */
class SideDrag(
    private val activity: Activity,
    private val onDrag: (dx: Float) -> Unit,
    private val onRelease: (velocityX: Float) -> Unit,
) {
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var off = true
    private var tracker: VelocityTracker? = null

    /** true 면 이 이벤트는 밀기에 씀 (아래 뷰에 보내지 않음) */
    fun handle(ev: MotionEvent, enabled: Boolean, sendBelow: (MotionEvent) -> Unit): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = ev.rawX; downY = ev.rawY; dragging = false
            off = !enabled
            tracker?.recycle(); tracker = VelocityTracker.obtain()
        }
        tracker?.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downX
                // 손가락이 오른쪽으로 가면 아래 뷰는 앞(왼쪽)으로 스크롤됨: 그쪽으로 더 갈 수 있으면 그 뷰에 맡김
                if (!dragging && !off && abs(dx) > START_DP.dp && abs(dx) > 2 * abs(ev.rawY - downY)
                    && activity.window.decorView.scrollsSideways(downX, downY, if (dx > 0) -1 else 1)) off = true
                if (!dragging && !off && abs(dx) > START_DP.dp && abs(dx) > 2 * abs(ev.rawY - downY)) {
                    dragging = true
                    downX = ev.rawX  // 여기서부터 손가락과 같은 거리만큼 움직임 (처음 튀지 않게)
                    MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }.also { sendBelow(it); it.recycle() }
                }
                if (dragging) onDrag(ev.rawX - downX)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                val v = tracker?.run { computeCurrentVelocity(1000); xVelocity }?.takeIf { it.isFinite() } ?: 0f
                onRelease(if (ev.actionMasked == MotionEvent.ACTION_UP) v else 0f)
            }
        }
        return dragging
    }

    // (x, y) 아래에 direction 쪽으로 더 스크롤될 수 있는 뷰가 있는지 (1 = 오른쪽 내용 보기, -1 = 왼쪽)
    private fun View.scrollsSideways(x: Float, y: Float, direction: Int): Boolean {
        if (!isShown) return false
        val at = IntArray(2).also(::getLocationOnScreen)
        if (x < at[0] || x > at[0] + width || y < at[1] || y > at[1] + height) return false
        return canScrollHorizontally(direction) || (this is ViewGroup && children.any { it.scrollsSideways(x, y, direction) })
    }

    companion object {
        const val START_DP = 16  // 이만큼 옆으로 밀면 미는 중 (누르기·세로 스크롤과 구분)
    }
}
