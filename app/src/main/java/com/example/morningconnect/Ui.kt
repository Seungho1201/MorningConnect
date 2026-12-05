package com.example.morningconnect

import android.app.Activity
import android.app.ActivityOptions
import android.app.NotificationChannel
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.net.Uri
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.TextViewCompat
import com.example.morningconnect.databinding.ViewHeaderBinding
import com.google.android.material.shape.RelativeCornerSize
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.transition.platform.MaterialContainerTransform
import com.google.android.material.transition.platform.MaterialContainerTransformSharedElementCallback
import java.text.NumberFormat
import java.util.Locale

// 앱 알림음: 짧은 '띵' (res/raw/ding.wav, 직접 만든 소리)
fun dingUri(context: Context): Uri = Uri.parse("android.resource://${context.packageName}/${R.raw.ding}")

// 알림 채널 소리를 '띵'으로. 채널 소리는 만든 뒤엔 못 바꿔서 띵 채널은 id 를 새로 씀 (옛 채널은 App 이 지움)
@RequiresApi(26)
fun NotificationChannel.ding(context: Context) = setSound(
    dingUri(context),
    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
)

const val RING = "ring"  // 홈 링 버튼 ↔ 그 버튼으로 연 화면 (공유 요소 이름)

// 홈 링 버튼에서 커지며 열기 (여는 화면은 setScreen 뒤에 growFromRing)
inline fun <reified T : Activity> Activity.openFromRing(button: View) = startActivity(
    Intent(this, T::class.java), ActivityOptions.makeSceneTransitionAnimation(this, button, RING).toBundle()
)

// 홈 링의 버튼(원)이 스프링으로 커지며 이 화면이 되고, 뒤로 가면(finishAfterTransition) 다시 그 버튼으로 줄어듦.
// setScreen 뒤에 부름 (테마 기본 전환을 덮어씀). bg = 이 화면 바탕색 (전환하는 동안 채우는 색)
fun AppCompatActivity.growFromRing(bg: Int) {
    findViewById<View>(android.R.id.content).transitionName = RING
    setEnterSharedElementCallback(MaterialContainerTransformSharedElementCallback())
    val circle = ShapeAppearanceModel.builder().setAllCornerSizes(RelativeCornerSize(0.5f)).build()
    fun transform(enter: Boolean) = MaterialContainerTransform().apply {
        addTarget(android.R.id.content)
        SpringInterpolator((Spring.MS / 1.5).toLong(), Spring.SNAPPY).let { interpolator = it; duration = it.totalMs }  // 기본보다 1.5배 빠르게
        setAllContainerColors(getColor(bg))
        if (enter) startShapeAppearanceModel = circle else endShapeAppearanceModel = circle
    }
    window.sharedElementEnterTransition = transform(enter = true).apply {
        // 전환은 화면을 처음에 버튼 크기로 배치함 → GridLayout(오늘의 룩 색 고르기)이 그 좁은 배치에서 계산한
        // 칸 너비를 붙들고 있어 한 칸만 보임 (다시 재도 안 풀림). 다 커진 뒤 GridLayout 의 칸 구조를 새로 계산하게 함
        addListener(object : android.transition.TransitionListenerAdapter() {
            override fun onTransitionEnd(transition: android.transition.Transition) {
                fun View.resetGrids() {
                    if (this is android.widget.GridLayout) columnCount = columnCount  // 칸 구조를 버리고 다시 배치
                    (this as? android.view.ViewGroup)?.let { g -> repeat(g.childCount) { g.getChildAt(it).resetGrids() } }
                }
                findViewById<View>(android.R.id.content).resetGrids()
            }
        })
    }
    window.sharedElementReturnTransition = transform(enter = false)
}

// 화면을 띄우고, 상태바·내비게이션바·키보드에 가리지 않게 content 에 여백을 줌
fun AppCompatActivity.setScreen(root: View, content: View = root, dark: Boolean = false) {
    edgeToEdge(dark)
    setContentView(root)
    content.padForBars()
}

fun AppCompatActivity.edgeToEdge(dark: Boolean = false) {
    val style = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
    enableEdgeToEdge(style, style)
}

