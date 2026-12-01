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
    val stops = Line.stopsBetween(clock.current(), h.destStation, clock.dir).coerceAtLeast(0)
    s.title.text = "${stops}정거장 뒤 ${Line.at(h.destStation).name}에서\n자리가 비어요"
    s.where.text = "넘겨주는 분: ${giver.look.summary()}"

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
            val nick = giver.look.nick
            s.goingText.text = "'$nick'${nick.josa("을", "를").removePrefix(nick)} 찾아 가세요 · ${giver.look.summary()}"
        }
    }
    dialog.setOnDismissListener { pending?.cancel(); onClose() }
    dialog.show()
}
