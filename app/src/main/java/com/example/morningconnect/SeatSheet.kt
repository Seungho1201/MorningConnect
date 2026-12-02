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
 * 착석 여부 시트: 지금 앉아 있는지 서 있는지 고르고, 내릴 역을 고른다 (앉은 위치는 고르지 않음).
 * 앱에 들어올 때(홈) 한 번 뜬다. 고르면 store.seat 에 저장하고 onDone.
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
    var isSeated = saved?.seated
    var updateOk: () -> Unit = {}  // 확인 버튼: 앉아 있는지·서 있는지와 하차역을 골라야 누를 수 있음

    fun choose(seated: Boolean) {
        s.seated.isSelected = seated
        s.standing.isSelected = !seated
        isSeated = seated
        s.whereStand.isVisible = true  // 하차역은 둘 다
        s.destDesc.text = if (seated) "내릴 역을 알아야 그 전에 같은 칸에 자리를 알릴 수 있어요."
            else "내릴 역을 알아야 그 전에 비는 자리를 받을 수 있어요."
        s.okStand.text = "이 역에서 내릴게요"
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
        s.okStand.isEnabled = dest != null && isSeated != null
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
        // 더 먼 역: 지금 고른 착석 여부를 저장하고 하차역 설정 화면으로
        store.seat = seatOf(isSeated)
        dialog.dismiss()
        onDone()
        startActivity(android.content.Intent(this, DestinationActivity::class.java))
    }.first.contentDescription = "더 먼 역 고르기, 하차역 설정 화면 열기"

    s.stops.clipToOutline = true  // 고른 줄 배경이 카드의 둥근 모서리 밖으로 나오지 않게
    s.seated.setOnClickListener { choose(true) }
    s.standing.setOnClickListener { choose(false) }
    s.okStand.setOnClickListener {
        val st = dest ?: return@setOnClickListener
        store.seat = seatOf(isSeated ?: return@setOnClickListener)
        if (store.destination?.station != st || store.stopsLeft() == null) {
            store.destination = Destination(st, store.alertBefore, clock.arrivalAt(st))
            ArrivalAlarm.schedule(this)
        }
        dialog.dismiss()
        onDone()
    }
    if (saved != null) choose(saved.seated)
    refreshDest()
    dialog.show()
}

// 앉아 있으면 위치는 모름으로 (칸 안 위치는 고르지 않음)
private fun seatOf(seated: Boolean?) = if (seated == true) SeatSpot(true, SeatSpot.UNKNOWN, SeatSpot.UNKNOWN) else SeatSpot(seated = false)
