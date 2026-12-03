package com.example.morningconnect

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 칸 하나를 위에서 내려다본 간단한 좌석 그림: 위 줄 = 진행 방향 왼쪽, 아래 줄 = 오른쪽, 화면 오른쪽이 앞(진행 방향 →).
 * 줄마다 구간 5칸 (뒤 끝 노약자석 · 문 사이 3칸 · 앞 끝 노약자석), 구간 사이에 문 막대. 좌석 하나하나는 고르지 않음.
 * 화면 폭에 맞춰 나눠서 옆으로 밀 필요 없음. [interactive] 면 칸을 눌러 고름 (높이 52dp), 아니면 읽기 전용 작은 그림.
 */
class SeatMap(
    private val box: LinearLayout,
    private val interactive: Boolean,
    private val onPick: (SeatLocation?) -> Unit = {},
) {
    private val ctx: Context = box.context
    private val cells = HashMap<SeatLocation, View>()
    var selected: SeatLocation? = null
        private set

    private val cellH = if (interactive) 52.dp else 20.dp
    private val doorW = if (interactive) 12.dp else 6.dp

    init {
        box.orientation = LinearLayout.VERTICAL
        box.removeAllViews()
        box.addView(TextView(ctx).apply {
            text = "진행 방향 →"
            textSize = if (interactive) 12f else 10f
            gravity = Gravity.END
            setTextColor(ctx.getColor(R.color.seat_accent))
            setTypeface(null, Typeface.BOLD)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        box.addView(row(Side.LEFT))
        box.addView(aisle())
        box.addView(row(Side.RIGHT))
    }

    fun select(seat: SeatLocation?) {
        selected = seat
        cells.forEach { (loc, v) ->
            val on = loc == seat
            if (interactive) {
                v.isSelected = on
                (v as FrameLayout).getChildAt(1).visibility = if (on) View.VISIBLE else View.GONE
                (v.getChildAt(2) as TextView).setTextColor(ctx.getColor(if (on) R.color.white else R.color.seat_sub))
            } else {
                v.setBackgroundResource(if (on) R.drawable.seat_mini_on else R.drawable.seat_mini)
            }
        }
    }

    // 화면 왼쪽 = 뒤 끝, 오른쪽 = 앞 끝 (진행 방향 →). 끝 구간(노약자석)은 조금 좁게
    private fun order() = CAR_LAYOUT.indices.reversed()
    private fun weight(section: Int) = if (section == 0 || section == CAR_LAYOUT.lastIndex) 0.7f else 1f

    private fun row(side: Side) = LinearLayout(ctx).apply {
        gravity = Gravity.CENTER_VERTICAL
        for (section in order()) {
            val loc = SeatLocation(side, section)
            val cell = if (interactive) cell(loc) else View(ctx).apply {
                setBackgroundResource(R.drawable.seat_mini)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            cells[loc] = cell
            addView(cell, LinearLayout.LayoutParams(0, cellH, weight(section)))
            if (section > 0) addView(door(), LinearLayout.LayoutParams(doorW, cellH))
        }
    }

    // 구간 한 칸 (고르기): 칸 + 고르면 흰 체크 + 이름 (노약자석 / 좌석)
    private fun cell(loc: SeatLocation) = FrameLayout(ctx).apply {
        addView(View(ctx).apply { setBackgroundResource(R.drawable.seat_cell); isDuplicateParentStateEnabled = true },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(ImageView(ctx).apply {
            setImageResource(R.drawable.ic_check)
            imageTintList = ctx.getColorStateList(R.color.white)
            visibility = View.GONE
        }, FrameLayout.LayoutParams(16.dp, 16.dp, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = 6.dp })
        addView(TextView(ctx).apply {
            text = if (loc.isPriority) "노약자석" else "좌석"
            textSize = 11f
            gravity = Gravity.CENTER
            maxLines = 1
            setTextColor(ctx.getColor(R.color.seat_sub))
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply { bottomMargin = 6.dp })
        isClickable = true
        isFocusable = true
        contentDescription = loc.sentence()
        // 고른 칸을 다시 누르면 해제
        setOnClickListener { val next = if (selected == loc) null else loc; select(next); onPick(next) }
    }

    private fun door() = FrameLayout(ctx).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(View(ctx).apply { setBackgroundResource(R.drawable.seat_door) },
            FrameLayout.LayoutParams(if (interactive) 4.dp else 3.dp, (cellH * 0.6f).toInt(), Gravity.CENTER))
    }

    // 통로: 문 아래에 문 번호 (앞쪽부터 1)
    private fun aisle() = LinearLayout(ctx).apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val h = if (interactive) 24.dp else 14.dp
        for (section in order()) {
            addView(View(ctx), LinearLayout.LayoutParams(0, h, weight(section)))
            if (section > 0) addView(TextView(ctx).apply {
                text = section.toString()
                textSize = if (interactive) 11f else 8f
                gravity = Gravity.CENTER
                setTextColor(ctx.getColor(R.color.seat_sub))
                setTypeface(null, Typeface.BOLD)
            }, LinearLayout.LayoutParams(doorW + 8.dp, h).apply { marginStart = -4.dp; marginEnd = -4.dp })
        }
    }
}

/**
 * 좌석 고르기 시트 (앱에 들어올 때 · 오른쪽 위 '자리' 버튼).
 * [required] 면 꼭 골라야 닫힘 (앱에 들어올 때). 고르고 '이 자리로 할게요'를 누르면 내 자리로 저장하고 onDone.
 */
fun androidx.appcompat.app.AppCompatActivity.askSeatSpot(required: Boolean = false, onDone: () -> Unit) {
    val s = com.example.morningconnect.databinding.SheetSeatPickBinding.inflate(layoutInflater)
    val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this).apply {
        setContentView(s.root)
        behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        behavior.skipCollapsed = true
        behavior.isDraggable = false  // 좌석 배치도를 옆으로 미는 게 시트 끌기로 잡히지 않게
        setCancelable(!required)  // 꼭 골라야 하면 뒤로 가기 · 바깥 누르기로 안 닫힘
        setCanceledOnTouchOutside(!required)
    }
    s.later.visibility = if (required) android.view.View.GONE else android.view.View.VISIBLE
    s.sub.text = if (required) "자리를 받을 분이 찾기 쉬워져요. 대략이라도 괜찮아요." else "자리를 받을 분이 찾기 쉬워져요."
    var seat = store.todaySeat?.location
    fun refresh() {
        s.spot.text = seat?.sentence() ?: "앉은 자리를 눌러주세요"
        s.spot.setTextColor(getColor(if (seat != null) R.color.seat_accent else R.color.seat_sub))
        s.spot.setTypeface(null, if (seat != null) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        s.ok.isEnabled = seat != null
        s.ok.alpha = if (seat != null) 1f else 0.4f
    }
    val map = SeatMap(s.car, interactive = true) { seat = it; refresh() }
    map.select(seat)
    s.ok.setOnClickListener {
        saveSeat(this, seat ?: return@setOnClickListener)
        dialog.dismiss()
        onDone()
    }
    s.later.setOnClickListener { dialog.dismiss() }
    refresh()
    dialog.show()
}
