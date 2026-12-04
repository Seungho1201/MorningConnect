package com.example.morningconnect

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat

/**
 * 홈 노선 카드 한 줄의 왼쪽 칸 (폭 28dp): 가운데를 지나는 4dp 세로선(위·아래 반쪽 따로) + 역 마커.
 * 선 색은 line_color, 하차역 마커는 dest_color (노선마다 바꿀 수 있게 색 리소스로만 정함).
 * 하차역 다음 역들은 dim(선·점 모두) · dimBottom(아래 반쪽 선만) 으로 흐린 회색 (route_after).
 */
class RouteRail(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    enum class Seg { NONE, SOLID, DASH }
    enum class Mark { NONE, PAST, NOW, NEXT, DEST }

    var top = Seg.NONE
        set(v) { field = v; invalidate() }
    var bottom = Seg.NONE
        set(v) { field = v; invalidate() }
    var mark = Mark.NONE
        set(v) { field = v; invalidate() }
    var dim = false
        set(v) { field = v; invalidate() }
    var dimBottom = false
        set(v) { field = v; invalidate() }

    private val lineColor = ContextCompat.getColor(context, R.color.line_color)
    private val destColor = ContextCompat.getColor(context, R.color.dest_color)
    private val dimColor = ContextCompat.getColor(context, R.color.route_after)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = lineColor; style = Paint.Style.STROKE; strokeWidth = 4.dp.toFloat()
    }
    private val dash = Paint(line).apply { pathEffect = DashPathEffect(floatArrayOf(5.dp.toFloat(), 4.dp.toFloat()), 0f) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pin = ContextCompat.getDrawable(context, R.drawable.ic_pin_fill)!!.mutate()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val c = if (dim) dimColor else lineColor
        paintLine(c)
        segment(canvas, top, cx, 0f, cy)
        if (dimBottom) paintLine(dimColor)
        segment(canvas, bottom, cx, cy, height.toFloat())
        paintLine(c)  // 점 테두리
        when (mark) {
            Mark.NONE -> {}
            Mark.PAST, Mark.NEXT -> ring(canvas, cx, cy, 9.dp.toFloat())   // 18dp 원, 흰 속
            Mark.NOW -> {
                ring(canvas, cx, cy, 14.dp.toFloat())                       // 28dp 원
                fill.color = lineColor
                canvas.drawCircle(cx, cy, 5.dp.toFloat(), fill)             // 가운데 10dp 점
            }
            Mark.DEST -> {
                fill.color = destColor
                canvas.drawCircle(cx, cy, 14.dp.toFloat(), fill)            // 28dp 채운 원
                val h = 8.dp                                                // 흰 핀 16dp
                pin.setBounds((cx - h).toInt(), (cy - h).toInt(), (cx + h).toInt(), (cy + h).toInt())
                pin.draw(canvas)
            }
        }
    }

    private fun paintLine(color: Int) { line.color = color; dash.color = color }

    private fun segment(canvas: Canvas, seg: Seg, x: Float, y0: Float, y1: Float) {
        if (seg == Seg.NONE || y1 <= y0) return
        canvas.drawLine(x, y0, x, y1, if (seg == Seg.DASH) dash else line)
    }

    // 바깥 지름 = r*2, 테두리 4dp 노선색, 속은 흰색
    private fun ring(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        fill.color = 0xFFFFFFFF.toInt()
        canvas.drawCircle(cx, cy, r, fill)
        canvas.drawCircle(cx, cy, r - line.strokeWidth / 2, line)
    }
}
