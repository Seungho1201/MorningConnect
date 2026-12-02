package com.example.morningconnect

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import com.example.morningconnect.databinding.SheetSeatBinding
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * 착석 여부 시트: 지금 앉아 있는지 고르고, 앉아 있으면 칸 그림에서 대략 위치를 고른다.
 * 앱에 들어올 때(홈) 한 번 뜨고, 홈의 착석 칩을 누르면 다시 열 수 있다. 고르면 store.seat 에 저장하고 onDone.
 * 고르지 않고 닫으면 저장하지 않음.
 */
fun AppCompatActivity.askSeat(onDone: () -> Unit) {
    val s = SheetSeatBinding.inflate(layoutInflater)
    val dialog = BottomSheetDialog(this).apply {
        setContentView(s.root)
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
        behavior.skipCollapsed = true
    }
    val saved = store.seat
    var side = saved?.takeIf { it.seated && it.spotKnown }?.side
    var block = saved?.takeIf { it.seated && it.spotKnown }?.block
    val tiles = HashMap<Pair<Int, Int>, View>()
    var isSeated = saved?.seated
    var updateOk: () -> Unit = {}  // 확인 버튼: 앉아 있으면 위치 + 하차역, 서 있으면 하차역을 골라야 누를 수 있음

    fun refresh() {
        tiles.forEach { (k, v) -> v.isSelected = k == (side to block) }
        val picked = side != null && block != null
        s.spot.text = if (picked) "${SeatSpot.SIDES[side!!]} 줄 · ${seatBlockName(block!!)}" else "칸 그림에서 앉은 곳을 눌러 주세요"
        s.spot.setTextColor(getColor(if (picked) R.color.line_color else R.color.text_sub2))
        updateOk()
    }

    fun choose(seated: Boolean) {
        s.seated.isSelected = seated
        s.standing.isSelected = !seated
        isSeated = seated
        s.where.isVisible = seated
        s.whereStand.isVisible = true  // 하차역은 둘 다
        s.destDesc.text = if (seated) "내릴 역을 알아야 그 전에 같은 칸에 자리를 알릴 수 있어요."
            else "내릴 역을 알아야 그 전에 비는 자리를 받을 수 있어요."
        s.okStand.text = if (seated) "이 위치와 역으로 할게요" else "이 역에서 내릴게요"
        updateOk()
    }

    // 서 있으면 내릴 역: 다음 역 몇 개 중에서 고르고, 더 먼 역은 하차역 설정 화면에서
    val clock = store.clock
    val cur = clock.current()
    var dest = store.destination?.station?.takeIf { (store.stopsLeft() ?: 0) > 0 }  // 이미 도착했으면 새로 고르게
    val stopRows = LinkedHashMap<Int, Pair<View, TextView>>()
    fun refreshDest() {
        stopRows.forEach { (st, pair) ->
            val (row, name) = pair
            val on = st == dest
            row.setBackgroundResource(if (on) R.drawable.row_selected_line else R.drawable.ripple_row)
            name.setTypeface(null, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            name.setTextColor(getColor(if (on) R.color.line_color else R.color.text_main))
            row.contentDescription = "${name.text}, ${Line.stopsBetween(cur, st, clock.dir)}정거장" + if (on) ", 선택됨" else ""
        }
        s.destSpot.text = dest?.let { "${Line.at(it).name}에서 내려요" } ?: "내릴 역을 골라 주세요"
        s.destSpot.setTextColor(getColor(if (dest != null) R.color.line_color else R.color.text_sub2))
        updateOk()
    }
    updateOk = {
        s.okStand.isEnabled = dest != null && (isSeated == false || (isSeated == true && side != null && block != null))
    }
    fun stopRow(station: Int, right: String, onClick: () -> Unit): Pair<View, TextView> {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = 48.dp
            setPadding(16.dp, 0, 16.dp, 0)
            setBackgroundResource(R.drawable.ripple_row)
            isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
        }
        val name = TextView(this).apply {
            text = if (station >= 0) Line.at(station).name else "더 먼 역 고르기"
            textSize = 15f
            setTextColor(getColor(if (station >= 0) R.color.text_main else R.color.line_color))
            if (station < 0) setTypeface(null, android.graphics.Typeface.BOLD)
        }
        row.addView(name, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(TextView(this).apply {
            text = right
            textSize = 13f
            setTextColor(getColor(if (station >= 0) R.color.text_sub else R.color.line_color))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        s.stops.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 48.dp))
        return row to name
    }
    val near = (1..minOf(5, Line.ahead(cur, clock.dir))).map { Line.step(cur, it, clock.dir) }
    val listed = near + listOfNotNull(dest?.takeIf { it !in near })  // 이미 정한 먼 하차역도 보이게
    listed.forEach { st ->
        stopRows[st] = stopRow(st, "${Line.stopsBetween(cur, st, clock.dir)}정거장") { dest = st; refreshDest() }
    }
    stopRow(-1, "›") {
        // 더 먼 역: 지금 고른 착석 여부(앉아 있으면 위치까지)를 저장하고 하차역 설정 화면으로
        store.seat = if (isSeated == true) SeatSpot(true, side ?: SeatSpot.UNKNOWN, block ?: SeatSpot.UNKNOWN) else SeatSpot(seated = false)
        dialog.dismiss()
        onDone()
        startActivity(android.content.Intent(this, DestinationActivity::class.java))
    }.first.contentDescription = "더 먼 역 고르기, 하차역 설정 화면 열기"

    // 칸 그림: 위 줄(왼쪽) · 통로 · 아래 줄(오른쪽). 오른쪽이 진행 방향 앞이라 뒤 끝(4)부터 앞 끝(0) 순서로 그림
    fun row(sideIdx: Int) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        for ((n, b) in (4 downTo 0).withIndex()) {
            if (n > 0) addView(door(top = sideIdx == 0), LinearLayout.LayoutParams(12.dp, 48.dp))
            val end = b == 0 || b == 4
            val tile = TextView(context).apply {
                text = if (end) "끝" else "의자"
                textSize = 11f
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.tile_seat)
                setTextColor(context.getColorStateList(R.color.seat_tile_text))
                isClickable = true; isFocusable = true
                contentDescription = "${SeatSpot.SIDES[sideIdx]} 줄 ${seatBlockName(b)}"
                setOnClickListener { side = sideIdx; block = b; refresh() }
            }
            tiles[sideIdx to b] = tile
            addView(tile, LinearLayout.LayoutParams(0, 48.dp, if (end) 0.7f else 1f))
        }
    }
    s.car.addView(row(0))
    s.car.addView(TextView(this).apply {
        text = "통로"
        textSize = 10f
        gravity = Gravity.CENTER
        setTextColor(getColor(R.color.text_sub))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 22.dp))
    s.car.addView(row(1))

    s.stops.clipToOutline = true  // 고른 줄 배경이 카드의 둥근 모서리 밖으로 나오지 않게
    s.seated.setOnClickListener { choose(true) }
    s.standing.setOnClickListener { choose(false) }
    s.okStand.setOnClickListener {
        val st = dest ?: return@setOnClickListener
        store.seat = if (isSeated == true) SeatSpot(true, side ?: return@setOnClickListener, block ?: return@setOnClickListener)
            else SeatSpot(seated = false)
        if (store.destination?.station != st || store.stopsLeft() == null) {
            store.destination = Destination(st, store.alertBefore, clock.arrivalAt(st))
            ArrivalAlarm.schedule(this)
        }
        dialog.dismiss()
        onDone()
    }
    s.ok.setOnClickListener {
        val sd = side ?: return@setOnClickListener
        val bl = block ?: return@setOnClickListener
        store.seat = SeatSpot(seated = true, side = sd, block = bl)
        dialog.dismiss()
        onDone()
    }

    if (saved != null) choose(saved.seated)
    refresh()
    refreshDest()
    dialog.show()
}