// 원래 여백 + 상태바·내비게이션바·키보드 높이
fun View.padForBars() {
    val base = intArrayOf(paddingLeft, paddingTop, paddingRight, paddingBottom)
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
        v.setPadding(base[0] + bars.left, base[1] + bars.top, base[2] + bars.right, base[3] + bars.bottom)
        insets
    }
}

// 화면 아래에 떠 있는 버튼: 원래 아래 여백 + 내비게이션바 높이
fun View.keepAboveNavBar() {
    val base = (layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0
    ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
        (view.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let {
            it.bottomMargin = base + insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            view.layoutParams = it
        }
        insets
    }
}

inline fun <reified T : Activity> Activity.open(build: Intent.() -> Unit = {}) =
    startActivity(Intent(this, T::class.java).apply(build))

// 이미 떠 있는 홈으로 돌아감 (위에 쌓인 화면은 닫힘)
fun Activity.goHome() = startActivity(
    Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
)

// 눌리는 TextView 를 화면 읽기에 '버튼'으로 알림 (켜짐·꺼짐은 ViewCompat.setStateDescription)
fun View.roleButton() = ViewCompat.setAccessibilityDelegate(this, object : androidx.core.view.AccessibilityDelegateCompat() {
    override fun onInitializeAccessibilityNodeInfo(host: View, info: androidx.core.view.accessibility.AccessibilityNodeInfoCompat) {
        super.onInitializeAccessibilityNodeInfo(host, info)
        info.className = android.widget.Button::class.java.name
    }
})

fun Activity.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

// 공통 헤더: 뒤로 + 제목 + (오른쪽 안내)
fun ViewHeaderBinding.set(titleText: String, rightText: String? = null, onBack: () -> Unit) {
    title.text = titleText
    right.text = rightText
    right.isVisible = rightText != null
    back.setOnClickListener { onBack() }
}

// 알약 칩: 켜짐 = 검정 바탕 흰 굵은 글자, 꺼짐 = offBg 바탕 검정 글자
// 헤더 오른쪽 알약: 점(기본 초록) + "사당까지 4정거장". 하차역이 없으면 숨김
fun ViewHeaderBinding.showStopsLeft(store: Store, dot: Int = R.drawable.dot_green) {
    right.apply {
        if (background == null) {
            setBackgroundResource(R.drawable.pill)
            setPadding(12.dp, 8.dp, 12.dp, 8.dp)
            setCompoundDrawablesRelativeWithIntrinsicBounds(dot, 0, 0, 0)
            compoundDrawablePadding = 6.dp
            setTextColor(context.getColor(R.color.ink))
            setTypeface(null, android.graphics.Typeface.BOLD)
            maxLines = 1
            textSize = 13f
            TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, 10, 13, 1, TypedValue.COMPLEX_UNIT_SP)
        }
        val left = store.stopsLeft()
        val d = store.destination
        isVisible = left != null && d != null
        if (left != null && d != null) text = if (left == 0) "지금 내리세요" else "${Line.at(d.station).name}까지 ${left}정거장"
    }
}

fun TextView.pillOn(on: Boolean, offBg: Int = R.drawable.pill) {
    isSelected = on
    setBackgroundResource(if (on) R.drawable.pill_on else offBg)
    setTextColor(if (on) Color.WHITE else context.getColor(R.color.ink))
    setTypeface(null, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
}

// 노선색 탭 (뉴스·오늘의 룩): 고르면 노선색 채움, 아니면 흰 바탕 + 테두리
fun TextView.linePill(on: Boolean) {
    isSelected = on
    setBackgroundResource(if (on) R.drawable.pill_line_on else R.drawable.pill_line_off)
    setTextColor(if (on) Color.WHITE else context.getColor(R.color.text_main))
    setTypeface(null, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
}

val Int.dp: Int get() = (this * Resources.getSystem().displayMetrics.density).toInt()

fun roundBox(fill: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 0) = GradientDrawable().apply {
    setColor(fill)
    cornerRadius = radiusDp.dp.toFloat()
    if (strokeDp > 0) setStroke(strokeDp.dp, strokeColor)
}

fun Int.won(): String = NumberFormat.getNumberInstance(Locale.KOREA).format(this)

// 포인트 표시: 1240 → "1,240P", 부호 붙이기 선택
fun Int.points(sign: Boolean = false) = (if (sign && this > 0) "+" else if (this < 0) "-" else "") + kotlin.math.abs(this).won() + "P"
