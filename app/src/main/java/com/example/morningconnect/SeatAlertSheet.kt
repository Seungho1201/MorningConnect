package com.example.morningconnect

import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import com.example.morningconnect.databinding.SheetSeatAlertBinding
import com.google.android.material.bottomsheet.BottomSheetDialog

// 게임 중 같은 칸 자리 알림: 알림 대신 화면 아래 시트로 띄움. 시트가 닫히면 onClose (게임 이어 하기)
fun AppCompatActivity.showSeatAlert(h: Handoff, onClose: () -> Unit) {
    val giver = h.partner ?: return
    val s = SheetSeatAlertBinding.inflate(layoutInflater)
    val dialog = BottomSheetDialog(this).apply { setContentView(s.root) }
    val store = store
    val clock = store.clock
    val stops = Line2.stopsBetween(clock.current(), h.destStation, clock.dir)
    val door = h.seat.doorLabel(h.car)
    s.title.text = "${stops}정거장 뒤 ${Line2.at(h.destStation).name}에서\n자리가 비어요"
    s.where.text = "$door · ${h.seat.posLabel()}"
    s.seatMap.label = null
    s.seatMap.dashedAisle = false
    s.seatMap.aisleText = "통로"
    s.seatMap.select(h.seat.row, h.seat.bench)
    s.seatMap.contentDescription = "좌석 배치도. ${s.where.text}"
    if (store.points < Store.TRANSFER) {
        s.go.isEnabled = false
        s.go.text = "포인트 부족"
        s.rule.text = "자리를 받으려면 ${Store.TRANSFER}P가 필요해요"
    }

    var pending: SeatNetwork.Cancel? = null
    s.no.setOnClickListener { dialog.dismiss() }
    s.go.setOnClickListener {
        s.go.isEnabled = false
        s.go.text = "연결하는 중…"
        pending = SeatNetwork.instance.accept(h) { ok ->
            pending = null
            if (!ok) {
                toast("다른 분이 먼저 '갈게요'를 눌렀어요")
                dialog.dismiss()
                return@accept
            }
            h.stage = Stage.MATCHED
            store.handoff = h.toJson()
            s.waiting.isVisible = false
            s.going.isVisible = true
            s.color.background = roundBox(h.color, 18, getColor(R.color.ink), 2)
            val nick = giver.look.nick
            s.goingText.text = "같은 색 화면을 든 '$nick'${nick.josa("을", "를").removePrefix(nick)} 찾아 $door 자리 앞으로 가세요"
        }
    }
    s.cert.setOnClickListener { dialog.dismiss(); open<MatchActivity>() }
    dialog.setOnDismissListener { pending?.cancel(); onClose() }
    dialog.show()
}