// 작은 칸 그림 (받는 사람의 '넘겨줄 분이 앉은 곳' 카드): 위 줄 = 진행 방향 왼쪽, 오른쪽이 앞.
// 그 자리만 주황(가야 할 곳) + 흰 핀, 나머지는 연한 칸. 줄 사이는 통로
fun android.content.Context.fillMiniCar(box: LinearLayout, spot: SeatSpot) {
    box.removeAllViews()
    for (sideIdx in SeatSpot.SIDES.indices) {
        if (sideIdx == 1) box.addView(TextView(this).apply {
            text = "통로"; textSize = 10f; gravity = Gravity.CENTER
            setTextColor(getColor(R.color.text_sub))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 18.dp))
        val row = LinearLayout(this)
        for ((n, b) in (4 downTo 0).withIndex()) {
            val on = sideIdx == spot.side && b == spot.block
            val end = b == 0 || b == 4
            row.addView(android.widget.ImageView(this).apply {
                setBackgroundResource(if (on) R.drawable.tile_seat_target else R.drawable.tile_seat_mini)
                if (on) { setImageResource(R.drawable.ic_pin_fill); scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE; setPadding(0, 5.dp, 0, 5.dp) }
            }, LinearLayout.LayoutParams(0, 28.dp, if (end) 0.7f else 1f).apply { if (n > 0) marginStart = 6.dp })
        }
        box.addView(row)
    }

}

// 구간 이름 (시트 요약 · 화면 읽기용)
fun seatBlockName(block: Int) = when (block) {
    0 -> "앞쪽 끝 (노약자석)"
    4 -> "뒤쪽 끝 (노약자석)"
    else -> "${SeatSpot.BLOCKS[block]} 의자"
}

// 의자 구간 사이의 문: 바깥쪽 가장자리에 노선색 짧은 막대
private fun AppCompatActivity.door(top: Boolean) = FrameLayout(this).apply {
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    addView(View(context).apply { setBackgroundColor(getColor(R.color.line_color)) },
        FrameLayout.LayoutParams(8.dp, 4.dp, Gravity.CENTER_HORIZONTAL or if (top) Gravity.TOP else Gravity.BOTTOM))
}
