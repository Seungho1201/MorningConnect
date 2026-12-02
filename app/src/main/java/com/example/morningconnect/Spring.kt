package com.example.morningconnect

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.view.ViewPropertyAnimator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

// 앱의 모든 움직임 = 애플 스프링 (UIView.animate(springDuration:bounce:initialSpringVelocity:)).
// 길이는 애플 기본 0.5초, 튕김은 SwiftUI 프리셋: SMOOTH(.smooth, 안 튕김) · SNAPPY(.snappy) · BOUNCY(.bouncy)
object Spring {
    const val MS = 500L
    const val SMOOTH = 0f
    const val SNAPPY = 0.15f
    const val BOUNCY = 0.3f
}

// SwiftUI Spring(duration:bounce:) 공식: 고유 진동 주기 = durationMs, 감쇠비 = 1 - bounce (0 ≤ bounce < 1).
// 0 → 1 로 가며 bounce 만큼 넘쳤다 돌아와 멈춤. velocity = 애플 initialSpringVelocity
// (처음 속도, 전체 거리를 1로 본 초당 비율: 손가락을 놓을 때의 속도를 이어받음)
class SpringInterpolator(durationMs: Long, bounce: Float, velocity: Float = 0f) : TimeInterpolator {
    private val w = 2 * PI / (durationMs / 1000.0)
    private val z = 1.0 - bounce.coerceIn(0f, 0.99f)
    private val wd = w * sqrt(1 - z * z)  // 안 튕기면(z = 1) 0
    private val b = if (z < 1) (z * w - velocity) / wd else w - velocity

    // 흔들림이 0.5% 아래로 잦아들 때까지 (그 뒤는 눈에 안 보임)
    val totalMs = (1000 * if (z < 1) ln(200 * sqrt(1 + b * b)) / (z * w) else 7.43 / w).toLong()

    override fun getInterpolation(f: Float): Float {
        if (f >= 1f) return 1f
        val t = f * totalMs / 1000.0
        val rest = if (z < 1) exp(-z * w * t) * (cos(wd * t) + b * sin(wd * t)) else exp(-w * t) * (1 + b * t)
        return (1 - rest).toFloat()
    }
}

// 스프링으로 움직이기 (전체 길이 = 흔들림이 잦아들 때까지)
fun ViewPropertyAnimator.spring(bounce: Float, durationMs: Long = Spring.MS): ViewPropertyAnimator =
    SpringInterpolator(durationMs, bounce).let { setInterpolator(it).setDuration(it.totalMs) }

fun ValueAnimator.spring(bounce: Float, durationMs: Long = Spring.MS, velocity: Float = 0f): ValueAnimator =
    apply { SpringInterpolator(durationMs, bounce, velocity).let { interpolator = it; duration = it.totalMs } }
