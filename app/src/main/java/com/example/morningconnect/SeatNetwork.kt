package com.example.morningconnect

import android.os.Handler
import android.os.Looper
import kotlin.random.Random

/**
 * 같은 칸 사람들과 주고받는 통신 층.
 *
 * 블루투스(BLE)를 쓸 수 있으면 [SeatService] 가 [BleSeatNetwork] 로 바꿔 끼운다.
 * 권한이 없거나 블루투스가 꺼져 있으면 [SimulatedSeatNetwork] 가 상대방 역할을 대신한다 (체험·테스트용).
 */
interface SeatNetwork {
    // 같은 칸에 있는 사람 수
    fun nearbyCount(): Int

    // 그 폰까지 대략의 거리(m). 신호가 없으면 null
    fun distance(device: Int): Double? = null

    // 넘겨주는 사람: 같은 칸에 알리고, 가장 먼저 '갈게요'를 누른 사람이 정해지면 onAccepted
    fun broadcast(handoff: Handoff, onAccepted: (Peer) -> Unit): Cancel

    // 받는 사람: '갈게요' 결과 (먼저 누른 사람이 있으면 false)
    fun accept(handoff: Handoff, onResult: (Boolean) -> Unit): Cancel

    // 연결된 뒤 해제: 상대 폰도 연결을 풀게 알림
    fun leave(handoff: Handoff) {}

    // 자리 교체 완료를 누름: 상대에게 알림. done = 둘 다 눌러 끝남 (잠시 더 알리고 멈춤)
    fun swapped(handoff: Handoff, done: Boolean) {}

    // 교체 완료를 다시 눌러 취소: 상대에게 알림
    fun unswapped(handoff: Handoff) {}

    fun interface Cancel { fun cancel() }

    companion object {
        var instance: SeatNetwork = SimulatedSeatNetwork()
    }
}

class SimulatedSeatNetwork(private val random: Random = Random.Default) : SeatNetwork {
    private val main = Handler(Looper.getMainLooper())

    private fun later(minMs: Long, maxMs: Long, block: () -> Unit): SeatNetwork.Cancel {
        val r = Runnable(block)
        main.postDelayed(r, random.nextLong(minMs, maxMs))
        return SeatNetwork.Cancel { main.removeCallbacks(r) }
    }

    override fun nearbyCount() = 7

    override fun broadcast(handoff: Handoff, onAccepted: (Peer) -> Unit) =
        later(3_000, 6_000) { onAccepted(randomPeer()) }

    override fun accept(handoff: Handoff, onResult: (Boolean) -> Unit) = later(600, 1_200) { onResult(true) }

    // 받는 사람 쪽에 들어오는 새 자리 알림 (체험용)
    fun incoming(current: Int, dir: Int): Pair<Handoff, Peer> {
        val dest = Line.step(current, 2, dir)
        return Handoff.create(Role.RECEIVER, dest) to randomPeer()
    }

    private fun randomPeer(): Peer {
        val look = Look(LookCatalog.categories.associateWith { cat ->
            val kinds = LookCatalog.kinds.getValue(cat)
            Item(random.nextInt(CLOTH_COLORS.size), kinds[random.nextInt(kinds.size)])
        })
        val total = random.nextInt(5, 60)
        return Peer(look, total - random.nextInt(0, 3).coerceAtMost(total), total)
    }
}
