package com.example.morningconnect

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.min

private const val SKIN = 0xFFE9C9A8.toInt()
private const val HAIR = 0xFF3A2E2A.toInt()
private const val OUTLINE = 0xFFC9D0CB.toInt()

// 오늘의 룩 캐릭터 (머리 · 상의 · 하의 · 신발 · 가방 · 모자). 좌표는 190x320 기준
class CharacterView(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var look: Look = Look.DEFAULT
        set(value) { field = value; contentDescription = "캐릭터: ${value.summary()}"; invalidate() }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES }

    override fun onDraw(canvas: Canvas) {
        val w = (width - paddingLeft - paddingRight).toFloat()
        val h = (height - paddingTop - paddingBottom).toFloat()
        if (w <= 0 || h <= 0) return
        val s = min(w / W, h / H)
        canvas.translate(paddingLeft + (w - W * s) / 2, paddingTop + (h - H * s) / 2)
        canvas.scale(s, s)

        val top = look["상의"]; val bottom = look["하의"]; val shoes = look["신발"]
        val bag = look["가방"]; val hat = look["모자"]

        fun rect(l: Float, t: Float, r: Float, b: Float, color: Int, radii: FloatArray, stroke: Int = 0, strokeW: Float = 2.5f) {
            val p = Path().apply { addRoundRect(RectF(l, t, r, b), radii, Path.Direction.CW) }
            fill.color = color
            canvas.drawPath(p, fill)
            if (stroke != 0) { line.color = stroke; line.strokeWidth = strokeW; canvas.drawPath(p, line) }
        }
        fun r(all: Float) = FloatArray(8) { all }
        fun r(top: Float, bottom: Float) = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom)
        val darker = { c: Int -> ColorUtils.blendARGB(c, 0xFF000000.toInt(), 0.25f) }
        // 흰 옷은 바탕과 구분되게 테두리
        fun edge(c: Int) = if (ColorUtils.calculateLuminance(c) > 0.8) OUTLINE else 0

        // 다리 / 하의
        val legTop = 196f; val legBottom = 286f
        val lL = CX - 68; val lR = CX - 4; val rL = CX + 4; val rR = CX + 68
        when (bottom.kind) {
            "반바지" -> {
                rect(lL + 10, legTop, lR - 10, legBottom, SKIN, r(8f)); rect(rL + 10, legTop, rR - 10, legBottom, SKIN, r(8f))
                rect(lL, legTop, lR, legTop + 42, bottom.argb, r(0f, 10f), edge(bottom.argb))
                rect(rL, legTop, rR, legTop + 42, bottom.argb, r(0f, 10f), edge(bottom.argb))
            }
            "치마" -> {
                rect(lL + 10, legTop, lR - 10, legBottom, SKIN, r(8f)); rect(rL + 10, legTop, rR - 10, legBottom, SKIN, r(8f))
                val p = Path().apply { moveTo(CX - 66, legTop - 4); lineTo(CX + 66, legTop - 4); lineTo(CX + 82, 250f); lineTo(CX - 82, 250f); close() }
                fill.color = bottom.argb; canvas.drawPath(p, fill)
            }
            else -> {
                rect(lL, legTop, lR, legBottom, bottom.argb, r(0f, 8f), edge(bottom.argb))
                rect(rL, legTop, rR, legBottom, bottom.argb, r(0f, 8f), edge(bottom.argb))
                if (bottom.kind == "청바지") {
                    line.color = darker(bottom.argb); line.strokeWidth = 2f
                    canvas.drawLine(lR - 14, legTop + 8, lR - 14, legBottom - 6, line)
                    canvas.drawLine(rL + 14, legTop + 8, rL + 14, legBottom - 6, line)
                }
            }
        }

        // 신발
        when (shoes.kind) {
            "부츠" -> {
                rect(lL - 2, 252f, lR + 2, 312f, shoes.argb, r(10f, 12f), edge(shoes.argb))
                rect(rL - 2, 252f, rR + 2, 312f, shoes.argb, r(10f, 12f), edge(shoes.argb))
            }
            "구두" -> {
                rect(lL - 2, 290f, lR + 4, 310f, shoes.argb, r(10f, 6f), edge(shoes.argb))
                rect(rL - 4, 290f, rR + 2, 310f, shoes.argb, r(10f, 6f), edge(shoes.argb))
            }
            "샌들" -> {
                rect(lL - 2, 302f, lR + 2, 312f, shoes.argb, r(5f), edge(shoes.argb))
                rect(rL - 2, 302f, rR + 2, 312f, shoes.argb, r(5f), edge(shoes.argb))
                line.color = shoes.argb; line.strokeWidth = 5f
                canvas.drawLine(lL + 8, 292f, lR - 8, 300f, line); canvas.drawLine(rL + 8, 300f, rR - 8, 292f, line)
            }
            else -> {
                rect(lL - 3, 287f, lR + 3, 312f, shoes.argb, r(12f, 10f), OUTLINE)
                rect(rL - 3, 287f, rR + 3, 312f, shoes.argb, r(12f, 10f), OUTLINE)
            }
        }

        // 몸통 / 상의 (코트는 길게)
        val bodyBottom = if (top.kind == "코트") 236f else 200f
        if (top.kind == "후드티") rect(CX - 46, 70f, CX + 46, 110f, darker(top.argb), r(22f))
        rect(CX - 75, 84f, CX + 75, bodyBottom, top.argb, r(40f, 10f), edge(top.argb))
        line.color = darker(top.argb); line.strokeWidth = 2.5f
        when (top.kind) {
            "패딩" -> listOf(118f, 150f, 180f).forEach { y -> canvas.drawLine(CX - 70, y, CX + 70, y, line) }
            "코트" -> { canvas.drawLine(CX, 96f, CX, bodyBottom - 4, line); listOf(130f, 170f).forEach { canvas.drawCircle(CX + 12, it, 3.5f, line) } }
            "셔츠" -> {
                val p = Path().apply { moveTo(CX - 20, 86f); lineTo(CX, 110f); lineTo(CX + 20, 86f) }
                canvas.drawPath(p, line); canvas.drawLine(CX, 110f, CX, bodyBottom - 6, line)
            }
            "니트" -> listOf(186f, 193f).forEach { y -> canvas.drawLine(CX - 70, y, CX + 70, y, line) }
            "후드티" -> rect(CX - 36, 150f, CX + 36, 186f, darker(top.argb), r(10f))
        }

        // 가방 (앞): 상의와 색이 같아도 보이게 늘 진한 테두리 (흰 가방은 회색 테두리)
        fun drawBag(bag: Item) {
            val bagEdge = if (ColorUtils.calculateLuminance(bag.argb) > 0.8) OUTLINE else ColorUtils.blendARGB(bag.argb, 0xFF000000.toInt(), 0.45f)
            when (bag.kind) {
                // 백팩은 앞으로 멤: 어깨 끈 + 배 앞 가방 몸통 + 앞주머니 (가방 색이 잘 보이게)
                "백팩" -> { line.color = darker(bag.argb); line.strokeWidth = 7f
                    canvas.drawLine(CX - 40, 88f, CX - 32, 124f, line); canvas.drawLine(CX + 40, 88f, CX + 32, 124f, line)
                    rect(CX - 46, 118f, CX + 46, 198f, bag.argb, r(22f, 14f), bagEdge, 4f)
                    rect(CX - 32, 156f, CX + 32, 188f, darker(bag.argb), r(10f))
                    line.strokeWidth = 3f; canvas.drawLine(CX - 30, 134f, CX + 30, 134f, line) }
                "숄더백" -> { line.color = darker(bag.argb); line.strokeWidth = 6f
                    canvas.drawLine(CX - 50, 90f, CX + 70, 196f, line)
                    rect(CX + 52, 186f, CX + 94, 222f, bag.argb, r(8f), bagEdge, 4f) }
                "에코백" -> { line.color = bag.argb; line.strokeWidth = 5f
                    canvas.drawLine(CX + 62, 96f, CX + 66, 196f, line)
                    rect(CX + 46, 190f, CX + 92, 246f, bag.argb, r(4f), bagEdge, 4f) }
                // 손가방: 오른쪽 아래에서 손(살색 동그라미)으로 손잡이를 쥐고 듦
                "손가방" -> {
                    val l = CX + 34; val rr = CX + 92; val t = 222f; val b = 266f
                    line.color = darker(bag.argb); line.strokeWidth = 5f
                    canvas.drawArc(RectF(l + 12, t - 26, rr - 12, t + 14), 180f, 180f, false, line)
                    rect(l, t, rr, b, bag.argb, r(8f, 10f), bagEdge, 4f)
                    rect(l + 6, t + 10, rr - 6, t + 14, darker(bag.argb), r(2f))
                    fill.color = SKIN; canvas.drawCircle((l + rr) / 2, t - 18, 9f, fill)
                }
            }
        }
        drawBag(bag)
        // 두 번째 가방: 둘 다 옆에 드는 가방(숄더백·에코백·손가방)이면 겹치지 않게 왼쪽으로 뒤집어 그림
        look.items["가방2"]?.takeIf { it.worn }?.let { bag2 ->
            val flip = bag.worn && bag.kind != "백팩" && bag2.kind != "백팩"
            if (flip) { canvas.save(); canvas.scale(-1f, 1f, CX, 0f) }
            drawBag(bag2)
            if (flip) canvas.restore()
        }

        // 머리
        fill.color = SKIN
        canvas.drawCircle(CX, 50f, 37f, fill)
        // 모자를 쓰면 머리카락은 그리지 않음 (모자 아래로 삐져나와 보이지 않게)
        if (!hat.worn) rect(CX - 42, 8f, CX + 42, 34f, HAIR, floatArrayOf(40f, 40f, 40f, 40f, 4f, 4f, 4f, 4f))

        // 모자
        when (hat.kind) {
            // 아랫면은 한 줄로 평탄하게: 모자 몸통과 챙의 바닥을 같은 높이(34)로, 챙은 오른쪽 끝만 둥글게
            "캡모자" -> { rect(CX - 42, 2f, CX + 42, 34f, hat.argb, r(36f, 0f), edge(hat.argb)); rect(CX - 10, 24f, CX + 66, 34f, hat.argb, floatArrayOf(0f, 0f, 6f, 6f, 6f, 6f, 0f, 0f), edge(hat.argb)) }
            "비니" -> { rect(CX - 40, 0f, CX + 40, 34f, hat.argb, r(34f, 4f), edge(hat.argb)); rect(CX - 43, 24f, CX + 43, 38f, darker(hat.argb), r(6f)) }
            "버킷햇" -> { rect(CX - 34, 0f, CX + 34, 30f, hat.argb, r(20f, 2f), edge(hat.argb)); rect(CX - 56, 26f, CX + 56, 38f, hat.argb, r(6f), edge(hat.argb)) }
        }
    }

    companion object {
        private const val W = 190f
        private const val H = 320f
        private const val CX = W / 2
    }
}
