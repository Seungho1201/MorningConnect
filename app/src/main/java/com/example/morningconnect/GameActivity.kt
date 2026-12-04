package com.example.morningconnect

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.GridLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import com.example.morningconnect.databinding.ActivityGameBinding
import com.example.morningconnect.databinding.ItemGameBinding

/**
 * 미니게임 첫 화면: 같은 칸에서 열린 판에 참여하거나 새 판을 연다.
 * 블루투스로 연결된 같은 칸 사람끼리만, 내리기 전에 끝나는 게임만 보여 준다.
 */
class GameActivity : AppCompatActivity() {
    private lateinit var binding: ActivityGameBinding
    private val cards = LinkedHashMap<MiniGame, View>()
    private var openRoom: SeatMsg.Game? = null
    private var invitedAt = 0L  // '게임해요'를 보낸 시각 (광고하는 동안 버튼은 '보냈어요')
    private val ticker = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            render()
            ticker.postDelayed(this, 2_000)
        }
    }

    private val net get() = SeatNetwork.instance as? BleSeatNetwork

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityGameBinding.inflate(layoutInflater)
        setScreen(binding.root)
        growFromRing(R.color.home_bg)

        binding.header.set("미니게임", "") { finishAfterTransition() }
        MiniGame.entries.forEach { g ->
            val card = ItemGameBinding.inflate(layoutInflater, binding.games, false).apply {
                if (g.icon != 0) icon.setImageResource(g.icon) else icon.isVisible = false
                badge.text = g.badge
                badge.isVisible = g.badge != null
                name.text = g.title
                meta.text = "${g.minutes}분"  // 인원은 안 보여 줌
                root.contentDescription = "${g.title} 새 판 열기, ${g.minutes}분"
                root.setOnClickListener { play { it.hostGame(g) } }
            }.root
            card.layoutParams = GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f))
                .apply { width = 0; setMargins(5.dp, 5.dp, 5.dp, 5.dp) }
            binding.games.addView(card)
            cards[g] = card
        }
        binding.join.setOnClickListener { openRoom?.let { r -> play { it.joinGame(r) } } }
        binding.invite.roleButton()
        binding.invite.setOnClickListener {
            val to = partner() ?: return@setOnClickListener
            net?.invite(to)
            invitedAt = SystemClock.elapsedRealtime()
            render()
        }
    }

    override fun onResume() {
        super.onResume()
        SeatService.onOfferInApp = { showSeatAlert(it) {} }
        tick.run()
    }

    override fun onPause() {
        SeatService.onOfferInApp = null
        ticker.removeCallbacks(tick)
        super.onPause()
    }

    private fun render() {
        val n = net
        val store = store
        val car = n?.nearby().orEmpty().size
        // 내리기 전에 끝나는 게임만 (하차역을 안 정했으면 다)
        val minutesLeft = store.stopsLeft()?.let { TrainClock.minutesFor(it) }
        fun fits(g: MiniGame) = minutesLeft == null || g.minutes <= minutesLeft

        with(binding) {
            header.showStopsLeft(store, R.drawable.dot_line)
            // 연결된 상대에게 '게임해요' (블루투스 확장 광고가 될 때만)
            val sent = invitedAt != 0L && SystemClock.elapsedRealtime() - invitedAt < BleSeatNetwork.INVITE_AIR_MS
            invite.isVisible = partner() != null && n?.canTalk == true
            invite.isEnabled = !sent
            invite.alpha = if (sent) 0.5f else 1f
            invite.text = if (sent) "상대에게 알림을 보냈어요" else "상대에게 '게임해요' 알림 보내기"
            cards.forEach { (g, v) -> v.isVisible = fits(g) }
            none.isVisible = cards.keys.none(::fits)

            // 사람이 가장 많이 모인 판 하나
            val r = n?.openRooms()?.filter { fits(MiniGame.entries[it.kind]) }?.maxByOrNull { it.players.size }
            openRoom = r
            room.isVisible = r != null  // 참가를 기다리는 판이 없으면 카드째 숨김
            if (r != null) {
                val g = MiniGame.entries[r.kind]
                val full = r.players.size >= g.maxPlayers
                roomTitle.text = "${g.title} · ${r.players.size}명 기다리는 중"
                roomSub.text = if (full) "자리가 다 찼어요" else g.waitingText(r.players.size, car + 1)
                join.isEnabled = !full
            }
        }
    }

    private fun partner() = Handoff.fromJson(store.handoff)?.takeIf { it.stage == Stage.MATCHED }?.partner?.device

    // 판에 들어가기: 블루투스 확장 광고(채팅과 같은 방식)가 돼야 함
    private fun play(enter: (BleSeatNetwork) -> Unit) {
        val n = net
        when {
            n == null -> toast("블루투스를 켜야 같은 칸 사람과 게임할 수 있어요")
            !n.canTalk -> toast("이 폰은 미니게임을 지원하지 않아요")
            else -> { enter(n); open<PlayActivity>() }
        }
    }
}
